package com.zl.d47.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d47.access.AccessGuard;
import com.zl.d47.knowledge.KnowledgeChunk;
import com.zl.d47.knowledge.KnowledgeCorpus;
import com.zl.d47.knowledge.KnowledgeProperties;
import com.zl.d47.knowledge.KnowledgeRetrievalService;
import com.zl.d47.tool.adapter.KnowledgeManualSearchAdapter;
import com.zl.d47.tool.port.model.DocumentAttribution;
import com.zl.d47.tool.port.model.ManualHitView;
import com.zl.d47.tool.port.model.ManualSearchArgs;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.zl.d47.tool.ToolTestKit.chunk;

/**
 * 整改一核心证据：权限/参数谓词在评分与 maxSources 截断<b>之前</b>生效。
 *
 * <p>本类用<b>真实 KnowledgeCorpus（classpath 3 篇 8 片段）+ 真实
 * KnowledgeRetrievalService</b>（非 mock）证明：被拒文档的片段不进入评分池，
 * 因此不占截断名额，排名靠后的合法命中可"回填"——这是与"检索后过滤"
 * 旧流程的可判别差异（旧流程同场景结果必少于此数）。</p>
 */
class KnowledgeToolPrefilterTest {

    private static KnowledgeRetrievalService realService;

    @BeforeAll
    static void buildRealRetrieval() {
        KnowledgeProperties props = new KnowledgeProperties();
        props.setMaxSources(3); // 生产同值（main yml max-sources=3）
        KnowledgeCorpus corpus = new KnowledgeCorpus(new ObjectMapper(), props);
        corpus.load();
        realService = new KnowledgeRetrievalService(corpus, props);
    }

    /** PF-02：谓词逐片段生效（调用次数=全语料片段数，证明过滤先于 limit）。 */
    @Test
    @DisplayName("PF-02 谓词作用于全部 8 片段（评分/截断前），调用数==语料规模")
    void filterRunsPerCandidateBeforeTruncation() {
        AtomicInteger tested = new AtomicInteger();
        List<KnowledgeChunk> out = realService.search("冷却液液位报警检查",
                chunk -> { tested.incrementAndGet(); return true; });
        assertEquals(8, tested.get(), "8 片段全部过谓词（后过滤实现此数会 ≤3）");
        assertEquals(3, out.size(), "maxSources=3 截断仍生效");
    }

    /** PF-05/PF-06：被拒文档不占 Top-K 名额，合法低排名命中回填（合成语料全控场景）。 */
    @Test
    @DisplayName("PF-05/06 拒 D2 后 Top-3 满员回填 D1/D3/D4——旧流程仅 2 条（铁证差=被拒数）")
    void deniedDocumentFreesSlot() {
        // 合成 5 篇各 1 片段，全部命中"冷却液"，评分并列→chunkId 升序稳定排序：
        // 基线 top3 = D1,D2,D3；拒 D2 → 前移结果应为 D1,D3,D4（满员），
        // 检索后过滤旧流程只能得 D1,D3（D4 从未进候选，名额被 D2 烧掉）
        List<KnowledgeChunk> synth = List.of(
                chunk("SYN-D1", "SYN-D1-C01", "冷却手册一", "第1章", 1, "冷却液巡检说明一。"),
                chunk("SYN-D2", "SYN-D2-C01", "冷却手册二", "第2章", 2, "冷却液巡检说明二。"),
                chunk("SYN-D3", "SYN-D3-C01", "冷却手册三", "第3章", 3, "冷却液巡检说明三。"),
                chunk("SYN-D4", "SYN-D4-C01", "冷却手册四", "第4章", 4, "冷却液巡检说明四。"),
                chunk("SYN-D5", "SYN-D5-C01", "冷却手册五", "第5章", 5, "冷却液巡检说明五。"));
        KnowledgeCorpus corpus = new KnowledgeCorpus(new ObjectMapper(), props3()) {
            @Override
            public List<KnowledgeChunk> allChunks() {
                return synth;
            }
        };
        KnowledgeRetrievalService svc = new KnowledgeRetrievalService(corpus, props3());
        Predicate<KnowledgeChunk> denyD2 = c -> !"SYN-D2".equals(c.documentId());

        List<KnowledgeChunk> baseline = svc.search("冷却液");
        assertEquals(List.of("SYN-D1-C01", "SYN-D2-C01", "SYN-D3-C01"),
                baseline.stream().map(KnowledgeChunk::chunkId).toList(), "基线 top3 前提");
        List<KnowledgeChunk> filtered = svc.search("冷却液", denyD2);
        List<KnowledgeChunk> oldFlow = baseline.stream().filter(denyD2).toList();

        assertEquals(List.of("SYN-D1-C01", "SYN-D3-C01", "SYN-D4-C01"),
                filtered.stream().map(KnowledgeChunk::chunkId).toList(), "前移：D4 回填满员");
        assertEquals(List.of("SYN-D1-C01", "SYN-D3-C01"),
                oldFlow.stream().map(KnowledgeChunk::chunkId).toList(),
                "反事实：检索后过滤必缺额（旧缺陷锁定）");
    }

