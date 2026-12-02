package com.zl.d49.tool;

import com.zl.d49.knowledge.retrieval.RetrievalException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-P23 四源故障矩阵（KP2 异常不伪装成业务态；D-09 禁降级）。
 *
 * <p>四类故障源分别映射：表缺失→UNSUPPORTED/DATA_UNAVAILABLE（禁 EMPTY）；
 * 连接故障→ERROR/UPSTREAM_ERROR（禁 UNKNOWN 结论出栈）；慢源超
 * timeoutMillis=3000→TIMEOUT 且调用计数=1（KP8 不重试）；语料档故障
 * （档①缺失+档② RetrievalException 非 AUTH）→UPSTREAM_ERROR（禁静默落档③
 * 伪装成"数据面不存在"——故障与缺失是两种事实）。</p>
 */
class SpareSourceFailureTest {

    @TempDir
    Path tmp;

    @AfterEach
    void tearDown() {
        SpareTestKit.signOut();
    }

    @Test
    @DisplayName("故障源①表缺失：详情面 UNSUPPORTED/DATA_UNAVAILABLE（异常≠空集，D-08）")
    void absentTableUnsupportedNotEmpty() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().presentTables.remove("two_spare_part_stock");
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.stock("TBL-1#1");

        assertThat(r.status()).isEqualTo(ToolStatus.UNSUPPORTED);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_DATA_UNAVAILABLE);
    }

    @Test
    @DisplayName("故障源②连接故障：详情面 UPSTREAM_ERROR 且无库存 token 出栈（禁吞异常成空）")
    void connectionFailureIsUpstreamNotEmpty() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().failBefore = SpareTestKit.connectionFailure();
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.stock("TBL-1#1");

        assertThat(r.status()).isEqualTo(ToolStatus.ERROR);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_UPSTREAM_ERROR);
        assertThat(String.valueOf(r.items())).doesNotContain("OUT_OF_STOCK");
    }

    @Test
    @DisplayName("故障源③慢源：超 3000ms → TIMEOUT 且端口调用=1（KP8 取消不重试）")
    void slowSourceTimesOutWithoutRetry() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().rows.add(SpareTestKit.publicRow(1, "two-fix-sl", 3L));
        h.jdbc().slowMillis = 3_400; // timeout=3000（catalog L125）+裕量
        SpareTestKit.signInAs("u1");

        long began = System.currentTimeMillis();
        ToolExecutionResult r = h.stock("TBL-1#1");

        assertThat(r.status()).isEqualTo(ToolStatus.TIMEOUT);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_TIMEOUT);
        assertThat(System.currentTimeMillis() - began).isBetween(2_800L, 6_000L);
        assertThat(h.stockCalls().get()).isEqualTo(1); // 重试=调用数 2，红
    }

    @Test
    @DisplayName("故障源④语料档故障（表缺+非 AUTH RetrievalException）→ UPSTREAM，禁静默档③")
    void corpusFailureDoesNotMasqueradeAsStageThree() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().presentTables.remove("two_spare_part_stock");
        AtomicInteger calls = new AtomicInteger();
        h = SpareTestKit.harness(tmp, h.jdbc(), h.attribution(),
                SpareTestKit.retrievalReturning(List.of(), calls,
                        () -> new RetrievalException(
                                com.zl.d49.common.ResultCode.SYSTEM_ERROR,
                                "embedding 服务不可用（fixture）", "RETRIEVAL_DOWN")));
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.query(Map.of("partKeyword", "轴承"));

        assertThat(r.status()).isEqualTo(ToolStatus.ERROR);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_UPSTREAM_ERROR);
        assertThat(r.status()).isNotEqualTo(ToolStatus.UNSUPPORTED); // 故障≠数据面不存在
    }

    @Test
    @DisplayName("档③真不可达（表缺+语料空，无故障）→ UNSUPPORTED 且消息零库存断言词")
    void genuineStageThreeIsUnsupportedWithCleanMessage() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().presentTables.remove("two_spare_part_stock");
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.query(Map.of("partKeyword", "轴承")); // 语料空

        assertThat(r.status()).isEqualTo(ToolStatus.UNSUPPORTED);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_DATA_UNAVAILABLE);
        assertThat(String.valueOf(r.items())).doesNotContain("IN_STOCK")
                .doesNotContain("OUT_OF_STOCK");
    }

    @Test
    @DisplayName("表在场语料轨锁死：档①行缺失（EMPTY）不回落档②（D-08 混叠禁令）")
    void stageOneLockSuppressesCorpusTrackEvenOnError() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        AtomicInteger corpus = new AtomicInteger();
        h = SpareTestKit.harness(tmp, h.jdbc(), h.attribution(),
                SpareTestKit.retrievalReturning(List.of(
                        SpareTestKit.corpusChunk(SpareTestKit.DOC_PUBLIC, "C9", "4.1")),
                        corpus, null));
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.query(Map.of("partKeyword", "不存在的件")); // 表在，行 0

        assertThat(r.status()).isEqualTo(ToolStatus.EMPTY);
        assertThat(corpus.get()).isZero(); // 语料轨被档①锁定，绝不消费
    }

    @Test
    @DisplayName("TIMEOUT 照常落账（decision=ALLOW+status=TIMEOUT，审计面不丢超时事件）")
    void timeoutStillLedgered() throws Exception {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().rows.add(SpareTestKit.publicRow(2, "two-fix-tl", 1L));
        h.jdbc().slowMillis = 3_400;
        SpareTestKit.signInAs("u1");

        h.stock("TBL-2#1");

        List<String> lines = h.ledgerLines();
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0)).contains("\"status\":\"TIMEOUT\"");
    }
}
