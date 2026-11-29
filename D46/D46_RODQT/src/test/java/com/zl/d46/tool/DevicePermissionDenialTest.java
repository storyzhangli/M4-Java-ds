package com.zl.d46.tool;

import com.zl.d46.access.AccessGuard;
import com.zl.d46.access.AccessPolicyService;
import com.zl.d46.access.AuthContext;
import com.zl.d46.access.AuthContextHolder;
import com.zl.d46.equipment.EquipmentInformationExtractor;
import com.zl.d46.knowledge.retrieval.RetrievalException;
import com.zl.d46.tool.audit.ToolCallLedger;
import com.zl.d46.tool.adapter.SessionDerivedEquipmentAdapter;
import com.zl.d46.tool.port.EquipmentQueryPort;
import com.zl.d46.tool.port.model.EquipmentQueryArgs;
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
 * 需求②用例三：权限不足（D46 §8.1 DevicePermissionDenial，四例 + KP3 同型面）。
 *
 * <p>设备轴（跨租户/scope 外）走 G3 deviceVisible；owner 轴（D46 新增，D-04）走
 * reader 的 requireOwnedSession 同型异常 → 适配器桥接 AUTH_FORBIDDEN → service
 * 现有映射统一 TOOL_DENIED_SCOPE——权限码判定权威只在 service（H5）。
 * G-1 硬门：全部拒绝态 items 恒空、LEAK=0。</p>
 */
class DevicePermissionDenialTest {

    private final ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
    private final ToolArgumentValidator validator = new ToolArgumentValidator(catalog);
    private final AtomicInteger readerCalls = new AtomicInteger();
    private Path ledgerFile;
    private ToolInvokeService service;
    private boolean ownerAlien; // fake：actor 的会话回读时模拟归属不符

    @SuppressWarnings("unchecked")
    private static ObjectProvider<AccessGuard> providerOf(AccessGuard guard) {
        ObjectProvider<AccessGuard> p = Mockito.mock(ObjectProvider.class);
        Mockito.when(p.getIfAvailable()).thenReturn(guard);
        return p;
    }

    /** 模拟 HistorySessionEquipmentFactReader→requireOwnedSession 的同型异常（既有服务原生语义）。 */
    private com.zl.d46.tool.port.SessionEquipmentFactReader fakeReader() {
        return (actorUserId, sessionId) -> {
            readerCalls.incrementAndGet();
            if (ownerAlien) {
                throw new IllegalArgumentException("会话不存在或无权访问");
            }
            return new com.zl.d46.tool.port.model.EquipmentFactSource(
                    "s-own", actorUserId, DeviceNotFoundTest.FACT_MESSAGES);
        };
    }

    private ToolInvokeService newService(Set<String> scopeDevices) {
        try {
            ledgerFile = Files.createTempFile("d46-denial-", ".jsonl");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        ownerAlien = false;
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public PermissionScope scopeFor(AuthContext context) {
                return new PermissionScope(context.tenantId(), Set.of("ALL"),
                        scopeDevices, context.isAdmin());
            }
        };
        EquipmentQueryPort port = new SessionDerivedEquipmentAdapter(fakeReader(),
                new EquipmentInformationExtractor());
        service = new ToolInvokeService(catalog, validator, new ToolCallLedger(ledgerFile),
                Map.of("get_device_status", args -> port.lookupEquipmentStatus(
                        new EquipmentQueryArgs((String) args.get("deviceId"),
                                (String) args.get("deviceModel"), (String) args.get("faultCode")))),
                providerOf(new AccessGuard(policy)), policy);
        return service;
    }

    @AfterEach
    void tearDown() {
        AuthContextHolder.clear();
        if (service != null) {
            service.shutdown();
        }
    }

    private ToolExecutionResult invokeAs(AuthContext auth, Map<String, Object> args) {
        AuthContextHolder.restore(auth);
        return service.invoke(new ToolInvocationRequest("get_device_status", null, args, false));
    }