    private static KnowledgeProperties props3() {
        KnowledgeProperties p = new KnowledgeProperties();
        p.setMaxSources(3);
        return p;
    }

    /** PF-01/整改三：真语料经 adapter——表 miss（UNKNOWN）文档全 fail-closed。 */
    @Test
    @DisplayName("PF-03 全部命中未登记（UNKNOWN）→ adapter 结果空（旧实现会全量放行）")
    void unknownCorpusFailClosedEndToEnd() {
        KnowledgeManualSearchAdapter adapter = new KnowledgeManualSearchAdapter(
                ToolTestKit.providerOf(realService),
                ToolTestKit.providerOf(MockitoGuard.allowing()),
                // 空表：所有 corpus docId resolve→UNKNOWN（整改三语义）
                ToolTestKit.portOf(Map.of()),
                ToolTestKit.providerOf(null));
        List<ManualHitView> hits = adapter.searchManual(new ManualSearchArgs("冷却液", null, null, null));
        assertTrue(hits.isEmpty(), "UNKNOWN 必须 fail-closed——修复前此处 3 条全放行");
    }

    /** 显式 PUBLIC 登记（DB 实测语料即此形态）经 adapter 正常放行。 */
    @Test
    @DisplayName("PF-04 语料显式 PUBLIC 登记→正常出结果且谓词先行（对照用例）")
    void publicCorpusPasses() {
        Map<String, DocumentAttribution> table = Map.of(
                "DOC-CNC-COOLING-001", DocumentAttribution.publicOf("DOC-CNC-COOLING-001", "1"),
                "DOC-SERVO-TROUBLE-002", DocumentAttribution.publicOf("DOC-SERVO-TROUBLE-002", "1"),
                "DOC-WORKORDER-SPEC-003", DocumentAttribution.publicOf("DOC-WORKORDER-SPEC-003", "1"));
        KnowledgeManualSearchAdapter adapter = new KnowledgeManualSearchAdapter(
                ToolTestKit.providerOf(realService),
                ToolTestKit.providerOf(MockitoGuard.allowing()),
                ToolTestKit.portOf(table), ToolTestKit.providerOf(null));
        List<ManualHitView> hits = adapter.searchManual(new ManualSearchArgs("冷却液", null, null, null));
        assertFalse(hits.isEmpty());
        assertTrue(hits.stream().allMatch(h ->
                Set.of("DOC-CNC-COOLING-001", "DOC-SERVO-TROUBLE-002", "DOC-WORKORDER-SPEC-003")
                        .contains(h.documentId())));
        // sourceId 与 documentId/chunkId 恒等可反解（整改五在真语料面复核）
        assertTrue(hits.get(0).sourceId().startsWith(hits.get(0).documentId() + "#"));
    }

    /** documentId 参数谓词同样前移：限定文档后候选池只含该文档。 */
    @Test
    @DisplayName("PF-10 documentId/section 参数过滤进入检索谓词（同受截断前移红利）")
    void argFilterIsPrefilterToo() {
        AtomicInteger tested = new AtomicInteger();
        KnowledgeManualSearchAdapter adapter = new KnowledgeManualSearchAdapter(
                ToolTestKit.providerOf(new KnowledgeRetrievalService(
                        corpusOf(), props3()) {
                    @Override
                    public List<KnowledgeChunk> search(String query,
                                                       Predicate<KnowledgeChunk> candidateFilter) {
                        // 计数包装：证明 adapter 构造的谓词确实下传到了检索层
                        return super.search(query, c -> { tested.incrementAndGet();
                            return candidateFilter.test(c); });
                    }
                }),
                ToolTestKit.providerOf(MockitoGuard.allowing()),
                ToolTestKit.portOf(publicTable()), ToolTestKit.providerOf(null));
        List<ManualHitView> hits = adapter.searchManual(
                new ManualSearchArgs("报警", "DOC-SERVO-TROUBLE-002", null, null));
        assertTrue(tested.get() >= 8, "谓词下传检索层且逐候选执行：" + tested.get());
        assertTrue(hits.stream().allMatch(h -> "DOC-SERVO-TROUBLE-002".equals(h.documentId())));
    }

    private static KnowledgeCorpus corpusOf() {
        KnowledgeCorpus c = new KnowledgeCorpus(new ObjectMapper(), props3());
        c.load();
        return c;
    }

    private static Map<String, DocumentAttribution> publicTable() {
        return Map.of(
                "DOC-CNC-COOLING-001", DocumentAttribution.publicOf("DOC-CNC-COOLING-001", "1"),
                "DOC-SERVO-TROUBLE-002", DocumentAttribution.publicOf("DOC-SERVO-TROUBLE-002", "1"),
                "DOC-WORKORDER-SPEC-003", DocumentAttribution.publicOf("DOC-WORKORDER-SPEC-003", "1"));
    }

    /** 放行 guard 工厂（permissive 需要 policy，此处用 mock 简化）。 */
    private static final class MockitoGuard {
        static AccessGuard allowing() {
            return org.mockito.Mockito.mock(AccessGuard.class);
        }
    }
}
