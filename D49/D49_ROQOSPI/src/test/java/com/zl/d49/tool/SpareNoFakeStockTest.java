package com.zl.d49.tool;

import com.zl.d49.tool.port.model.SparePartView;
import com.zl.d49.tool.port.model.StockAvailability;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-P25 假库存禁令（需求②核心负例：corpus 3388B 内「库存/数量/价格/stock/price」
 * 0 命中——档②任何"有货/无货/N 件"结论必为幻觉，F06 实测锚）。
 *
 * <p>锁三点：①档②出栈三要素恒 UNKNOWN/null、partCode 恒「UNKNOWN」字面（禁从
 * 语料"关单填备件编号"句造备件码）；②档②全链序列化文本零库存断言 token；
 * ③档②证据文本进 sectionRef/partName 但不进库存字段（证据≠数据）。</p>
 */
class SpareNoFakeStockTest {

    @TempDir
    Path tmp;

    @AfterEach
    void tearDown() {
        SpareTestKit.signOut();
    }

    /** 表缺失 + 语料在场=档②（备件规范句含"备件编号"字样——最易被幻觉成库存的语料）。 */
    private SpareTestKit.Harness stageTwo(Path tmp) {
        SpareTestKit.Harness base = SpareTestKit.emptyHarness(tmp);
        base.jdbc().presentTables.remove("two_spare_part_stock");
        base.attribution().byDoc.put(SpareTestKit.DOC_PUBLIC,
                SpareTestKit.publicDoc(SpareTestKit.DOC_PUBLIC));
        return SpareTestKit.harness(tmp, base.jdbc(), base.attribution(),
                SpareTestKit.retrievalReturning(List.of(
                        SpareTestKit.corpusChunk(SpareTestKit.DOC_PUBLIC, "C02", "3.2 备件管理")),
                        new AtomicInteger(), null));
    }

    @Test
    @DisplayName("档②三要素恒空：quantity/unit/updatedAt=null、availability=UNKNOWN、禁 0 冒充")
    void corpusTrackNeverFillsStockTriplet() {
        SpareTestKit.Harness h = stageTwo(tmp);
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.query(Map.of("partKeyword", "备件"));

        assertThat(r.status()).isEqualTo(ToolStatus.OK); // 证据命中是合法 OK
        SparePartView v = (SparePartView) r.items().get(0);
        assertThat(v.stockQuantity()).isNull(); // null≠0：无源禁写 0（0=OUT_OF_STOCK 语义位）
        assertThat(v.stockUnit()).isNull();
        assertThat(v.stockUpdatedAt()).isNull();
        assertThat(v.stockAvailability()).isEqualTo(StockAvailability.UNKNOWN);
    }

    @Test
    @DisplayName("档② partCode 恒 UNKNOWN 字面：语料「备件编号」句禁被造码搬运")
    void partCodeStaysUnknownLiteralInEvidenceTrack() {
        SpareTestKit.Harness h = stageTwo(tmp);
        SpareTestKit.signInAs("u1");

        SparePartView v = (SparePartView) h.query(Map.of("partKeyword", "备件")).items().get(0);

        assertThat(v.partCode()).isEqualTo("UNKNOWN"); // 禁 SPARE-xxx 造码（catalog v6 外显）
        assertThat(v.sectionRef()).isEqualTo(SpareTestKit.DOC_PUBLIC + "#C02"); // 证据锚真值
    }

    @Test
    @DisplayName("档②全链零库存断言 token：items 序列化无 IN_STOCK/OUT_OF_STOCK/数量短语")
    void evidenceTrackEmitsNoStockAssertionTokens() {
        SpareTestKit.Harness h = stageTwo(tmp);
        SpareTestKit.signInAs("u1");

        String all = String.valueOf(h.query(Map.of("partKeyword", "备件")).items());

        assertThat(all).doesNotContain("IN_STOCK").doesNotContain("OUT_OF_STOCK");
        assertThat(all).doesNotMatch(".*库存[^；]*\\d+.*"); // 「库存 N」相邻断言=幻觉形态
        assertThat(all).doesNotMatch(".*\\d+\\s*(件|个|套).*"); // 数字+量词短语禁入
        assertThat(all).contains("无法判断"); // 免责文案在场（模型不越过 Tool Result，KP2）
    }

    @Test
    @DisplayName("档③全不可达：UNSUPPORTED 且异常文案零库存词（Disabled STAGE3_MESSAGE 锁）")
    void stageThreeMessageCarriesNoStockWords() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().presentTables.remove("two_spare_part_stock");
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.query(Map.of("partKeyword", "备件")); // 语料空+表缺

        assertThat(r.status()).isEqualTo(ToolStatus.UNSUPPORTED);
        String all = r.status() + " " + r.reasonCode() + " " + r.items();
        assertThat(all).doesNotContain("IN_STOCK").doesNotContain("OUT_OF_STOCK");
        // STAGE3 文案本体（档③唯一权威出处）逐词检查
        assertThat(com.zl.d49.tool.adapter.DisabledSparePartQueryAdapter.STAGE3_MESSAGE)
                .doesNotMatch(".*有货；.*").doesNotContain("充足").doesNotContain("紧缺");
    }

    @Test
    @DisplayName("真值档对照臂：档①行数据缺失列同样 UNKNOWN（真值面与证据面同禁无源断言）")
    void truthTrackNullQuantityAlsoUnknown() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().rows.add(SpareTestKit.stockRow(30, "two-fix-nq", "未知量件", "CNC-850",
                null, null, null, "two-fixture-nq-01", null, null, null)); // 三列全 NULL
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.query(Map.of("partKeyword", "未知量"));

        assertThat(r.status()).isEqualTo(ToolStatus.OK); // 行在（有证据行），值缺
        SparePartView v = (SparePartView) r.items().get(0);
        assertThat(v.stockQuantity()).isNull();
        assertThat(v.stockAvailability()).isEqualTo(StockAvailability.UNKNOWN);
        assertThat(v.stockNote()).contains("数量未录入＝未知").contains("不得据本结果判断有货/无货");
    }

    @Test
    @DisplayName("跨语料防搬运：库存字样若在语料出现也只是 sectionRef 文本，不进字段")
    void stockWordInsideCorpusTextStaysInert() {
        SpareTestKit.Harness base = SpareTestKit.emptyHarness(tmp);
        base.jdbc().presentTables.remove("two_spare_part_stock");
        base.attribution().byDoc.put(SpareTestKit.DOC_PUBLIC,
                SpareTestKit.publicDoc(SpareTestKit.DOC_PUBLIC));
        SpareTestKit.Harness h = SpareTestKit.harness(tmp, base.jdbc(), base.attribution(),
                SpareTestKit.retrievalReturning(List.of(new com.zl.d49.knowledge.KnowledgeChunk(
                        SpareTestKit.DOC_PUBLIC, "CX1", "库存管理制度", "manual", "9.1", 2,
                        "备件库存每季度盘点一次，低于安全库存需采购。", null)),
                        new AtomicInteger(), null));
        SpareTestKit.signInAs("u1");

        SparePartView v = (SparePartView) h.query(Map.of("partKeyword", "库存")).items().get(0);

        // 语料提及"库存"两字不改变三要素——模型若从此句推断"有货"即越过 Tool Result（KP2）
        assertThat(v.stockAvailability()).isEqualTo(StockAvailability.UNKNOWN);
        assertThat(v.stockQuantity()).isNull();
        assertThat(v.partName()).isEqualTo("9.1"); // 章节定位是证据，不是数据
    }
}
