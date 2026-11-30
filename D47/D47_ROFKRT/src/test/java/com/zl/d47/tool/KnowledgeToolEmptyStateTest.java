package com.zl.d47.tool;

import com.zl.d47.access.AccessGuard;
import com.zl.d47.access.AccessPolicyService;
import com.zl.d47.access.AuthContext;
import com.zl.d47.access.AuthContextHolder;
import com.zl.d47.knowledge.KnowledgeChunk;
import com.zl.d47.knowledge.KnowledgeRetrievalService;
import com.zl.d47.tool.adapter.KnowledgeManualSearchAdapter;
import com.zl.d47.tool.audit.ToolCallLedger;
import com.zl.d47.tool.port.model.ManualSearchArgs;
import com.zl.d47.tool.ToolArgumentValidator;
import com.zl.d47.tool.ToolCatalog;
import com.zl.d47.tool.ToolCatalogLoader;
import com.zl.d47.tool.ToolExecutionResult;
import com.zl.d47.tool.ToolInvokeService;
import com.zl.d47.tool.ToolInvocationRequest;
import com.zl.d47.tool.ToolReasonCode;
import com.zl.d47.tool.ToolStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.zl.d47.tool.ToolTestKit.providerOf;

/**
 * G-3 空态与故障码互斥（D-01/H6：按实测登记，禁凑码）。
 */
class KnowledgeToolEmptyStateTest {

    private final ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
    private final ToolArgumentValidator validator = new ToolArgumentValidator(catalog);
    private Path ledgerFile;
    private ToolInvokeService service;

    private void newService(KnowledgeRetrievalService retrieval) {
        try {
            ledgerFile = Files.createTempFile("d47-empty-", ".jsonl");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public com.zl.d47.access.AccessPolicyService.PermissionScope scopeFor(
                    AuthContext context) {
                return new com.zl.d47.access.AccessPolicyService.PermissionScope(
                        context.tenantId(), java.util.Set.of("ALL"), java.util.Set.of("ALL"),
                        context.isAdmin());
            }
        };
        KnowledgeManualSearchAdapter adapter = new KnowledgeManualSearchAdapter(
                providerOf(retrieval), providerOf(new AccessGuard(policy)),
                ToolTestKit.publicOnlyPort(), providerOf(null));
        service = new ToolInvokeService(catalog, validator, new ToolCallLedger(ledgerFile),
                Map.of("search_fault_manual", args -> adapter.searchManual(new ManualSearchArgs(
                        (String) args.get("query"), (String) args.get("documentId"),
                        (String) args.get("section"), (Integer) args.get("topK")))),
                providerOf(new AccessGuard(policy)), policy);
    }

    @AfterEach
    void tearDown() {
        AuthContextHolder.clear();
        if (service != null) {
            service.shutdown();
        }
    }

    private ToolExecutionResult invokeAsUser(Map<String, Object> args) {
        AuthContextHolder.restore(ToolTestKit.auth("d47es01", "T-A"));
        return service.invoke(new ToolInvocationRequest("search_fault_manual", null, args, false));
    }

    @Test
    @DisplayName("ES1 乱码但合法的 query→EMPTY（totalCount=0、items 空、禁 OK 假面）")
    void nonsenseQueryEmpty() {
        newService(ToolTestKit.retrievalReturning(List.of()));
        ToolExecutionResult r = invokeAsUser(Map.of("query", "▲▼◆※§◎"));
        assertEquals(ToolStatus.EMPTY, r.status());
        assertEquals(ToolReasonCode.TOOL_EMPTY, r.reasonCode());
        assertEquals(0, r.totalCount());
        assertTrue(r.items().isEmpty());
    }

    @Test
    @DisplayName("ES2 检索服务抛 IllegalStateException（装配异常）→UPSTREAM_ERROR 禁降级 EMPTY/OK")
    void illegalStateUpstream() {
        KnowledgeRetrievalService svc = Mockito.mock(KnowledgeRetrievalService.class);
        Mockito.when(svc.search(Mockito.anyString(), Mockito.any()))
                .thenThrow(new IllegalStateException("KnowledgeRetrievalService 未装配"));
        newService(svc);
        ToolExecutionResult r = invokeAsUser(Map.of("query", "过热报警"));
        assertEquals(ToolStatus.ERROR, r.status(), "实测登记：ToolStatus.ERROR（reasonCode=UPSTREAM_ERROR；H6 禁凑码）");
        assertEquals(ToolReasonCode.TOOL_UPSTREAM_ERROR, r.reasonCode());
    }

