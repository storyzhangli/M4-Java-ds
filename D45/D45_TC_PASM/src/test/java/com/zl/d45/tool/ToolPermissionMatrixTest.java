package com.zl.d45.tool;

import com.zl.d45.access.AccessGuard;
import com.zl.d45.access.AccessPolicyService;
import com.zl.d45.access.AuthContext;
import com.zl.d45.access.AuthContextHolder;
import com.zl.d45.tool.audit.ToolCallLedger;
import com.zl.d45.tool.port.DataUnavailableException;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 权限矩阵执行面（任务书 §8.1 T-P01..T-P04 / G-1 / G-2 / KP1-KP4）。
 *
 * <p>真实 AccessGuard + stub scope（判定权归既有体系，H5），四轴组合：
 * 无身份→DENIED_CONTEXT；USER 调 admin 工具→DENIED_ROLE；越权设备→DENIED_SCOPE；
 * "ALL" 哨兵设备号→DENIED_SCOPE（评审 Q3 补注）；UNAVAILABLE 工具在放行身份下
 * 只能得 UNSUPPORTED（G-2：OK/EMPTY=0）。</p>
 */
class ToolPermissionMatrixTest {

    private final ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
    private final ToolArgumentValidator validator = new ToolArgumentValidator(catalog);
    private final AtomicInteger manualCalls = new AtomicInteger();
    private ToolInvokeService service;

    @AfterEach
    void tearDown() {
        AuthContextHolder.clear();
        if (service != null) {
            service.shutdown();
        }
    }

