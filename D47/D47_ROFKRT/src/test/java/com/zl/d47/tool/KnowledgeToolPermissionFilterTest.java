package com.zl.d47.tool;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.zl.d47.access.AccessGuard;
import com.zl.d47.knowledge.KnowledgeChunk;
import com.zl.d47.tool.adapter.KnowledgeManualSearchAdapter;
import com.zl.d47.tool.port.model.DocumentAttribution;
import com.zl.d47.tool.port.model.ManualHitView;
import com.zl.d47.tool.port.model.ManualSearchArgs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.zl.d47.tool.ToolTestKit.chunk;
import static com.zl.d47.tool.ToolTestKit.providerOf;

/**
 * G-1 鉴权分支真实执行（D47 决定性门禁；专项整改改造）。
 *
 * <p>硬判据（整改三后口径）：{@code requireDocumentVisible} 调用次数==ATTRIBUTED
 * 文档数；0 即假绿重演。三态语义：PUBLIC 必须<b>显式登记</b>（替身表内 publicOf），
 * 表 miss=UNKNOWN=fail-closed——旧"缺表当公共"用例（PF3 原语义）已按整改废弃。</p>
 */
class KnowledgeToolPermissionFilterTest {

    private final KnowledgeChunk pub = chunk("DOC-PUBLIC-999", "DOC-PUBLIC-999-C01",
            "公共教学片段", "第1章", 1, "冷却液液位低于下刻线时必须停机补充同型号冷却液。");
    private final KnowledgeChunk alien1 = chunk("DOC-X1", "DOC-X1-C01",
            "越权文档甲标题LEAK-MARK-X1", "第2章", 2, "越权内容甲LEAK-MARK-X1-E。");
    private final KnowledgeChunk alien2 = chunk("DOC-X2", "DOC-X2-C01",
            "越权文档乙标题LEAK-MARK-X2", "第3章", 3, "越权内容乙LEAK-MARK-X2-E。");
    private final KnowledgeChunk unregistered = chunk("DOC-GHOST-404", "DOC-GHOST-404-C01",
            "未登记文档标题GHOST-MARK", "第4章", 4, "未登记内容GHOST-MARK-E。");

    /** 显式登记面（整改三：PUBLIC 来自登记行，不来自缺表）。 */
    private final Map<String, DocumentAttribution> attributed = Map.of(
            "DOC-PUBLIC-999", DocumentAttribution.publicOf("DOC-PUBLIC-999", "v7"),
            "DOC-X1", DocumentAttribution.attributed("DOC-X1", "T-X", "D-X", "dev:x-1", "v1"),
            "DOC-X2", DocumentAttribution.attributed("DOC-X2", "T-X", "D-X", "dev:x-2", "v1"));

    private KnowledgeManualSearchAdapter adapter(AccessGuard guard,
                                                 Map<String, DocumentAttribution> table,
                                                 List<KnowledgeChunk> corpus) {
        return new KnowledgeManualSearchAdapter(
                providerOf(ToolTestKit.retrievalReturning(corpus)),
                providerOf(guard), ToolTestKit.portOf(table), providerOf(null));
    }

    private ListAppender<ILoggingEvent> captureLog() {
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        ((Logger) LoggerFactory.getLogger(KnowledgeManualSearchAdapter.class)).addAppender(appender);
        return appender;
    }

    @Test
    @DisplayName("PF1 部分越权：2 带归因命中全部被拒→仅公共命中入结果，LEAK=0（T-P05）")
    void partialDenial() {
        AccessGuard guard = ToolTestKit.denyingGuard();
        List<ManualHitView> hits = adapter(guard, attributed, List.of(pub, alien1, alien2))
                .searchManual(new ManualSearchArgs("冷却", null, null, null));
        assertEquals(List.of("DOC-PUBLIC-999-C01"),
                hits.stream().map(ManualHitView::chunkId).toList());
        assertTrue(hits.stream().noneMatch(h -> String.valueOf(h.title()).contains("LEAK-MARK")),
                "LEAK=0：越权标题禁入结果");
    }

    @Test
    @DisplayName("PF2 G-1 硬判据：requireDocumentVisible 调用次数==ATTRIBUTED 文档数（==2，非 0）")
    void callCountEqualsAttributedHits() {
        AccessGuard guard = ToolTestKit.denyingGuard();
        adapter(guard, attributed, List.of(pub, alien1, alien2))
                .searchManual(new ManualSearchArgs("冷却", null, null, null));
        Mockito.verify(guard, Mockito.times(2)).requireDocumentVisible(
                Mockito.eq("T-X"), Mockito.eq("D-X"), Mockito.any());
    }

