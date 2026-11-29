package com.zl.d46.tool;

import com.zl.d46.access.AccessGuard;
import com.zl.d46.access.AccessPolicyService;
import com.zl.d46.access.AuthContext;
import com.zl.d46.access.AuthContextHolder;
import com.zl.d46.equipment.EquipmentInformationExtractor;
import com.zl.d46.tool.audit.ToolCallLedger;
import com.zl.d46.tool.adapter.SessionDerivedEquipmentAdapter;
import com.zl.d46.tool.port.EquipmentQueryPort;
import com.zl.d46.tool.port.model.EquipmentQueryArgs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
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
 * 需求②用例四：模型未选工具（D46 §8.1 ModelToolNotSelected，KP7 零真实模型）。
 *
 * <p>fake ChatModel 返回无 toolCalls 的 ChatResponse → 宿主循环零派发 →
 * 工具零执行/台账零行；对照组同 fake 返回带 get_device_status toolCall →
 * 按协议派发必须产生 1 行台账——防空断言假绿（G-4）。</p>
 *
 * <p>边界声明（D-06）：本类验证的是"toolCalls 有/无 → 执行分派"的协议语义，
 * ChatClient 内部自动循环挂载属 D47（A5 授权面），本轮不冒充端到端。</p>
 */
class ModelToolNotSelectedTest {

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
            ledgerFile = Files.createTempFile("d46-nts-", ".jsonl");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public PermissionScope scopeFor(AuthContext context) {
                return new PermissionScope(context.tenantId(), Set.of("ALL"),
                        Set.of("CNC-A01"), context.isAdmin());
            }
        };
        EquipmentQueryPort port = new SessionDerivedEquipmentAdapter(
                (actorUserId, sessionId) -> new com.zl.d46.tool.port.model.EquipmentFactSource(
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

    /** 宿主循环模拟（D47 ChatClient 同语义）：有 toolCalls 才派发 invoke。 */
    private void hostLoop(ChatResponse response) {
        AssistantMessage out = response.getResult().getOutput();
        if (!out.hasToolCalls()) {
            return; // 模型未选工具：零派发
        }
        for (AssistantMessage.ToolCall tc : out.getToolCalls()) {
            service.invoke(new ToolInvocationRequest(tc.name(), null,
                    parseArgs(tc.arguments()), false));
        }
    }

    private static Map<String, Object> parseArgs(String json) {
        if (json == null || json.isBlank() || "{}".equals(json.trim())) {
            return Map.of();
        }
        // 测试内最小解析（仅本用例的平铺字符串对象），禁引新依赖
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        java.util.regex.Matcher mm = java.util.regex.Pattern
                .compile("\"([^\"]+)\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        while (mm.find()) {
            m.put(mm.group(1), mm.group(2));
        }
        return m;
    }

    private ChatModel fakeReturning(ChatResponse response) {
        ChatModel model = Mockito.mock(ChatModel.class);
        Mockito.when(model.call(Mockito.any(Prompt.class))).thenReturn(response);
        return model;
    }

    @Test
    @DisplayName("MS1 模型返回无 toolCalls → 零执行：portCalls=0 且台账零行")
    void modelNoToolCallMeansZeroExecution() throws Exception {
        newService();
        AuthContextHolder.restore(new AuthContext("d46ms01", "T-A", "D-1",
                Set.of("CNC-A01"), AuthContext.ROLE_USER));
        var plain = AssistantMessage.builder().content("请提供设备编号以便查询。").build();
        ChatResponse response = new ChatResponse(List.of(new Generation(plain)));
        ChatModel model = fakeReturning(response);

        var got = model.call(new Prompt("设备状态怎么样？"));
        hostLoop(got);

        assertFalse(got.getResult().getOutput().hasToolCalls());
        assertEquals(0, portCalls.get(), "未选工具=零端口执行");
        assertEquals(0, Files.readAllLines(ledgerFile).size(), "未选工具=台账零行（KP6 行数=调用数）");
    }

    @Test
    @DisplayName("MS2 对照组：同 fake 返回含 get_device_status toolCall → 派发产生 1 行台账+OK")
    void controlGroupDispatchProducesLedgerRow() throws Exception {
        newService();
        AuthContextHolder.restore(new AuthContext("d46ms02", "T-A", "D-1",
                Set.of("CNC-A01"), AuthContext.ROLE_USER));
        var withCall = AssistantMessage.builder().content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall(
                        "tc-1", "function", "get_device_status", "{\"deviceId\":\"CNC-A01\"}")))
                .build();
        ChatResponse response = new ChatResponse(List.of(new Generation(withCall)));
        ChatModel model = fakeReturning(response);

        var got = model.call(new Prompt("CNC-A01 状态？"));
        hostLoop(got);

        assertEquals(1, portCalls.get(), "对照组必须真实派发（防空断言假绿，G-4）");
        List<String> lines = Files.readAllLines(ledgerFile);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("\"TOOL_OK\""));
    }
}
