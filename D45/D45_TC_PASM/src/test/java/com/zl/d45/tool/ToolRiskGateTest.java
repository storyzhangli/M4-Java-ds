package com.zl.d45.tool;

import com.zl.d45.access.AccessGuard;
import com.zl.d45.access.AccessPolicyService;
import com.zl.d45.access.AuthContext;
import com.zl.d45.access.AuthContextHolder;
import com.zl.d45.tool.audit.ToolCallLedger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G2 风险门 + 写语义名启发（T-P09 双分支 / dryRun 演练面 / KP7 运行期兜底）。
 */
class ToolRiskGateTest {

    private final ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
    private ToolInvokeService service;

    @AfterEach
    void tearDown() {
        AuthContextHolder.clear();
        if (service != null) {
            service.shutdown();
        }
    }

    @SuppressWarnings("unchecked")
    private ToolInvokeService newService() {
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public PermissionScope scopeFor(AuthContext context) {
                return new PermissionScope(context.tenantId(), Set.of("ALL"), Set.of("ALL"), true);
            }
        };
        ObjectProvider<AccessGuard> provider = Mockito.mock(ObjectProvider.class);
        Mockito.when(provider.getIfAvailable()).thenReturn(new AccessGuard(policy));
        Path ledger;
        try {
            ledger = Files.createTempFile("d45-tool-risk-", ".jsonl");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        service = new ToolInvokeService(catalog, new ToolArgumentValidator(catalog),
                new ToolCallLedger(ledger), Map.of("search_fault_manual", args -> java.util.List.of("x")),
                provider, policy);
        AuthContextHolder.restore(new AuthContext("u-risk", "T-A", "D-1", Set.of(), AuthContext.ROLE_ADMIN));
        return service;
    }

    @Test
    @DisplayName("未注册名含写语义动词（create_/update_）→ DENIED + SIDE_EFFECT_FORBIDDEN")
    void writeSemanticUnknownBlocked() {
        var svc = newService();
        for (String name : new String[]{"create_work_order", "update_device_status", "close_ticket"}) {
            var r = svc.invoke(new ToolInvocationRequest(name, null, Map.of(), false));
            assertEquals(ToolStatus.DENIED, r.status(), name);
            assertEquals(ToolReasonCode.TOOL_SIDE_EFFECT_FORBIDDEN, r.reasonCode(), name);
        }
    }

    @Test
    @DisplayName("未注册中性名（fetch_weather）→ DENIED + TOOL_UNKNOWN（与写语义分码，KP5）")
    void neutralUnknownDistinctCode() {
        var r = newService().invoke(new ToolInvocationRequest("fetch_weather", null, Map.of(), false));
        assertEquals(ToolStatus.DENIED, r.status());
        assertEquals(ToolReasonCode.TOOL_UNKNOWN, r.reasonCode());
    }

    @Test
    @DisplayName("dryRun：四门全过→OK + items 空 + 不触端口（T-P10）")
    void dryRunStopsBeforePort() {
        int[] portHits = {0};
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public PermissionScope scopeFor(AuthContext context) {
                return new PermissionScope(context.tenantId(), Set.of("ALL"), Set.of(), true);
            }
        };
        @SuppressWarnings("unchecked")
        ObjectProvider<AccessGuard> provider = Mockito.mock(ObjectProvider.class);
        Mockito.when(provider.getIfAvailable()).thenReturn(new AccessGuard(policy));
        var svc = new ToolInvokeService(catalog, new ToolArgumentValidator(catalog),
                new ToolCallLedger(tempLedger()),
                Map.of("search_fault_manual", args -> {
                    portHits[0]++;
                    return java.util.List.of("hit");
                }), provider, policy);
        AuthContextHolder.restore(new AuthContext("u-dry", "T-A", "D-1", Set.of(), AuthContext.ROLE_ADMIN));
        var r = svc.invoke(new ToolInvocationRequest("search_fault_manual", null,
                Map.of("query", "coolant leak"), true));
        svc.shutdown();
        assertEquals(ToolStatus.OK, r.status());
        assertTrue(r.items().isEmpty());
        assertEquals(0, r.auditEntry().resultCount());
        assertEquals(0, portHits[0], "dryRun 禁触端口");
        assertEquals("ALLOW", r.auditEntry().permissionDecision());
    }

    @Test
    @DisplayName("catalogVersion 声明不符 → ARGS_INVALID（KP10 旧口径拒）")
    void staleCatalogVersionRejected() {
        var svc = newService();
        var r = svc.invoke(new ToolInvocationRequest("search_fault_manual", "v0.0.0-legacy",
                Map.of("query", "coolant leak"), false));
        assertEquals(ToolStatus.ARGS_INVALID, r.status());
        assertEquals(ToolReasonCode.TOOL_ARGS_INVALID, r.reasonCode());
    }

    private static Path tempLedger() {
        try {
            return Files.createTempFile("d45-tool-dry-", ".jsonl");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