    @Test
    @DisplayName("PD1 跨租户/scope 外 deviceId → DENIED_SCOPE + 台账 DENY + 端口零调用（G-1）")
    void outOfScopeDevice() throws Exception {
        newService(Set.of("CNC-C01")); // scope 只含他人设备，CNC-A01 越权
        var r = invokeAs(new AuthContext("d46pd01", "T-B", "D-7",
                Set.of("CNC-C01"), AuthContext.ROLE_USER), Map.of("deviceId", "CNC-A01"));
        assertEquals(ToolStatus.DENIED, r.status());
        assertEquals(ToolReasonCode.TOOL_DENIED_SCOPE, r.reasonCode());
        assertTrue(r.items().isEmpty(), "LEAK=0：拒绝态禁回数据（G-1）");
        assertEquals("DENY", r.auditEntry().permissionDecision());
        assertEquals(0, readerCalls.get());
        assertTrue(Files.readAllLines(ledgerFile).get(0).contains("DENIED"));
    }

    @Test
    @DisplayName("PD2 无 AuthContext → DENIED + TOOL_DENIED_CONTEXT")
    void anonymous() {
        newService(Set.of("CNC-A01"));
        AuthContextHolder.clear();
        var r = service.invoke(new ToolInvocationRequest("get_device_status", null,
                Map.of("deviceId", "CNC-A01"), false));
        assertEquals(ToolStatus.DENIED, r.status());
        assertEquals(ToolReasonCode.TOOL_DENIED_CONTEXT, r.reasonCode());
        assertTrue(r.items().isEmpty());
        assertEquals(0, readerCalls.get());
    }

    @Test
    @DisplayName("PD3 owner≠actor 回读他人会话 → service 统一映射 DENIED_SCOPE（D46 新增面 D-04）")
    void alienSessionOwner() throws Exception {
        newService(Set.of("CNC-A01"));
        ownerAlien = true; // 设备轴放行（scope 含 CNC-A01），拒绝发生在会话归属层
        var r = invokeAs(new AuthContext("d46pd03", "T-A", "D-1",
                Set.of("CNC-A01"), AuthContext.ROLE_USER), Map.of("deviceId", "CNC-A01"));
        assertEquals(ToolStatus.DENIED, r.status());
        assertEquals(ToolReasonCode.TOOL_DENIED_SCOPE, r.reasonCode());
        assertTrue(r.items().isEmpty(), "LEAK=0：跨 owner 禁回事实（G-1）");
        assertEquals(1, Files.readAllLines(ledgerFile).size());
    }

    @Test
    @DisplayName("PD4 KP3 同型：owner 拒绝与哨兵拒绝结果面不可区分，且台账不泄露会话标识")
    void denialMessagesAreIndistinguishable() throws Exception {
        newService(Set.of("CNC-A01", "ALL"));
        var sentinel = invokeAs(new AuthContext("d46pd04", "T-A", "D-1",
                Set.of("CNC-A01", "ALL"), AuthContext.ROLE_USER), Map.of("deviceId", "ALL"));
        ownerAlien = true;
        var alien = invokeAs(new AuthContext("d46pd04b", "T-A", "D-1",
                Set.of("CNC-A01"), AuthContext.ROLE_USER), Map.of("deviceId", "CNC-A01"));
        // 结果面同型（ToolExecutionResult 无 message 面，HTTP 文案由 controller 常量映射）：
        // 同 status+同 reasonCode+同空 items ⇒ 观察者无法区分"哨兵拒绝"与"他人会话拒绝"（KP3）
        assertEquals(sentinel.status(), alien.status());
        assertEquals(sentinel.reasonCode(), alien.reasonCode());
        assertEquals(sentinel.items(), alien.items());
        // 台账行不含会话明文 id（拒绝不留存在性线索）
        String lastLine = Files.readAllLines(ledgerFile).get(1);
        assertFalse(lastLine.contains("s-own"), "台账禁会话明文（KP6 targetRef 摘要化）");
    }

    @Test
    @DisplayName("PD5 ctx=null 直调端口 → fail-closed AUTH_CONTEXT_MISSING（§7.1；不改 service 语义）")
    void nullContextFailClosed() {
        var port = new SessionDerivedEquipmentAdapter(fakeReader(), new EquipmentInformationExtractor());
        AuthContextHolder.clear();
        var ex = assertThrows(RetrievalException.class, () -> port.lookupEquipmentStatus(
                new EquipmentQueryArgs("CNC-A01", null, null), null));
        assertEquals("AUTH_CONTEXT_MISSING", ex.getErrorCode());
        assertEquals(0, readerCalls.get());
    }
}
