package com.zl.d46.tool;

import com.zl.d46.access.AccessGuard;
import com.zl.d46.access.AccessPolicyService;
import com.zl.d46.access.AuthContext;
import com.zl.d46.access.AuthContextHolder;
import com.zl.d46.equipment.EquipmentInformationExtractor;
import com.zl.d46.tool.audit.ToolCallLedger;
import com.zl.d46.tool.adapter.SessionDerivedEquipmentAdapter;
import com.zl.d46.tool.port.EquipmentQueryPort;
import com.zl.d46.tool.port.model.EquipmentFactSource;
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
 * 需求②用例二：非法编号（D46 §8.1 IllegalDeviceIdentifier，六例）。
 *
 * <p>一律参数轴拒绝（ARGS_INVALID/ARGS_UNKNOWN_FIELD），"ALL" 哨兵例外——
 * 任务书 F08 裁决其为设备轴 DENIED_SCOPE（G3 门禁码，非参数码），偏差登记 D-11。
 * 共同硬断言：端口调用计数=0（参数/门禁先于执行）。</p>
 */
class IllegalDeviceIdentifierTest {

    private final ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
    private final ToolArgumentValidator validator = new ToolArgumentValidator(catalog);
    private final AtomicInteger portCalls = new AtomicInteger();
    private Path ledgerFile;
    private ToolInvokeService service;

    @SuppressWarnings("unchecked")
    private static ObjectProvider<AccessGuard> providerOf(AccessGuard guard) {
        ObjectProvider<AccessGuard> p = Mockito.mock(ObjectProvider.class);
        Mockito.when(p.getIfAvailable()).thenReturn(guard);
        return p;
    }

    private ToolInvokeService newService() {
        try {
            ledgerFile = Files.createTempFile("d46-illegal-", ".jsonl");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public PermissionScope scopeFor(AuthContext context) {
                return new PermissionScope(context.tenantId(), Set.of("ALL"),
                        Set.of("CNC-A01", "ALL"), context.isAdmin());
            }
        };
        EquipmentQueryPort port = new SessionDerivedEquipmentAdapter(
                (actorUserId, sessionId) -> new EquipmentFactSource(
                        "s1", actorUserId, DeviceNotFoundTest.FACT_MESSAGES),
                new EquipmentInformationExtractor());
        service = new ToolInvokeService(catalog, validator, new ToolCallLedger(ledgerFile),
                Map.of("get_device_status", args -> {
                    portCalls.incrementAndGet();
                    return port.lookupEquipmentStatus(new EquipmentQueryArgs(
                            (String) args.get("deviceId"), (String) args.get("deviceModel"),
                            (String) args.get("faultCode")));
                }),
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

    private ToolExecutionResult invoke(Map<String, Object> args) {
        AuthContextHolder.restore(new AuthContext("d46il01", "T-A", "D-1",
                Set.of("CNC-A01", "ALL"), AuthContext.ROLE_USER));
        return service.invoke(new ToolInvocationRequest("get_device_status", null, args, false));
    }

    private void assertRefused(ToolExecutionResult r, ToolStatus s, ToolReasonCode c) {
        assertEquals(s, r.status());
        assertEquals(c, r.reasonCode());
        assertTrue(r.items().isEmpty());
        assertEquals(0, portCalls.get(), "拒绝路径端口调用必须为 0（G-1）");
    }

    @Test
    @DisplayName("IL1 注入字符集 dev-1 OR 1=1 → ARGS_INVALID，零端口调用")
    void injectionChars() {
        newService();
        assertRefused(invoke(Map.of("deviceId", "dev-1 OR 1=1")),
                ToolStatus.ARGS_INVALID, ToolReasonCode.TOOL_ARGS_INVALID);
    }

    @Test
    @DisplayName("IL2 129 字符超长 → ARGS_INVALID")
    void tooLong() {
        newService();
        assertRefused(invoke(Map.of("deviceId", "d".repeat(129))),
                ToolStatus.ARGS_INVALID, ToolReasonCode.TOOL_ARGS_INVALID);
    }

    @Test
    @DisplayName("IL3 空串 deviceId → ARGS_INVALID（pattern {1,128} 失败或 oneOf 不满足同码）")
    void blankId() {
        newService();
        assertRefused(invoke(Map.of("deviceId", "")),
                ToolStatus.ARGS_INVALID, ToolReasonCode.TOOL_ARGS_INVALID);
    }

    @Test
    @DisplayName("IL4 \"ALL\" 哨兵作 deviceId → DENIED_SCOPE（F08 设备轴裁决；D-11 偏差登记）零端口调用")
    void sentinelLiteral() {
        newService();
        assertRefused(invoke(Map.of("deviceId", "ALL")),
                ToolStatus.DENIED, ToolReasonCode.TOOL_DENIED_SCOPE);
    }

    @Test
    @DisplayName("IL5 缺 deviceId+deviceModel（oneOf 不满足）→ ARGS_INVALID")
    void oneOfMissing() {
        newService();
        assertRefused(invoke(Map.of("faultCode", "E-501")),
                ToolStatus.ARGS_INVALID, ToolReasonCode.TOOL_ARGS_INVALID);
    }

    @Test
    @DisplayName("IL6 未知字段 action → ARGS_UNKNOWN_FIELD（additionalProperties:false）")
    void unknownField() {
        newService();
        var r = invoke(Map.of("deviceId", "CNC-A01", "action", "shutdown"));
        assertEquals(ToolStatus.ARGS_INVALID, r.status());
        assertEquals(ToolReasonCode.TOOL_ARGS_UNKNOWN_FIELD, r.reasonCode());
        assertEquals(0, portCalls.get());
    }

    @Test
    @DisplayName("拒绝均落台账行（拒绝也留痕，KP6）：四次拒绝=四行")
    void refusalsAllLedgered() throws Exception {
        newService();
        invoke(Map.of("deviceId", "dev-1 OR 1=1"));
        invoke(Map.of("deviceModel", "m".repeat(65)));
        invoke(Map.of());
        invoke(Map.of("deviceId", "ALL"));
        assertEquals(4, Files.readAllLines(ledgerFile).size());
    }
}
