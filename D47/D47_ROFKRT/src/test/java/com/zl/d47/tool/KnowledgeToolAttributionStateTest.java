package com.zl.d47.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d47.access.AccessGuard;
import com.zl.d47.access.AccessPolicyService;
import com.zl.d47.access.AuthContext;
import com.zl.d47.access.AuthContextHolder;
import com.zl.d47.common.ResultCode;
import com.zl.d47.knowledge.KnowledgeChunk;
import com.zl.d47.knowledge.retrieval.RetrievalException;
import com.zl.d47.tool.adapter.KnowledgeManualSearchAdapter;
import com.zl.d47.tool.audit.ToolCallLedger;
import com.zl.d47.tool.port.model.DocumentAttribution;
import com.zl.d47.tool.port.model.ManualSearchArgs;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static com.zl.d47.tool.ToolTestKit.chunk;
import static com.zl.d47.tool.ToolTestKit.providerOf;

/**
 * 整改三/四（ATTR + PF-08）：三态处置与异常精确分类的端到端结果码证据。
 *
 * <p>判别纪律（任务书§15）：UNKNOWN≠公共、权限服务异常≠越权拒绝——两类
 * 都必须产生<b>可区分的结果码</b>，禁止一切"结果码全对的假绿"。</p>
 */
class KnowledgeToolAttributionStateTest {

    private final KnowledgeChunk secret = chunk("DOC-OWNED", "DOC-OWNED-C01",
            "有主文档", "第1章", 1, "冷却液报警处置步骤。");
    private Path ledgerFile;
    private ToolInvokeService service;

    private ToolInvokeService newService(AccessGuard guard,
                                         Map<String, DocumentAttribution> table) {
        try {
            ledgerFile = Files.createTempFile("d47-attr-", ".jsonl");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public AccessPolicyService.PermissionScope scopeFor(AuthContext context) {
                return new AccessPolicyService.PermissionScope(
                        context.tenantId(), java.util.Set.of("ALL"),
                        java.util.Set.of("ALL"), context.isAdmin());
            }
        };
        KnowledgeManualSearchAdapter adapter = new KnowledgeManualSearchAdapter(
                providerOf(ToolTestKit.retrievalReturning(List.of(secret))),
                providerOf(guard), ToolTestKit.portOf(table), providerOf(null));
        service = new ToolInvokeService(
                new ToolCatalog(new ToolCatalogLoader().load()),
                new ToolArgumentValidator(new ToolCatalog(new ToolCatalogLoader().load())),
                new ToolCallLedger(ledgerFile),
                Map.of("search_fault_manual", args -> adapter.searchManual(new ManualSearchArgs(
                        (String) args.get("query"), (String) args.get("documentId"),
                        (String) args.get("section"), (Integer) args.get("topK")))),
                providerOf(guard), policy);
        return service;
    }

    @AfterEach
    void tearDown() {
        AuthContextHolder.clear();
        if (service != null) {
            service.shutdown();
        }
    }

    private static final Map<String, DocumentAttribution> OWNED = Map.of(
            "DOC-OWNED", DocumentAttribution.attributed("DOC-OWNED", "T-X", "D-X", "dev:x-9", "1"));

    @Test
    @DisplayName("ATTR-A UNKNOWN 唯一命中→TOOL_EMPTY（fail-closed，禁 OK 假面，禁按公共放行）")
    void unknownYieldsEmpty() {
        AccessGuard guard = Mockito.mock(AccessGuard.class);
        service = newService(guard, Map.of()); // 表空=UNKNOWN
        AuthContextHolder.restore(ToolTestKit.auth("d47attr01", "T-A"));
        var r = service.invoke(new ToolInvocationRequest(
                "search_fault_manual", null, Map.of("query", "冷却液"), false));
        assertEquals("EMPTY", r.status().name());
        Mockito.verify(guard, Mockito.never()).requireDocumentVisible(
                Mockito.any(), Mockito.any(), Mockito.any());
    }