    @Test
    @DisplayName("PF3 显式 PUBLIC 登记不触发 guard 判定（三态分列：PUBLIC≠ATTRIBUTED≠UNKNOWN）")
    void publicRegisteredBypassGuard() {
        AccessGuard guard = ToolTestKit.permissiveGuard();
        // pub=PUBLIC 登记、alien1=UNKNOWN（缺表）：guard 只该判 ATTRIBUTED（0 个），
        // UNKNOWN fail-closed 丢弃且不进 guard
        List<ManualHitView> hits = adapter(guard,
                Map.of("DOC-PUBLIC-999", DocumentAttribution.publicOf("DOC-PUBLIC-999", "v7")),
                List.of(pub, alien1)).searchManual(new ManualSearchArgs("冷却", null, null, null));
        assertEquals(List.of("DOC-PUBLIC-999-C01"),
                hits.stream().map(ManualHitView::chunkId).toList(),
                "UNKNOWN 文档必须被 fail-closed 丢弃（整改三核心断言）");
        Mockito.verify(guard, Mockito.never()).requireDocumentVisible(
                Mockito.any(), Mockito.any(), Mockito.any());
    }

    /** 同租户放行 guard：Mockito mock 默认 doNothing（PF4/PF7 用，与 denyingGuard 对照）。 */
    private static AccessGuard allowingGuard() {
        return Mockito.mock(AccessGuard.class);
    }

    @Test
    @DisplayName("PF4 全放行：有归因且 guard 通过→保留且归因三列+表 version 回填（非 null 假面）")
    void attributedKeepsColumns() {
        AccessGuard guard = allowingGuard();
        List<ManualHitView> hits = adapter(guard, attributed, List.of(pub, alien1, alien2))
                .searchManual(new ManualSearchArgs("冷却", null, null, null));
        assertEquals(3, hits.size());
        ManualHitView x1 = hits.stream().filter(h -> "DOC-X1".equals(h.documentId()))
                .findFirst().orElseThrow();
        assertEquals("T-X", x1.tenantId());
        assertEquals("D-X", x1.deptId());
        assertEquals("dev:x-1", x1.deviceId());
        assertEquals("v1", x1.documentVersion(), "整改三：version 取登记表权威列");
    }

    @Test
    @DisplayName("PF5 日志面：hits/denied/blocked/visible/docs* 计数正确且越权内容零出现")
    void observabilityLine() {
        ListAppender<ILoggingEvent> appender = captureLog();
        try {
            adapter(ToolTestKit.denyingGuard(), attributed, List.of(pub, alien1, alien2))
                    .searchManual(new ManualSearchArgs("冷却液液位", null, null, null));
            String line = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .filter(m -> m.startsWith("tool=search_fault_manual"))
                    .reduce((a, b) -> b).orElseThrow();
            assertTrue(line.contains("mode=LEXICAL")
                            && line.contains("hits=3") && line.contains("denied=2")
                            && line.contains("blocked=0") && line.contains("visible=1")
                            && line.contains("docsPublic=1") && line.contains("docsAttributed=2"),
                    line);
            assertFalse(line.contains("冷却液液位"), "query 原文禁入日志");
            assertFalse(line.contains("LEAK-MARK"), "越权内容禁入日志");
        } finally {
            ((Logger) LoggerFactory.getLogger(KnowledgeManualSearchAdapter.class))
                    .detachAppender(appender);
        }
    }

    @Test
    @DisplayName("PF6 fail-closed：guard 缺席时带归因/未登记命中丢弃，仅显式 PUBLIC 保留")
    void guardAbsentFailClosed() {
        List<ManualHitView> hits = adapter(null, attributed, List.of(pub, alien1, alien2, unregistered))
                .searchManual(new ManualSearchArgs("冷却", null, null, null));
        assertEquals(1, hits.size());
        assertEquals("DOC-PUBLIC-999-C01", hits.get(0).chunkId());
    }

    @Test
    @DisplayName("PF7 admin/USER 差异只来自 guard 行为（H5 适配器零自比：同输入同端口）")
    void identityDifferenceOnlyViaGuard() {
        AccessGuard allow = allowingGuard();
        AccessGuard deny = ToolTestKit.denyingGuard();
        int allowed = adapter(allow, attributed, List.of(pub, alien1, alien2))
                .searchManual(new ManualSearchArgs("冷却", null, null, null)).size();
        int denied = adapter(deny, attributed, List.of(pub, alien1, alien2))
                .searchManual(new ManualSearchArgs("冷却", null, null, null)).size();
        assertEquals(3, allowed);
        assertEquals(1, denied);
    }

    @Test
    @DisplayName("PF8 UNKNOWN 三面零出现：未登记文档 LEAK 串禁入结果与日志（整改三扩展）")
    void unknownNeverLeaks() {
        ListAppender<ILoggingEvent> appender = captureLog();
        try {
            List<ManualHitView> hits = adapter(allowingGuard(), attributed,
                    List.of(pub, unregistered)).searchManual(new ManualSearchArgs("未登记", null, null, null));
            assertTrue(hits.stream().noneMatch(h -> String.valueOf(h.title()).contains("GHOST-MARK")),
                    "UNKNOWN 文档禁入结果");
            String line = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .filter(m -> m.startsWith("tool=search_fault_manual"))
                    .reduce((a, b) -> b).orElseThrow();
            assertFalse(line.contains("GHOST-MARK"), "UNKNOWN 内容禁入日志");
            assertTrue(line.contains("blocked=1") && line.contains("docsUnknown=1"), line);
        } finally {
            ((Logger) LoggerFactory.getLogger(KnowledgeManualSearchAdapter.class))
                    .detachAppender(appender);
        }
    }
}
