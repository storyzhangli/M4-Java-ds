package com.zl.d49.tool;

import com.zl.d49.tool.port.model.StockAvailability;
import com.zl.d49.tool.port.model.SparePartView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-P19 无库存三分对照（需求②"无库存"，D-08）。
 *
 * <p>三种"没有"绝不互写：数量真值 0→{@code OK+OUT_OF_STOCK}；行缺失（表在场）→
 * {@code EMPTY}；数据面不可达（表不存在）→{@code UNSUPPORTED/DATA_UNAVAILABLE}。
 * 后两者 {@code stockAvailability=UNKNOWN}（≠OUT_OF_STOCK）且出栈无库存 token——
 * 把"表不存在/行缺失"写成"无货"正是需求②要杀死的虚假结论形态。</p>
 */
class SpareEmptyVsUnavailableTest {

    @TempDir
    Path tmp;

    @AfterEach
    void tearDown() {
        SpareTestKit.signOut();
    }

    @Test
    @DisplayName("三分①：数量真值 0 → OK + OUT_OF_STOCK（有行可证才允许肯定式结论）")
    void trueZeroIsOutOfStockWithOk() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().rows.add(SpareTestKit.publicRow(1, "two-fix-zero", 0L));
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.stock("TBL-1#1");

        assertThat(r.status()).isEqualTo(ToolStatus.OK);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_OK);
        assertThat(r.items()).hasSize(1);
        var view = (com.zl.d49.tool.port.model.SparePartStockView) r.items().get(0);
        assertThat(view.stockAvailability()).isEqualTo(StockAvailability.OUT_OF_STOCK);
        assertThat(view.stockQuantity()).isZero(); // 0 原值保真（≠null）
    }

    @Test
    @DisplayName("三分②：表在场行缺失 → EMPTY 且禁 OUT_OF_STOCK（数据可达但无该备件）")
    void missingRowIsEmptyNotOutOfStock() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.stock("TBL-99#1"); // 表在、id 无行

        assertThat(r.status()).isEqualTo(ToolStatus.EMPTY);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_EMPTY);
        assertThat(r.items()).isEmpty();
        assertThat(r.totalCount()).isZero();
        assertThat(r.toString() + String.valueOf(r.items())).doesNotContain("OUT_OF_STOCK");
    }

    @Test
    @DisplayName("三分③：表不存在 → UNSUPPORTED/DATA_UNAVAILABLE，全链无库存 token（P0-2 闸）")
    void absentTableIsUnsupportedNeverEmpty() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().presentTables.remove("two_spare_part_stock");
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.stock("TBL-1#1");

        assertThat(r.status()).isEqualTo(ToolStatus.UNSUPPORTED);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_DATA_UNAVAILABLE);
        assertThat(r.items()).isEmpty();
        String all = r.status() + " " + r.reasonCode() + " " + r.items();
        assertThat(all).doesNotContain("IN_STOCK").doesNotContain("OUT_OF_STOCK");
        // 探测闸铁证：表缺失时业务 SELECT 不得发生（仅 1 次 information_schema）
        assertThat(h.jdbc().selects.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("台账三态互异 + targetRef=D-19 partRef 键命中（可复算，禁原文）")
    void threeLedgerRowsDistinctStatusesWithPartRefTarget() throws Exception {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().rows.add(SpareTestKit.publicRow(2, "two-fix-z", 0L));
        SpareTestKit.signInAs("u1");
        h.stock("TBL-2#1");   // OK
        h.stock("TBL-98#1");  // EMPTY
        h.jdbc().presentTables.remove("two_spare_part_stock");
        h.stock("TBL-2#1");   // UNSUPPORTED

        List<String> lines = h.ledgerLines();
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0)).contains("\"status\":\"OK\"");
        assertThat(lines.get(1)).contains("\"status\":\"EMPTY\"");
        assertThat(lines.get(2)).contains("\"status\":\"UNSUPPORTED\""); // 三态互异
        // targetRef=sha256(TBL-2#1)（可复算对账，§7.4-③ 档位前缀=TBL-/SPARE- 形态）
        String sha = com.zl.d49.tool.audit.ToolCallLedger.sha256Hex("TBL-2#1");
        assertThat(lines.get(0)).contains("\"targetRef\":\"" + sha + "\"");
        assertThat(lines.get(0)).doesNotContain("TBL-2#1"); // KP6 禁原文
    }

    @Test
    @DisplayName("检索面表在行缺=EMPTY 不落档②（mermaid 档锁死语义，防回落混叠）")
    void stage1LocksEvenWhenEmpty() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        var corpusCalls = new java.util.concurrent.atomic.AtomicInteger();
        h = SpareTestKit.harness(tmp, h.jdbc(), h.attribution(),
                SpareTestKit.retrievalReturning(
                        List.of(SpareTestKit.corpusChunk(SpareTestKit.DOC_PUBLIC, "C1", "3.2")),
                        corpusCalls, null));
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.query(Map.of("partKeyword", "轴承")); // 表在、行 0 命中

        assertThat(r.status()).isEqualTo(ToolStatus.EMPTY); // 不是档②的 OK
        assertThat(corpusCalls.get()).isZero();             // 档②未被触发
        assertThat(r.items()).isEmpty();
    }

    /** items 视图类型抽查（详情面视图出栈形态）。 */
    @Test
    @DisplayName("详情面 SPARE-UNKNOWN 形：TOOL_OK 单行三要素全 UNKNOWN（禁加码/禁 UNSUPPORTED）")
    void explicitUnknownRefIsOkWithUnknownTriplet() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.stock("SPARE-UNKNOWN");

        assertThat(r.status()).isEqualTo(ToolStatus.OK); // D-05：显式未知是合法数据不是故障
        var view = (com.zl.d49.tool.port.model.SparePartStockView) r.items().get(0);
        assertThat(view.stockAvailability()).isEqualTo(StockAvailability.UNKNOWN);
        assertThat(view.stockQuantity()).isNull();
        assertThat(view.dataFreshness())
                .isEqualTo(com.zl.d49.tool.port.model.SparePartStockView.DataFreshness.UNKNOWN);
        assertThat(view.stockNote()).contains("不得据本结果判断有货/无货");
    }
}