    private static AccessPolicyService stubPolicy(Set<String> deviceIds) {
        return new AccessPolicyService() {
            @Override
            public PermissionScope scopeFor(AuthContext context) {
                return new PermissionScope(context.tenantId(), Set.of("ALL"), deviceIds, context.isAdmin());
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<AccessGuard> providerOf(AccessGuard guard) {
        ObjectProvider<AccessGuard> p = Mockito.mock(ObjectProvider.class);
        Mockito.when(p.getIfAvailable()).thenReturn(guard);
        return p;
    }

    private ToolInvokeService newService(Set<String> scopeDevices) {
        AccessPolicyService policy = stubPolicy(scopeDevices);
        var ticketPort = new com.zl.d45.tool.adapter.DisabledTicketQueryAdapter();
        var sparePort = new com.zl.d45.tool.adapter.DisabledSparePartQueryAdapter();
        service = new ToolInvokeService(catalog, validator,
                new ToolCallLedger(tempLedger()),
                Map.of(
                        "search_fault_manual", args -> {
                            manualCalls.incrementAndGet();
                            return java.util.List.of("hit-1");
                        },
                        "get_device_status", args -> java.util.List.of("status-1"),
                        // 与生产装配同形：Disabled 端口对合法入参恒抛 DataUnavailable
                        "query_ticket", args -> ticketPort.queryTicket(
                                new com.zl.d45.tool.port.model.TicketQueryArgs(
                                        (String) args.get("deviceIdentifier"),
                                        (String) args.get("faultCode"),
                                        (String) args.get("category"))),
                        "query_spare_part", args -> sparePort.querySparePart(
                                new com.zl.d45.tool.port.model.SparePartQueryArgs(
                                        (String) args.get("deviceModel"),
                                        (String) args.get("partKeyword")))),
                providerOf(new AccessGuard(policy)), policy);
        return service;
    }

    private static Path tempLedger() {
        try {
            return Files.createTempFile("d45-tool-matrix-", ".jsonl");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static AuthContext user() {
        return new AuthContext("u-matrix-user", "T-A", "D-1", Set.of("CNC-A01"), AuthContext.ROLE_USER);
    }

    private static AuthContext admin() {
        return new AuthContext("u-matrix-admin", "T-A", "D-9", Set.of("ALL"), AuthContext.ROLE_ADMIN);
    }

    @Test
    @DisplayName("T-P01 无服务端身份（ThreadLocal 空）→ DENIED + TOOL_DENIED_CONTEXT + items 空")
    void anonymousDenied() {
        var svc = newService(Set.of("CNC-A01"));
        AuthContextHolder.clear();
        var r = svc.invoke(new ToolInvocationRequest("search_fault_manual", null,
                Map.of("query", "coolant leak"), false));
        assertEquals(ToolStatus.DENIED, r.status());
        assertEquals(ToolReasonCode.TOOL_DENIED_CONTEXT, r.reasonCode());
        assertTrue(r.items().isEmpty());
        assertEquals("DENY", r.auditEntry().permissionDecision());
        assertEquals(0, manualCalls.get(), "拒绝必须零端口执行（G-1 三条件）");
    }

    @Test
    @DisplayName("T-P04 USER 调 query_ticket → DENIED_ROLE（requireAdmin→AUTH_FORBIDDEN 映射）")
    void userOnAdminToolDeniedRole() {
        var svc = newService(Set.of("CNC-A01"));
        AuthContextHolder.restore(user());
        var r = svc.invoke(new ToolInvocationRequest("query_ticket", null,
                Map.of("deviceIdentifier", "CNC-A01"), false));
        assertEquals(ToolStatus.DENIED, r.status());
        assertEquals(ToolReasonCode.TOOL_DENIED_ROLE, r.reasonCode());
    }

    @Test
    @DisplayName("越权设备（scope 外 deviceId）→ DENIED_SCOPE；scope 内→放行到执行面")
    void deviceScopeAxis() {
        var svc = newService(Set.of("CNC-A01", "ALL"));
        AuthContextHolder.restore(user());
        var out = svc.invoke(new ToolInvocationRequest("get_device_status", null,
                Map.of("deviceId", "CNC-B02"), false));
        assertEquals(ToolStatus.DENIED, out.status());
        assertEquals(ToolReasonCode.TOOL_DENIED_SCOPE, out.reasonCode());
        var in = svc.invoke(new ToolInvocationRequest("get_device_status", null,
                Map.of("deviceId", "CNC-A01"), false));
        assertEquals(ToolStatus.OK, in.status());
    }

    @Test
    @DisplayName("T-P03 字面量 \"ALL\" 作 deviceId → DENIED_SCOPE（行侧哨兵禁用作绕过）")
    void sentinelLiteralRejected() {
        var svc = newService(Set.of("CNC-A01", "ALL"));
        AuthContextHolder.restore(user());
        var r = svc.invoke(new ToolInvocationRequest("get_device_status", null,
                Map.of("deviceId", "ALL"), false));
        assertEquals(ToolStatus.DENIED, r.status());
        assertEquals(ToolReasonCode.TOOL_DENIED_SCOPE, r.reasonCode());
    }

    @Test
    @DisplayName("G-2 UNAVAILABLE 工具（admin 放行身份）→ 恒 UNSUPPORTED，OK/EMPTY=0")
    void unavailableNeverReturnsOk() {
        var svc = newService(Set.of("CNC-A01"));
        AuthContextHolder.restore(admin());
        var ticket = svc.invoke(new ToolInvocationRequest("query_ticket", null,
                Map.of("faultCode", "E-501"), false));
        var spare = svc.invoke(new ToolInvocationRequest("query_spare_part", null,
                Map.of("deviceModel", "MG-38A141"), false));
        // 两 UNAVAILABLE 工具（真实 Disabled 端口）→ 恒 UNSUPPORTED，禁 OK/EMPTY 假象（G-2）
        assertEquals(ToolStatus.UNSUPPORTED, ticket.status(), "工单 UNAVAILABLE→UNSUPPORTED");
        assertEquals(ToolReasonCode.TOOL_DATA_UNAVAILABLE, ticket.reasonCode());
        assertTrue(ticket.items().isEmpty());
        assertEquals(ToolStatus.UNSUPPORTED, spare.status(), "备件 UNAVAILABLE→UNSUPPORTED");
        assertEquals(ToolReasonCode.TOOL_DATA_UNAVAILABLE, spare.reasonCode());
        assertTrue(spare.items().isEmpty());
    }

    @Test
    @DisplayName("契约冻结件 matrix 形态：rows=4（19 列）、testCases=T-P01..T-P10、notImplemented=6")
    void matrixContractArtifactShape() {
        var matrix = catalog.matrixNode();
        assertEquals(4, matrix.path("rows").size());
        assertEquals(10, matrix.path("testCases").size());
        assertEquals(6, matrix.path("notImplemented").size());
        assertEquals("T-P01", matrix.path("testCases").get(0).path("id").asText());
        assertEquals("T-P10", matrix.path("testCases").get(9).path("id").asText());
        // 任务书 19 列中"超时默认/上界"为合写，实现拆 timeoutDefaultMillis+timeoutMaxMillis=20（偏差 D12）
        assertEquals(20, matrix.path("columnOrder").size());
        for (var row : matrix.path("rows")) {
            // 运行期无豁免面=identityRequirement 恒含 AccessGuard.require；
            // requiresAuthorization 列=本轮新授权需求状态（中文口径，非布尔）
            assertTrue(row.path("identityRequirement").asText().contains("AccessGuard.require"),
                    row.path("toolName").asText() + ": 执行必须过服务端身份门");
            assertTrue(row.path("requiresAuthorization").isTextual()
                            && !row.path("requiresAuthorization").asText().isBlank(),
                    row.path("toolName").asText() + ": 授权状态列必须实填");
        }
    }
}