    @Test
    @DisplayName("ATTR-B AUTH_FORBIDDEN→DENIED 面部分可见语义：唯一命中被拒→EMPTY 且 guard==1")
    void authForbiddenIsDeniedDrop() {
        AccessGuard guard = ToolTestKit.denyingGuard();
        service = newService(guard, OWNED);
        AuthContextHolder.restore(ToolTestKit.auth("d47attr02", "T-A"));
        var r = service.invoke(new ToolInvocationRequest(
                "search_fault_manual", null, Map.of("query", "冷却液"), false));
        assertEquals("EMPTY", r.status().name());
        Mockito.verify(guard, Mockito.times(1)).requireDocumentVisible(
                Mockito.eq("T-X"), Mockito.eq("D-X"), Mockito.any());
    }

    @Test
    @DisplayName("PF-08/ATTR-C 权限服务 DB 故障（非 RetrievalException）→TOOL_UPSTREAM_ERROR，禁伪装越权/EMPTY")
    void permissionServiceFailureIsUpstream() {
        AccessGuard guard = Mockito.mock(AccessGuard.class);
        Mockito.doThrow(new IllegalStateException("permission DB down"))
                .when(guard).requireDocumentVisible(Mockito.any(), Mockito.any(), Mockito.any());
        service = newService(guard, OWNED);
        AuthContextHolder.restore(ToolTestKit.auth("d47attr03", "T-A"));
        var r = service.invoke(new ToolInvocationRequest(
                "search_fault_manual", null, Map.of("query", "冷却液"), false));
        assertEquals("ERROR", r.status().name(), "系统异常不得降为 EMPTY/DENIED（整改四）");
        assertEquals("TOOL_UPSTREAM_ERROR", r.reasonCode().code());
    }

    @Test
    @DisplayName("PF-08/ATTR-D 非 AUTH_FORBIDDEN 的 RetrievalException 同样上抛（禁一把吞回归锁定）")
    void nonAuthForbiddenRetrievalExceptionEscapesAdapter() {
        AccessGuard guard = Mockito.mock(AccessGuard.class);
        Mockito.doThrow(new RetrievalException(ResultCode.PARAM_INVALID,
                        "身份上下文缺失", "AUTH_CONTEXT_MISSING"))
                .when(guard).requireDocumentVisible(Mockito.any(), Mockito.any(), Mockito.any());
        KnowledgeManualSearchAdapter adapter = new KnowledgeManualSearchAdapter(
                providerOf(ToolTestKit.retrievalReturning(List.of(secret))),
                providerOf(guard), ToolTestKit.portOf(OWNED), providerOf(null));
        assertThrows(RetrievalException.class,
                () -> adapter.searchManual(new ManualSearchArgs("冷却液", null, null, null)),
                "仅 AUTH_FORBIDDEN 可被吞为丢弃——其余异常必须上抛（R01 catch(RuntimeException) 一把吞的回归锁）");
    }

    @Test
    @DisplayName("ATTR-E UNKNOWN 丢弃在主链台账留痕 resultCount=0（EMPTY 行可审计，非无痕）")
    void unknownDropIsAudited() throws Exception {
        AccessGuard guard = Mockito.mock(AccessGuard.class);
        service = newService(guard, Map.of());
        AuthContextHolder.restore(ToolTestKit.auth("d47attr05", "T-A"));
        service.invoke(new ToolInvocationRequest(
                "search_fault_manual", null, Map.of("query", "冷却液"), false));
        List<String> lines = Files.readAllLines(ledgerFile).stream()
                .filter(l -> !l.isBlank()).toList();
        JsonNode row = new ObjectMapper().readTree(lines.get(lines.size() - 1));
        assertEquals("TOOL_EMPTY", row.get("reasonCode").asText());
        assertEquals(0, row.get("resultCount").asInt());
        assertEquals("v4", row.get("catalogVersion").asText(), "台账随契约升 v4（历史 v3 行保留不改写）");
    }
}
