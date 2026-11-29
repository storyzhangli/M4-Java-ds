package com.zl.d46.tool;

import com.zl.d46.access.AccessGuard;
import com.zl.d46.access.AccessPolicyService;
import com.zl.d46.access.AuthContext;
import com.zl.d46.access.AuthContextHolder;
import com.zl.d46.equipment.EquipmentInformationExtractor;
import com.zl.d46.tool.audit.ToolCallLedger;
import com.zl.d46.tool.adapter.SessionDerivedEquipmentAdapter;
import com.zl.d46.tool.port.EquipmentQueryPort;
import com.zl.d46.tool.port.SessionEquipmentFactReader;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 需求②用例一：设备不存在（D46 §8.1 DeviceNotFound + §7.4/G-2 出数据基准）。
 *
 * <p>历史层可达（fake reader 固定夹具）、入参合法、无匹配 → EMPTY；
 * 对照组（目标设备在会话内）必须 OK+resultCount≥1，证明链路非空心（G-2）。</p>
 */
class DeviceNotFoundTest {

    /** 触发 extractor 的显式标注夹具（m1 标识+型号，m2 故障码/起始/频率/状态/现象）。 */
    static final List<String> FACT_MESSAGES = List.of(
            "产线位置: CNC-A01，型号: MG-38A141，数控机床",
            "今天启动后出现故障码 E-501，反复报警，温度高，已停机");

    private final ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
    private final ToolArgumentValidator validator = new ToolArgumentValidator(catalog);
    private final AtomicInteger portCalls = new AtomicInteger();
    private Path ledgerFile;
    private ToolInvokeService service;

    private static ObjectProvider<AccessGuard> providerOf(AccessGuard guard) {
        ObjectProvider<AccessGuard> p = Mockito.mock(ObjectProvider.class);
        Mockito.when(p.getIfAvailable()).thenReturn(guard);
        return p;
    }

    private static AccessPolicyService stubAll() {
        return new AccessPolicyService() {
            @Override
            public PermissionScope scopeFor(AuthContext context) {
                return new PermissionScope(context.tenantId(), Set.of("ALL"),
                        Set.of("CNC-A01", "CNC-X99"), context.isAdmin()); // X99 在 scope：不存在态=EMPTY 而非越权 DENIED（G-1 分层）
            }
        };
    }

    private static SessionEquipmentFactReader fixedReader(List<String> messages) {
        return (actorUserId, sessionId) -> new EquipmentFactSource("s-fixed", actorUserId, messages);
    }

    private ToolInvokeService newService(List<String> messages) {
        try {
            ledgerFile = Files.createTempFile("d46-notfound-", ".jsonl");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        EquipmentQueryPort port = new SessionDerivedEquipmentAdapter(fixedReader(messages),
                new EquipmentInformationExtractor());
        AccessPolicyService policy = stubAll();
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

    private static AuthContext user() {
        return new AuthContext("d46nf01", "T-A", "D-1", Set.of("CNC-A01"), AuthContext.ROLE_USER);
    }

    private ToolExecutionResult invoke(Map<String, Object> args) {
        AuthContextHolder.restore(user());
        return service.invoke(new ToolInvocationRequest("get_device_status", null, args, false));
    }

    @Test
    @DisplayName("NF1 合法 deviceId 无匹配 → EMPTY/TOOL_EMPTY/items 空/totalCount=0/ALLOW/台账 1 行")
    void unknownDeviceId() throws Exception {
        newService(FACT_MESSAGES);
        var r = invoke(Map.of("deviceId", "CNC-X99"));
        assertEquals(ToolStatus.EMPTY, r.status());
        assertEquals(ToolReasonCode.TOOL_EMPTY, r.reasonCode());
        assertTrue(r.items().isEmpty());
        assertEquals(0, r.totalCount());
        assertEquals("ALLOW", r.auditEntry().permissionDecision());
        assertEquals(1, Files.readAllLines(ledgerFile).size(), "台账行数=调用次数（KP6）");
        assertEquals(1, portCalls.get(), "不存在态必须真实到达端口（区别于未装配）");
    }

    @Test
    @DisplayName("NF2 deviceModel 无匹配 → EMPTY（型号轴同型）")
    void unknownDeviceModel() {
        newService(FACT_MESSAGES);
        var r = invoke(Map.of("deviceModel", "MG-999999"));
        assertEquals(ToolStatus.EMPTY, r.status());
        assertEquals(ToolReasonCode.TOOL_EMPTY, r.reasonCode());
        assertTrue(r.items().isEmpty());
    }

    @Test
    @DisplayName("NF3 设备命中但故障码过滤不符 → EMPTY（faultCode 轴收窄）")
    void knownDeviceForeignFaultCode() {
        newService(FACT_MESSAGES);
        var r = invoke(Map.of("deviceId", "CNC-A01", "faultCode", "F-999"));
        assertEquals(ToolStatus.EMPTY, r.status());
        assertTrue(r.items().isEmpty());
    }

    @Test
    @DisplayName("G-2 基准：会话含事实 → OK/resultCount=1/九字段可溯源/台账行/remoteCalled=false")
    void knownDeviceReturnsTraceableView() throws Exception {
        newService(FACT_MESSAGES);
        var r = invoke(Map.of("deviceId", "CNC-A01"));
        assertEquals(ToolStatus.OK, r.status());
        assertEquals(1, r.totalCount());
        var v = (com.zl.d46.tool.port.model.EquipmentStatusView) r.items().get(0);
        assertEquals("CNC-A01", v.deviceId());           // ← m1 "产线位置: CNC-A01"
        assertEquals("MG-38A141", v.deviceModel());      // ← m1 "型号: MG-38A141"
        assertEquals("数控机床", v.deviceType());         // ← m1 类型词
        assertEquals("E-501", v.faultCode());            // ← m2 故障码
        assertEquals("已停机", v.currentState());        // ← m2 状态
        assertTrue(v.onset() != null && v.onset().startsWith("今天启动后"),
                "ONSET_PATTERN 贪 40 字含后续（extractor 既有语义）；onset 实际=" + v.onset());
        assertEquals("反复报警", v.frequency());         // ← m2 频率
        assertTrue(v.observedSymptoms().stream().anyMatch(s -> s.contains("温度高")));
        assertFalse(v.deviceModel().isBlank());
        var line = Files.readAllLines(ledgerFile).get(0);
        assertTrue(line.contains("\"catalogVersion\":\"v2\""));
        assertFalse(line.contains("CNC-A01"), "台账禁明文 deviceId（G-5）");
        assertTrue(line.contains("\"remoteCalled\":false"));
        assertTrue(line.matches(".*\"argsSha256\":\"[0-9a-f]{64}\".*"), "argsSha256 必须是 64 位摘要");
    }
}
