package com.zl.d47.tool;

import com.zl.d47.knowledge.KnowledgeChunk;
import com.zl.d47.rag.support.CitationText;
import com.zl.d47.tool.adapter.KnowledgeManualSearchAdapter;
import com.zl.d47.tool.port.model.ManualHitView;
import com.zl.d47.tool.port.model.ManualSearchArgs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.zl.d47.tool.ToolTestKit.chunk;

/**
 * G-2 可追溯性（D-01 证真核心①）：命中回查、excerpt 权威截取、缺字段禁补造、relevance 名次。
 */
class KnowledgeToolTraceabilityTest {

    private final KnowledgeChunk c1 = chunk("DOC-CNC-COOLING-001", "DOC-CNC-COOLING-001-C01",
            "数控机床冷却系统维护手册（教学夹具）", "第3章 冷却系统日常巡检", 12,
            "数控机床出现主轴过热报警时，应先检查冷却液液位与冷却泵运行声音。");
    private final KnowledgeChunk c2 = new KnowledgeChunk("DOC-SERVO-TROUBLE-002", null,
            "DOC-SERVO-TROUBLE-002-C02", "伺服驱动器故障排查手册", "MANUAL", "第2章 过载保护",
            null, null, null, "过载报警需核对额定电流与环境温度。", null, null);

    private KnowledgeManualSearchAdapter adapter() {
        return new KnowledgeManualSearchAdapter(
                ToolTestKit.providerOf(ToolTestKit.retrievalReturning(List.of(c1, c2))),
                ToolTestKit.providerOf(ToolTestKit.permissiveGuard()),
                ToolTestKit.publicOnlyPort(),
                ToolTestKit.providerOf(null));
    }

    @Test
    @DisplayName("TR1 命中逐字段可回查（documentId/chunkId/title/section/page 与语料一致）")
    void fieldsTraceable() {
        List<ManualHitView> hits = adapter().searchManual(new ManualSearchArgs("过热", null, null, null));
        assertEquals(2, hits.size());
        assertEquals("DOC-CNC-COOLING-001", hits.get(0).documentId());
        assertEquals("DOC-CNC-COOLING-001-C01", hits.get(0).chunkId());
        assertEquals("第3章 冷却系统日常巡检", hits.get(0).section());
        assertEquals(Integer.valueOf(12), hits.get(0).page());
        assertEquals("DOC-SERVO-TROUBLE-002-C02", hits.get(1).chunkId());
    }

    @Test
    @DisplayName("TR2 excerpt 恒等于 CitationText.excerpt(原文,200)（KP4 权威唯一，禁自造 substring）")
    void excerptUsesAuthority() {
        List<ManualHitView> hits = adapter().searchManual(new ManualSearchArgs("过热", null, null, null));
        assertEquals(CitationText.excerpt(c1.excerpt(), 200), hits.get(0).excerpt());
        assertEquals(c1.excerpt(), hits.get(0).excerpt(), "短片段原样（<200 不截）");
    }

    @Test
    @DisplayName("TR3 缺失字段如实 null/空串（documentVersion/page/url 禁补造）")
    void missingFieldsNotFabricated() {
        ManualHitView hit = adapter().searchManual(new ManualSearchArgs("过载", null, null, null))
                .get(1);
        assertNull(hit.documentVersion(), "c2 无版本→null，禁补 v1/0");
        assertNull(hit.page());
        assertNull(hit.url(), "c2 url=null 原样透传（c1 空串原样）");
    }

    @Test
    @DisplayName("TR4 relevance 为过滤后名次 1..n 严格递增（非伪分数）")
    void relevanceIsRank() {
        List<ManualHitView> hits = adapter().searchManual(new ManualSearchArgs("过热", null, null, null));
        assertEquals(1, hits.get(0).relevance());
        assertEquals(2, hits.get(1).relevance());
        assertTrue(hits.get(1).relevance() > hits.get(0).relevance());
    }

    @Test
    @DisplayName("TR5 topK 截断：topK=1 只出首条且名次连续（越界拒绝在 service 面，本面截断生效）")
    void topKBreak() {
        List<ManualHitView> hits = adapter().searchManual(new ManualSearchArgs("过热", null, null, 1));
        assertEquals(1, hits.size());
        assertEquals(1, hits.get(0).relevance());
    }

    @Test
    @DisplayName("TR6 整改五 sourceId：documentId#chunkId 恒等可反解，跨文档不碰撞")
    void sourceIdStableMapping() {
        List<ManualHitView> hits = adapter().searchManual(new ManualSearchArgs("过热", null, null, null));
        assertEquals("DOC-CNC-COOLING-001#DOC-CNC-COOLING-001-C01", hits.get(0).sourceId());
        // 可反解：split 首个 # → 定位 document/chunk 与视图字段逐字一致
        String[] parts = hits.get(1).sourceId().split("#", 2);
        assertEquals("DOC-SERVO-TROUBLE-002", parts[0]);
        assertEquals("DOC-SERVO-TROUBLE-002-C02", parts[1]);
        assertEquals(java.util.Set.of(hits.get(0).sourceId(), hits.get(1).sourceId()),
                hits.stream().map(ManualHitView::sourceId).collect(java.util.stream.Collectors.toSet()),
                "sourceId 集合无碰撞");
    }

    @Test
    @DisplayName("TR7 整改五 sourceId 幂等：同文档同片段两次检索恒等（稳定追溯键）")
    void sourceIdIdempotent() {
        String a = adapter().searchManual(new ManualSearchArgs("过热", null, null, 1))
                .get(0).sourceId();
        String b = adapter().searchManual(new ManualSearchArgs("冷却 过热", null, null, 1))
                .get(0).sourceId();
        assertEquals(a, b);
    }
}