    @Test
    @DisplayName("ES3 检索抛 RuntimeException→UPSTREAM_ERROR，items 空（KP4 拒绝态零数据）")
    void runtimeUpstream() {
        KnowledgeRetrievalService svc = Mockito.mock(KnowledgeRetrievalService.class);
        Mockito.when(svc.search(Mockito.anyString(), Mockito.any())).thenThrow(new RuntimeException("语料损坏"));
        newService(svc);
        ToolExecutionResult r = invokeAsUser(Map.of("query", "过热报警"));
        assertEquals(ToolReasonCode.TOOL_UPSTREAM_ERROR, r.reasonCode());
        assertTrue(r.items().isEmpty());
    }

    @Test
    @DisplayName("ES4 慢源>3000ms→TIMEOUT 且底层仅调用 1 次（不重试，禁吞成 EMPTY）")
    void slowSourceTimeout() {
        AtomicInteger calls = new AtomicInteger();
        KnowledgeRetrievalService svc = Mockito.mock(KnowledgeRetrievalService.class);
        Mockito.when(svc.search(Mockito.anyString(), Mockito.any())).thenAnswer(inv -> {
            calls.incrementAndGet();
            Thread.sleep(3600);
            return List.<KnowledgeChunk>of();
        });
        newService(svc);
        ToolExecutionResult r = invokeAsUser(Map.of("query", "过热报警"));
        assertEquals(ToolStatus.TIMEOUT, r.status());
        assertEquals(ToolReasonCode.TOOL_TIMEOUT, r.reasonCode());
        assertEquals(1, calls.get(), "超时不重试");
    }

    @Test
    @DisplayName("ES5 无身份→DENIED_CONTEXT 且检索零调用（G3 前置于数据面）")
    void noContextDenied() {
        AtomicInteger calls = new AtomicInteger();
        KnowledgeRetrievalService svc = Mockito.mock(KnowledgeRetrievalService.class);
        Mockito.when(svc.search(Mockito.anyString(), Mockito.any())).thenAnswer(inv -> {
            calls.incrementAndGet();
            return List.<KnowledgeChunk>of();
        });
        newService(svc);
        AuthContextHolder.clear();
        ToolExecutionResult r = service.invoke(new ToolInvocationRequest(
                "search_fault_manual", null, Map.of("query", "过热报警"), false));
        assertEquals(ToolStatus.DENIED, r.status());
        assertEquals(ToolReasonCode.TOOL_DENIED_CONTEXT, r.reasonCode());
        assertEquals(0, calls.get());
    }

    @Test
    @DisplayName("ES6 四态互斥：EMPTY/UPSTREAM/TIMEOUT/DENIED_CONTEXT 一次跑齐且码互不相同")
    void fourStatesExclusive() {
        newService(ToolTestKit.retrievalReturning(List.of()));
        java.util.Set<ToolReasonCode> codes = new java.util.HashSet<>();
        codes.add(invokeAsUser(Map.of("query", "▲▼◆※§◎")).reasonCode());
        KnowledgeRetrievalService broken = Mockito.mock(KnowledgeRetrievalService.class);
        Mockito.when(broken.search(Mockito.anyString(), Mockito.any())).thenThrow(new RuntimeException("x"));
        service.shutdown();
        newService(broken);
        codes.add(invokeAsUser(Map.of("query", "过热报警")).reasonCode());
        AuthContextHolder.clear();
        codes.add(service.invoke(new ToolInvocationRequest(
                "search_fault_manual", null, Map.of("query", "过热报警"), false)).reasonCode());
        KnowledgeRetrievalService slow = Mockito.mock(KnowledgeRetrievalService.class);
        Mockito.when(slow.search(Mockito.anyString(), Mockito.any())).thenAnswer(inv -> {
            Thread.sleep(3600);
            return List.<KnowledgeChunk>of();
        });
        service.shutdown();
        newService(slow);
        codes.add(invokeAsUser(Map.of("query", "过热报警")).reasonCode());
        assertEquals(4, codes.size(), "四态互斥：" + codes);
    }
}
