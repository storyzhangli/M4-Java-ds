package com.zl.d49.tool;

import com.zl.d49.tool.port.model.SparePartStockView;
import com.zl.d49.tool.port.model.SparePartStockView.DataFreshness;
import com.zl.d49.tool.port.model.StockAvailability;
import com.zl.d49.tool.spare.TwoSparePartStockRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-P20 数据过期三态（需求②"数据过期"，D-05/D-15）。
 *
 * <p>STALE 不降级：status 仍 OK、数量原值、文案含「截至」时点；阈值恰等按 FRESH
 * （边界必测）；<b>反例必杀</b>——夹具行故意携带与 data_as_of 不同的 updated_at
 * 诱饵（2099），若仓储/适配器误投行写入时间，断言立即红（测试基座投影只回
 * STOCK_COLUMNS，故伪造只能来自 SELECT 列清单本身，结构防呆 + 值断言双臂）。</p>
 */
class SpareStaleDataTest {

    @TempDir
    Path tmp;

    @AfterEach
    void tearDown() {
        SpareTestKit.signOut();
    }

    private SpareTestKit.Harness harnessWith(LocalDateTime dataAsOf) {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().rows.add(SpareTestKit.stockRow(5, "two-fix-age", "冷却泵", "CNC-850",
                7L, "台", dataAsOf, "two-fixture-age-01", null, null, null));
        SpareTestKit.signInAs("u1");
        return h;
    }

    @Test
    @DisplayName("FRESH：data_as_of 距现在 1 天 → FRESH + OK")
    void freshWithinThreshold() {
        SpareTestKit.Harness h = harnessWith(LocalDateTime.now().minusDays(1));

        SparePartStockView v = (SparePartStockView) h.stock("TBL-5#1").items().get(0);

        assertThat(v.dataFreshness()).isEqualTo(DataFreshness.FRESH);
        assertThat(v.stockUpdatedAt()).startsWith(LocalDateTime.now().minusDays(1)
                .toString().substring(0, 10)); // 值=data_as_of 日段
    }

    @Test
    @DisplayName("边界：恰等阈值 30 天 → FRESH（§8.2 边界双臂之合臂）")
    void exactlyAtThresholdIsFresh() {
        SpareTestKit.Harness h = harnessWith(LocalDateTime.now().minusDays(30));

        SparePartStockView v = (SparePartStockView) h.stock("TBL-5#1").items().get(0);

        assertThat(v.dataFreshness()).isEqualTo(DataFreshness.FRESH);
    }

    @Test
    @DisplayName("STALE：阈值+1 天 → STALE 但 status 仍 OK、数量原值、文案含「截至」（禁降级）")
    void staleKeepsOkAndOriginalQuantity() {
        SpareTestKit.Harness h = harnessWith(LocalDateTime.now().minusDays(31));

        ToolExecutionResult r = h.stock("TBL-5#1");
        SparePartStockView v = (SparePartStockView) r.items().get(0);

        assertThat(r.status()).isEqualTo(ToolStatus.OK); // D-05：禁因过期降 EMPTY/UNAVAILABLE
        assertThat(v.dataFreshness()).isEqualTo(DataFreshness.STALE);
        assertThat(v.stockQuantity()).isEqualTo(7L);     // 原值不变
        assertThat(v.stockNote()).contains("截至");      // 文案层外显观测时点
    }

    @Test
    @DisplayName("UNKNOWN：data_as_of=NULL → freshness=UNKNOWN 且 stockUpdatedAt=null（禁 now() 兜底）")
    void nullObservationTimeIsUnknownNeverNow() {
        SpareTestKit.Harness h = harnessWith(null);

        SparePartStockView v = (SparePartStockView) h.stock("TBL-5#1").items().get(0);

        assertThat(v.dataFreshness()).isEqualTo(DataFreshness.UNKNOWN);
        assertThat(v.stockUpdatedAt()).isNull(); // 伪造 now() 时间戳=失败（T-P25 反例同族）
        assertThat(v.stockQuantity()).isEqualTo(7L); // 时间缺失不影响数量真值
    }

    @Test
    @DisplayName("D-15 反例必杀：stockUpdatedAt 必须=data_as_of，禁=行 updated_at（两值不同夹具）")
    void stockUpdatedAtIsDataAsOfNeverRowUpdatedAt() {
        LocalDateTime asOf = LocalDateTime.now().minusDays(2);
        SpareTestKit.Harness h = harnessWith(asOf);

        SparePartStockView v = (SparePartStockView) h.stock("TBL-5#1").items().get(0);

        // 夹具 updated_at 诱饵=2099-01-01（SpareTestKit.stockRow 埋入）——出现即误接
        assertThat(v.stockUpdatedAt()).isNotNull().doesNotContain("2099");
        assertThat(v.stockUpdatedAt()).startsWith(asOf.toString().substring(0, 13));
        // 结构防呆：仓储 SELECT 列清单本身不含 updated_at/created_at（投影层封死）
        assertThat(TwoSparePartStockRepository.STOCK_COLUMNS)
                .doesNotContain("updated_at").doesNotContain("created_at")
                .contains("data_as_of");
    }

    @Test
    @DisplayName("列读失败禁降级 UNKNOWN：SQL 异常上抛 → UPSTREAM_ERROR（T-P12 同型）")
    void columnReadFailureIsUpstreamNotUnknown() {
        SpareTestKit.Harness h = harnessWith(LocalDateTime.now().minusDays(1));
        h.jdbc().failBefore = SpareTestKit.connectionFailure();

        ToolExecutionResult r = h.stock("TBL-5#1");

        assertThat(r.status()).isEqualTo(ToolStatus.ERROR);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_UPSTREAM_ERROR);
        assertThat(r.items()).isEmpty(); // 故障不得转成任何库存/新鲜度结论
    }

    @Test
    @DisplayName("自定义阈值生效：staleAfterDays=1 时 2 天旧行=STALE（配置面非硬编码）")
    void configurableThreshold() {
        SpareTestKit.Harness base = SpareTestKit.emptyHarness(tmp);
        base.jdbc().rows.add(SpareTestKit.stockRow(6, "two-fix-th", "刀库电机", "CNC-850",
                1L, null, LocalDateTime.now().minusDays(2), "two-fixture-th-01",
                null, null, null));
        SpareTestKit.Harness h = SpareTestKit.harness(tmp, base.jdbc(), base.attribution(),
                SpareTestKit.retrievalReturning(java.util.List.of(),
                        new java.util.concurrent.atomic.AtomicInteger(), null), 1);
        SpareTestKit.signInAs("u1");

        SparePartStockView v = (SparePartStockView) h.stock("TBL-6#1").items().get(0);

        assertThat(v.dataFreshness()).isEqualTo(DataFreshness.STALE);
        assertThat(v.stockAvailability()).isEqualTo(StockAvailability.IN_STOCK); // 数量真值不受阈值影响
    }
}
