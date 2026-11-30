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
 * G-1 鉴权分支真实执行（D47 决定性门禁）：F03 死分支复活证据面。
 *
 * <p>硬判据：{@code requireDocumentVisible} 调用次数==带归因命中数；0 即假绿重演。
 * 任何过滤用例必须断言调用次数（KP9——恒假短路曾在 D45~D46 生产"结果码全对的假绿"）。</p>
 */
class KnowledgeToolPermissionFilterTest {

    private final KnowledgeChunk pub = chunk("DOC-PUBLIC-999", "DOC-PUBLIC-999-C01",
            "公共教学片段", "第1章", 1, "冷却液液位低于下刻线时必须停机补充同型号冷却液。");
    private final KnowledgeChunk alien1 = chunk("DOC-X1", "DOC-X1-C01",
            "越权文档甲标题LEAK-MARK-X1", "第2章", 2, "越权内容甲LEAK-MARK-X1-E。");
    private final KnowledgeChunk alien2 = chunk("DOC-X2", "DOC-X2-C01",
            "越权文档乙标题LEAK-MARK-X2", "第3章", 3, "越权内容乙LEAK-MARK-X2-E。");

    private final Map<String, DocumentAttribution> attributed = Map.of(
            "DOC-X1", new DocumentAttribution("T-X", "D-X", "dev:x-1"),
            "DOC-X2", new DocumentAttribution("T-X", "D-X", "dev:x-2"));

    private KnowledgeManualSearchAdapter adapter(AccessGuard guard,
                                                 Map<String, DocumentAttribution> table) {
        return new KnowledgeManualSearchAdapter(
                providerOf(ToolTestKit.retrievalReturning(List.of(pub, alien1, alien2))),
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
        List<ManualHitView> hits = adapter(guard, attributed)
                .searchManual(new ManualSearchArgs("冷却", null, null, null));
        assertEquals(List.of("DOC-PUBLIC-999-C01"),
                hits.stream().map(ManualHitView::chunkId).toList());
        assertTrue(hits.stream().noneMatch(h -> String.valueOf(h.title()).contains("LEAK-MARK")),
                "LEAK=0：越权标题禁入结果");
    }

    @Test
    @DisplayName("PF2 G-1 硬判据：requireDocumentVisible 调用次数==带归因命中数（==2，非 0）")
    void callCountEqualsAttributedHits() {
        AccessGuard guard = ToolTestKit.denyingGuard();
        adapter(guard, attributed).searchManual(new ManualSearchArgs("冷却", null, null, null));
        Mockito.verify(guard, Mockito.times(2)).requireDocumentVisible(
                Mockito.eq("T-X"), Mockito.eq("D-X"), Mockito.any());
    }

    @Test
    @DisplayName("PF3 公共命中不触发归因判定（调用数只数带归因的，不多不少）")
    void publicHitsBypassGuard() {
        AccessGuard guard = ToolTestKit.permissiveGuard();
        adapter(guard, Map.of()).searchManual(new ManualSearchArgs("冷却", null, null, null));
        Mockito.verify(guard, Mockito.never()).requireDocumentVisible(
                Mockito.any(), Mockito.any(), Mockito.any());
    }

    /** 同租户放行 guard：Mockito mock 默认 doNothing（PF4/PF7 用，与 denyingGuard 对照）。 */
    private static AccessGuard allowingGuard() {
        return Mockito.mock(AccessGuard.class);
    }

    @Test
    @DisplayName("PF4 全放行：有归因且 guard 通过→保留且归因三列如实回填（非 null 假面）")
    void attributedKeepsColumns() {
        AccessGuard guard = allowingGuard();
        List<ManualHitView> hits = adapter(guard, attributed)
                .searchManual(new ManualSearchArgs("冷却", null, null, null));
        assertEquals(3, hits.size());
        ManualHitView x1 = hits.stream().filter(h -> "DOC-X1".equals(h.documentId()))
                .findFirst().orElseThrow();
        assertEquals("T-X", x1.tenantId());
        assertEquals("D-X", x1.deptId());
        assertEquals("dev:x-1", x1.deviceId());
    }

    @Test
    @DisplayName("PF5 日志面：hits/dropped/visible/attributionSource 计数正确且越权内容零出现")
    void observabilityLine() {
        ListAppender<ILoggingEvent> appender = captureLog();
        try {
            adapter(ToolTestKit.denyingGuard(), attributed)
                    .searchManual(new ManualSearchArgs("冷却液液位", null, null, null));
            String line = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .filter(m -> m.startsWith("tool=search_fault_manual"))
                    .reduce((a, b) -> b).orElseThrow();
            assertTrue(line.contains("hits=3") && line.contains("dropped=2")
                    && line.contains("visible=1") && line.contains("attributionSource=MIXED"), line);
            assertFalse(line.contains("冷却液液位"), "query 原文禁入日志");
            assertFalse(line.contains("LEAK-MARK"), "越权内容禁入日志");
        } finally {
            ((Logger) LoggerFactory.getLogger(KnowledgeManualSearchAdapter.class))
                    .detachAppender(appender);
        }
    }

    @Test
    @DisplayName("PF6 fail-closed：guard 缺席时带归因命中丢弃，公共命中保留（@Tool 直调面）")
    void guardAbsentFailClosed() {
        List<ManualHitView> hits = adapter(null, attributed)
                .searchManual(new ManualSearchArgs("冷却", null, null, null));
        assertEquals(1, hits.size());
        assertEquals("DOC-PUBLIC-999-C01", hits.get(0).chunkId());
    }

    @Test
    @DisplayName("PF7 admin/USER 差异只来自 guard 行为（H5 适配器零自比：同输入同端口）")
    void identityDifferenceOnlyViaGuard() {
        AccessGuard allow = allowingGuard();
        AccessGuard deny = ToolTestKit.denyingGuard();
        int allowed = adapter(allow, attributed)
                .searchManual(new ManualSearchArgs("冷却", null, null, null)).size();
        int denied = adapter(deny, attributed)
                .searchManual(new ManualSearchArgs("冷却", null, null, null)).size();
        assertEquals(3, allowed);
        assertEquals(1, denied);
    }
}
