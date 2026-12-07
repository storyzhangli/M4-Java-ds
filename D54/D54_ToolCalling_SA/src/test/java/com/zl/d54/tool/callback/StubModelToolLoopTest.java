package com.zl.d54.tool.callback;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d54.access.AuthContextHolder;
import com.zl.d54.config.AiProperties;
import com.zl.d54.service.ChatInvocation;
import com.zl.d54.service.DeepSeekAiChatService;
import com.zl.d54.service.ThinkingSettings;
import com.zl.d54.tool.D54TestKit;
import com.zl.d54.tool.ToolInvokeService;
import com.zl.d54.tool.config.ToolRetryPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.TreeMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T-H / T-L(动态段) / T-K①③ / 链账落盘：桩模型经<b>真实框架回路</b>驱动桥接层。
 *
 * <p><b>回路真实性说明（§4 裁决四 A 臂，禁手工调 callback 冒充端到端）</b>：桩
 * {@link ChatModel} 只脚本化<b>模型决策</b>（返回哪几枚 {@code tool_calls}），
 * 执行环节用的是真实 {@code DefaultToolCallingManager}——即
 * {@code options.getToolCallbacks()} → 按名解析 → {@code CatalogBackedToolCallback.call()}
 * → {@code ToolInvokeService.invoke()} → G0–G4 + 预算三轴 + 双账，全程与生产一致，
 * 零反射、零 mock 框架（§17.1 已证 {@code ChatModel} 仅一个抽象方法）。</p>
 *
 * <p>注入缝与出口归属见 §17.2：本臂走
 * {@code DeepSeekAiChatService#chat(ChatInvocation, ThinkingSettings)} →
 * {@code buildModelOptions()} → {@code chatModel.call(prompt)}，即演示链同一条路径。</p>
 *
 * <p><b>零外呼（I5）</b>：{@code api-key} 给的是显式假值且只在测试内构造，
 * 桩不发起任何网络调用；本类不读环境变量、不启容器。</p>
 */
@DisplayName("T-H/T-L/T-K：桩模型 + 真 ToolCallingManager 端到端")
class StubModelToolLoopTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String FINAL_ANSWER = "已按工具结果形成答复（桩模型，零外呼）";

    @AfterEach
    void signOut() {
        AuthContextHolder.clear();
    }

    // ==================== 桩模型 ====================

    /**
     * 脚本化 {@link ChatModel}：每轮返回预设 {@code tool_calls}，工具执行交真实管理器。
     *
     * <p>{@code prompts}/{@code toolPayloads}/{@code turns} 三组观测面分别服务
     * T-L（模型实际看到的 options 工具集）、T-K②（回喂体内容）、T-K③（轮次数）。</p>
     */
    /** 包内可见：{@code ModelFaceDbAcceptanceTest} 复用同一桩，禁在两个类里各造一份回路。 */
    static final class ScriptedChatModel implements ChatModel {

        private final List<List<AssistantMessage.ToolCall>> script;
        private final ToolCallingManager manager;
        private final AtomicInteger turn = new AtomicInteger();

        final List<Prompt> prompts = new CopyOnWriteArrayList<>();
        final List<String> toolNames = new CopyOnWriteArrayList<>();
        final List<String> toolPayloads = new CopyOnWriteArrayList<>();

        ScriptedChatModel(List<List<AssistantMessage.ToolCall>> script,
                          ToolCallingManager manager) {
            this.script = script;
            this.manager = manager;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            prompts.add(prompt);
            int index = turn.getAndIncrement();
            if (index >= script.size()) {
                return finalAnswer();
            }
            List<AssistantMessage.ToolCall> calls = script.get(index);
            if (calls.isEmpty()) {
                return finalAnswer();
            }
            AssistantMessage message = AssistantMessage.builder()
                    .content("")
                    .toolCalls(calls)
                    .build();
            ChatResponse withCalls = new ChatResponse(List.of(new Generation(message)));
            ToolExecutionResult result = manager.executeToolCalls(prompt, withCalls);
            for (Message m : result.conversationHistory()) {
                if (m instanceof ToolResponseMessage responseMessage) {
                    for (ToolResponseMessage.ToolResponse response
                            : responseMessage.getResponses()) {
                        toolNames.add(response.name());
                        toolPayloads.add(response.responseData());
                    }
                }
            }
            // 工具执行完即交回"最终答复"，脚本之外不发第二轮（T-K③ 轮次口径的根）
            return finalAnswer();
        }

        private ChatResponse finalAnswer() {
            return new ChatResponse(List.of(
                    new Generation(new AssistantMessage(FINAL_ANSWER))));
        }

        /** defaultOptions 面刻意返回 null（U12：不引入第二处工具来源）。 */
        @Override
        public ChatOptions getDefaultOptions() {
            return null;
        }

        int turns() {
            return turn.get();
        }
    }

    // ==================== 夹具 ====================

    private record Loop(D54TestKit.Harness harness, CatalogToolCallbackProvider provider,
                        ScriptedChatModel model, DeepSeekAiChatService service)
            implements AutoCloseable {
        @Override
        public void close() {
            harness.close();
        }
    }

    static String args(String query) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("query", query);
        return JSON.writeValueAsString(m);
    }

    /**
     * get_device_status 的合法入参名实测取自 tool-catalog.json（allowedFields=deviceId,
     * deviceModel,faultCode）——禁按 matrix 行文案或直觉写 deviceIdentifier
     * （那是 query_ticket 的字段名；写错会在 G1 落 ARGS_INVALID，四步链看似绿实则第二步没跑）。
     */
    static String deviceArgs() throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deviceId", D54TestKit.DEVICE);
        return JSON.writeValueAsString(m);
    }

    static String ticketArgs() throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deviceIdentifier", D54TestKit.DEVICE);
        return JSON.writeValueAsString(m);
    }

    static String draftArgs(String faultCode) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deviceIdentifier", D54TestKit.DEVICE);
        m.put("faultCode", faultCode);
        m.put("faultOccurredAt", "2026-12-07T09:30:00Z");
        m.put("symptomSummary", "主轴承温度过高伴异响-" + faultCode);
        return JSON.writeValueAsString(m);
    }

    static AssistantMessage.ToolCall call(int n, String tool, String arguments) {
        return new AssistantMessage.ToolCall("call-" + n, "function", tool, arguments);
    }

    private static ToolInvokeService.ToolPortExecutor port(
            java.util.function.Supplier<List<Map<String, Object>>> supplier) {
        return args -> supplier.get();
    }

    /** 四工具臂：三读 + 一枚假写端口（真库写臂在 {@code ModelFaceDbAcceptanceTest}）。 */
    private Loop loop(List<List<AssistantMessage.ToolCall>> script, boolean mountProvider) {
        Map<String, ToolInvokeService.ToolPortExecutor> executors = new LinkedHashMap<>();
        executors.put(D54TestKit.MANUAL, port(() -> D54TestKit.rows(2)));
        executors.put(D54TestKit.DEVICE_STATUS, port(() -> List.of(Map.of(
                "deviceIdentifier", D54TestKit.DEVICE, "temperatureC", 86, "status", "RUNNING"))));
        executors.put(D54TestKit.TICKET, port(() -> List.of(Map.of("ticketId", "TK-stub-1"))));
        executors.put(D54TestKit.DRAFT, port(() -> List.of(new LinkedHashMap<>(Map.of(
                "draftId", "DR-stub-0001", "status", "PENDING_APPROVAL", "reused", false)))));
        var harness = D54TestKit.harness(D54TestKit.writeProps(1), executors,
                ToolRetryPolicy.DEFAULT, null);
        var provider = new CatalogToolCallbackProvider(harness.catalog(), harness.service());
        ToolCallingManager manager = DefaultToolCallingManager.builder().build();
        var model = new ScriptedChatModel(script, manager);
        var aiProps = new AiProperties();
        aiProps.setApiKey("stub-key-non-blank-I5-zero-egress");
        aiProps.setModel("deepseek-stub");
        var service = new DeepSeekAiChatService(model, aiProps);
        if (mountProvider) {
            service.setModelFacingToolCallbacks(provider);
        }
        return new Loop(harness, provider, model, service);
    }

    static ChatInvocation invocation(String question) {
        return new ChatInvocation("你是设备维修助手；只允许按工具结果作答。", question, List.of());
    }

    private static List<String> mountedNames(CatalogToolCallbackProvider provider) {
        return java.util.Arrays.stream(provider.getToolCallbacks())
                .map(c -> c.getToolDefinition().name()).sorted().collect(Collectors.toList());
    }

    // ==================== T-H：真实回路的 4 步序列 ====================

    @Test
    @DisplayName("T-H-1 桩返回 4 枚 tool_calls → 4 步全经回调执行，工具名取自模型返回体")
    void fourStepSequenceExecutedThroughFramework() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                call(1, D54TestKit.MANUAL, args("主轴承温度过高 异响")),
                call(2, D54TestKit.DEVICE_STATUS, deviceArgs()),
                call(3, D54TestKit.TICKET, ticketArgs()),
                call(4, D54TestKit.DRAFT, draftArgs("D54-TCSA-LOOP-1"))));
        try (var f = loop(script, true)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            var result = f.service().chat(invocation("3号主轴承温度过高伴异响，怎么处理"),
                    ThinkingSettings.legacyDefault());
            assertNotNull(result);
            assertEquals(4, f.model().toolNames.size(),
                    "模型侧应看到 4 条工具回执，实测=" + f.model().toolNames);
            assertEquals(List.of(D54TestKit.DRAFT, D54TestKit.DEVICE_STATUS, D54TestKit.TICKET,
                            D54TestKit.MANUAL),
                    new ArrayList<>(new TreeSet<>(f.model().toolNames)),
                    "4 步工具名必须来自模型返回的 tool_calls，非脚本指定端点");
            for (int i = 0; i < f.model().toolPayloads.size(); i++) {
                String st = JSON.readTree(f.model().toolPayloads.get(i))
                        .path("status").asText();
                assertTrue(st.equals("OK") || st.equals("EMPTY"),
                        "第" + (i + 1) + "步 status 须为 OK/EMPTY，实测="
                                + f.model().toolPayloads.get(i));
            }
            assertEquals(4, f.harness().ledgerLines().size(), "4 步须在 21 列权威台账留 4 行");
            assertEquals(4, f.harness().recordLines().size(), "4 步须在执行记录留 4 行");
        }
    }

    @Test
    @DisplayName("T-H-2 模型看到的每一枚工具回执都是可解析 JSON 且含 status/reasonCode")
    void modelFacingPayloadsAreStructured() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                call(1, D54TestKit.MANUAL, args("序列号规则"))));
        try (var f = loop(script, true)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            f.service().chat(invocation("手册里序列号怎么写"), ThinkingSettings.legacyDefault());
            assertEquals(1, f.model().toolPayloads.size());
            JsonNode node = JSON.readTree(f.model().toolPayloads.get(0));
            assertTrue(node.isObject());
            assertEquals("OK", node.path("status").asText(), node.toString());
            assertEquals("TOOL_OK", node.path("reasonCode").asText());
            assertFalse(node.path("traceId").asText().isBlank());
        }
    }

    @Test
    @DisplayName("T-H-3 双账同 traceId 与链账 traceId 三方一致（T-F 的端到端形态）")
    void threeWayTraceIdConsistency() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                call(1, D54TestKit.MANUAL, args("互校"))));
        try (var f = loop(script, true)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            f.service().chat(invocation("互校一下"), ThinkingSettings.legacyDefault());
            var hops = f.provider().recentHops(10);
            assertEquals(1, hops.size(), "chainId 由 buildModelOptions 开链，回调须登记到同链");
            String chainTrace = hops.get(0).traceId();
            String ledgerTrace = D54TestKit.str(f.harness().ledgerLines().get(0), "traceId");
            String recordTrace = D54TestKit.str(f.harness().recordLines().get(0), "traceId");
            assertEquals(ledgerTrace, recordTrace, "台账与执行记录不同 traceId 即双账断裂");
            assertEquals(ledgerTrace, chainTrace, "链账 traceId 必须等于权威台账 traceId");
            String modelTrace = JSON.readTree(f.model().toolPayloads.get(0))
                    .path("traceId").asText();
            assertEquals(ledgerTrace, modelTrace, "模型可见 traceId 必须与权威账同源");
        }
    }

    // ==================== T-L：挂载面双向断言 ====================

    @Test
    @DisplayName("T-L-1 授权出口 options 内回调集恰为 catalog 7 枚（模型所见即权威集）")
    void authorizedExitCarriesExactlySevenCallbacks() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of());
        try (var f = loop(script, true)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            f.service().chat(invocation("看得到哪些工具"), ThinkingSettings.legacyDefault());
            Prompt prompt = f.model().prompts.get(0);
            assertNotNull(prompt.getOptions(), "带 options 出口必须非空");
            var options = (DeepSeekChatOptions) prompt.getOptions();
            List<ToolCallback> callbacks = options.getToolCallbacks();
            assertEquals(7, callbacks.size(), "实测=" + callbacks.size());
            assertEquals(new TreeSet<>(f.harness().catalog().names()),
                    callbacks.stream().map(c -> c.getToolDefinition().name())
                            .collect(Collectors.toCollection(TreeSet::new)));
            assertEquals(mountedNames(f.provider()),
                    callbacks.stream().map(c -> c.getToolDefinition().name()).sorted()
                            .collect(Collectors.toList()));
        }
    }

    @Test
    @DisplayName("T-L-2 同一 options 内零字符串式挂载痕迹（toolNames 恒空，I10 正证）")
    void noScanStyleNamesOnAuthorizedExit() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of());
        try (var f = loop(script, true)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            f.service().chat(invocation("问一句"), ThinkingSettings.legacyDefault());
            var options = (DeepSeekChatOptions) f.model().prompts.get(0).getOptions();
            assertTrue(options.getToolNames() == null || options.getToolNames().isEmpty(),
                    "出现 toolNames 即说明走了 resolver 回落 bean 扫描的路径: "
                            + options.getToolNames());
            assertTrue(options.getToolContext() == null || options.getToolContext().isEmpty(),
                    "本代不经 ToolContext 携带身份（D-08 甲案）");
        }
    }

    @Test
    @DisplayName("T-L-3 未授权出口（chat(String)）Prompt 不带 options，回调集恒空")
    void unauthorizedExitHasZeroTools() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of());
        try (var f = loop(script, true)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            f.service().chat("这是一条不经注入点的旧链路");
            Prompt prompt = f.model().prompts.get(0);
            assertNull(prompt.getOptions(),
                    "chat(String) 出口刻意保持无 options（§4 裁决七第 2 条），实测非空即扩面");
        }
    }

    @Test
    @DisplayName("T-L-4 未授权出口（chat(ChatInvocation) 单参）同样零工具")
    void unauthorizedTwoArgExitHasZeroTools() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of());
        try (var f = loop(script, true)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            f.service().chat(invocation("旧角色链路仍零工具"));
            Prompt prompt = f.model().prompts.get(0);
            assertNull(prompt.getOptions(), "单参 ChatInvocation 出口不得被注入工具");
        }
    }

    @Test
    @DisplayName("T-L-5 开关关闭态（未注入 provider）options 逐字段与改造前等价")
    void zeroDiffWhenProviderAbsent() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of());
        try (var f = loop(script, false)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            f.service().chat(invocation("闸关着"), ThinkingSettings.legacyDefault());
            var options = (DeepSeekChatOptions) f.model().prompts.get(0).getOptions();
            assertNotNull(options);
            assertTrue(options.getToolCallbacks() == null || options.getToolCallbacks().isEmpty(),
                    "model-facing=false 却挂到工具即双闸失效（§15-1 硬判据）");
            assertTrue(options.getToolNames() == null || options.getToolNames().isEmpty());
            assertEquals(0, f.provider().hopTotal(), "关闸态不得产生任何模型面跳");
            assertEquals(0, f.harness().ledgerLines().size());
        }
    }

    @Test
    @DisplayName("T-L-6 模型请求数与开链数一一对应（链轴不串请求）")
    void oneChainPerModelRequest() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(), List.of());
        try (var f = loop(script, true)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            f.service().chat(invocation("第一问"), ThinkingSettings.legacyDefault());
            String first = f.provider().lastChainId();
            f.service().chat(invocation("第二问"), ThinkingSettings.legacyDefault());
            String second = f.provider().lastChainId();
            assertNotNull(first);
            assertNotNull(second);
            assertFalse(first.equals(second), "两次请求必须开两条链");
            assertEquals(0, f.provider().hopsOf(first).size());
        }
    }

    // ==================== T-K：错误回喂三断言 ====================

    @Test
    @DisplayName("T-K1-1 application.yml 显式在册 spring.ai.tools.throw-exception-on-error=true")
    void ymlPinsThrowOnModelError() throws Exception {
        String yml = java.nio.file.Files.readString(
                Path.of("src", "main", "resources", "application.yml"),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(yml.contains("throw-exception-on-error: true"),
                "键缺失或非 true 即回到框架默认 false（异常原文回喂模型）");
        // 结构位断言：该键必须挂在 spring.ai 之下，禁写成 app.tool 下的同名孤儿键
        int springIdx = yml.indexOf("\nspring:");
        int appIdx = yml.indexOf("\napp:");
        int keyIdx = yml.indexOf("throw-exception-on-error:");
        assertTrue(springIdx >= 0 && keyIdx > springIdx && (appIdx < 0 || keyIdx < appIdx),
                "键位置错误：springIdx=" + springIdx + " keyIdx=" + keyIdx + " appIdx=" + appIdx);
    }

    @Test
    @DisplayName("T-K3-1 工具异常后模型轮次恒 1（无自重试放大，需求②核心判据）")
    void noRoundAmplificationAfterToolError() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                call(1, D54TestKit.MANUAL, args("炸一次"))));
        Map<String, ToolInvokeService.ToolPortExecutor> executors = new LinkedHashMap<>();
        executors.put(D54TestKit.MANUAL, args -> {
            throw new IllegalStateException("connection refused to host 10.2.3.4");
        });
        var harness = D54TestKit.harness(D54TestKit.readOnlyProps(), executors,
                ToolRetryPolicy.DEFAULT, null);
        try {
            var provider = new CatalogToolCallbackProvider(harness.catalog(), harness.service());
            var manager = DefaultToolCallingManager.builder().build();
            var model = new ScriptedChatModel(script, manager);
            var aiProps = new AiProperties();
            aiProps.setApiKey("stub-key-non-blank-I5-zero-egress");
            var service = new DeepSeekAiChatService(model, aiProps);
            service.setModelFacingToolCallbacks(provider);
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            service.chat(invocation("异常后还会再问一轮吗"), ThinkingSettings.legacyDefault());
            assertEquals(1, model.turns(), "模型轮次放大即无限循环入口，实测=" + model.turns());
            assertEquals(1, model.toolNames.size(), "同一异常工具只被执行一次");
            JsonNode node = JSON.readTree(model.toolPayloads.get(0));
            assertEquals("UNSUPPORTED", node.path("status").asText(), node.toString());
            for (String forbidden : List.of("Exception", "at com.", "SELECT ", "jdbc:",
                    "connection refused", "10.2.3.4")) {
                assertFalse(model.toolPayloads.get(0).contains(forbidden),
                        "回喂体泄漏内部细节「" + forbidden + "」");
            }
            assertEquals(1, harness.ledgerLines().size());
        } finally {
            harness.close();
        }
    }

    @Test
    @DisplayName("T-K2-5 框架侧回喂文本即桥接件的结构化 JSON（非异常原文，B1 生效实证）")
    void frameworkSeesStructuredJsonNotRawThrowable() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                call(9, D54TestKit.MANUAL, args("x"))));
        Map<String, ToolInvokeService.ToolPortExecutor> executors = new LinkedHashMap<>();
        executors.put(D54TestKit.MANUAL, args -> {
            throw new IllegalStateException("ORA-00942: table or view does not exist "
                    + "at com.zl.d54.tool.adapter.CreateTicketDraftToolAdapter");
        });
        var harness = D54TestKit.harness(D54TestKit.readOnlyProps(), executors,
                ToolRetryPolicy.DEFAULT, null);
        try {
            var provider = new CatalogToolCallbackProvider(harness.catalog(), harness.service());
            var model = new ScriptedChatModel(script, DefaultToolCallingManager.builder().build());
            var aiProps = new AiProperties();
            aiProps.setApiKey("stub-key-non-blank");
            var service = new DeepSeekAiChatService(model, aiProps);
            service.setModelFacingToolCallbacks(provider);
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            service.chat(invocation("看一眼回喂内容"), ThinkingSettings.legacyDefault());
            String payload = model.toolPayloads.get(0);
            assertTrue(payload.startsWith("{") && payload.endsWith("}"),
                    "回喂体必须是 JSON 对象文本，实测=" + payload);
            assertFalse(payload.contains("ORA-"));
            assertFalse(payload.contains("at com."));
            assertNotNull(JSON.readTree(payload).path("reasonCode").asText());
        } finally {
            harness.close();
        }
    }

    // ==================== 身份与权限（§5 无权限场景，模型面） ====================

    @Test
    @DisplayName("AUTH-1 模型面越权写：无身份 → 写端口零调用、草稿视图不出现")
    void modelFaceWriteWithoutIdentityIsRefused() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                call(1, D54TestKit.DRAFT, draftArgs("D54-TCSA-LOOP-NOAUTH"))));
        AtomicInteger draftCalls = new AtomicInteger();
        Map<String, ToolInvokeService.ToolPortExecutor> executors = new LinkedHashMap<>();
        executors.put(D54TestKit.MANUAL, port(() -> D54TestKit.rows(1)));
        executors.put(D54TestKit.DEVICE_STATUS, port(() -> D54TestKit.rows(1)));
        executors.put(D54TestKit.TICKET, port(() -> D54TestKit.rows(1)));
        executors.put(D54TestKit.DRAFT, args -> {
            draftCalls.incrementAndGet();
            return List.of(Map.of("draftId", "DR-should-not-exist"));
        });
        var harness = D54TestKit.harness(D54TestKit.writeProps(1), executors,
                ToolRetryPolicy.DEFAULT, null);
        try {
            var provider = new CatalogToolCallbackProvider(harness.catalog(), harness.service());
            var model = new ScriptedChatModel(script, DefaultToolCallingManager.builder().build());
            var aiProps = new AiProperties();
            aiProps.setApiKey("stub-key-non-blank");
            var service = new DeepSeekAiChatService(model, aiProps);
            service.setModelFacingToolCallbacks(provider);
            AuthContextHolder.clear();
            service.chat(invocation("给我建一张工单"), ThinkingSettings.legacyDefault());
            JsonNode node = JSON.readTree(model.toolPayloads.get(0));
            assertEquals(0, draftCalls.get(), "无身份时写端口必须零调用（不是返回后丢弃）");
            assertEquals("DENIED", node.path("status").asText(), node.toString());
            assertEquals("TOOL_DENIED_CONTEXT", node.path("reasonCode").asText());
            // 实测在册行为（与 C-3 同口径，非本代引入）：ThreadLocal 身份缺失的拒绝
            // 发生在 21 列台账落行之前，故权威台账与执行记录均为 0 行，traceId 键缺席；
            // 该事件的可追性只由桥接层链账（provider 内存 hop 账）承载。
            // 本代把该缺口如实登记为 G-01（见 D54-02 文档），不改生产码（属 L1 冻结件面）。
            assertEquals(0, harness.ledgerLines().size(),
                    "无身份拒绝在台账零留痕是既有行为，本测试钉住它防后续代误读为已留痕");
            assertEquals(0, harness.recordLines().size(), "执行记录同样 0 行");
            assertFalse(node.has("traceId"), "auditEntry 为空时不得凭空造 traceId: " + node);
            List<CatalogToolCallbackProvider.Hop> hops =
                    provider.hopsOf(provider.lastChainId());
            assertEquals(1, hops.size(), "链账必须记到这一跳，否则该事件完全不可追");
            assertEquals(D54TestKit.DRAFT, hops.get(0).toolName());
            assertEquals("DENIED", hops.get(0).status());
        } finally {
            harness.close();
        }
    }

    // ==================== 链账落盘（§5 正常场景证据件） ====================

    @Test
    @DisplayName("CHAIN-1 四步链的 chain-trace.jsonl 由双账现读生成并落 evidence")
    void chainTraceFileIsWrittenFromDualAccounts() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                call(1, D54TestKit.MANUAL, args("温度过高")),
                call(2, D54TestKit.DEVICE_STATUS, deviceArgs()),
                call(3, D54TestKit.TICKET, ticketArgs()),
                call(4, D54TestKit.DRAFT, draftArgs("D54-TCSA-CHAIN"))));
        try (var f = loop(script, true)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            f.service().chat(invocation("3号主轴承温度过高伴异响，怎么处理"),
                    ThinkingSettings.legacyDefault());
            String chain = f.provider().lastChainId();
            var hops = f.provider().hopsOf(chain);
            assertEquals(4, hops.size());
            StringBuilder sb = new StringBuilder();
            for (var hop : hops) {
                sb.append(JSON.writeValueAsString(hop.toOrderedMap())).append('\n');
            }
            Path dir = D54TestKit.evidenceDir("chain");
            java.nio.file.Files.createDirectories(dir);
            Path file = dir.resolve("chain-trace.jsonl");
            java.nio.file.Files.writeString(file, sb.toString(),
                    java.nio.charset.StandardCharsets.UTF_8);
            String back = java.nio.file.Files.readString(file,
                    java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(4, back.lines().count());
            for (String line : back.lines().toList()) {
                JsonNode node = JSON.readTree(line);
                assertEquals(chain, node.path("chainId").asText());
                assertFalse(node.path("traceId").asText().isBlank());
            }
            // §7-② 硬约束：镜头 2 须回显「模型返回体里的 tool_calls 原文」
            // （id/type/name/arguments 四字段），并显式标 STUB——桩非真模型，
            // 真模型演示臂按 D-05 乙未执行（NOT RUN），禁把桩结果写成真模型结果。
            var tcList = new java.util.ArrayList<Map<String, Object>>();
            for (var tc : script.get(0)) {
                Map<String, Object> m = new java.util.LinkedHashMap<>();
                m.put("id", tc.id());
                m.put("type", tc.type());
                m.put("name", tc.name());
                m.put("arguments", JSON.readTree(tc.arguments()));
                tcList.add(m);
            }
            Map<String, Object> doc = new java.util.LinkedHashMap<>();
            doc.put("arm", "STUB");
            doc.put("note", "脚本化 ChatModel 返回体，非真模型输出；真模型演示臂 NOT RUN（D-05 乙）");
            doc.put("chainId", chain);
            doc.put("hopCount", hops.size());
            doc.put("toolCalls", tcList);
            Path demoDir = D54TestKit.evidenceDir("demo");
            java.nio.file.Files.createDirectories(demoDir);
            JSON.writerWithDefaultPrettyPrinter()
                    .writeValue(demoDir.resolve("stub-tool-calls-raw.json").toFile(), doc);

            // 与权威台账逐行对齐（同 traceId 同工具名）
            var ledgerByName = new TreeMap<String, String>();
            for (var line : f.harness().ledgerLines()) {
                ledgerByName.put(D54TestKit.str(line, "toolName"),
                        D54TestKit.str(line, "traceId"));
            }
            for (var hop : hops) {
                assertEquals(ledgerByName.get(hop.toolName()), hop.traceId(),
                        hop.toolName() + " 链账与台账 traceId 不一致");
            }
        }
    }

    @Test
    @DisplayName("CHAIN-2 空检索臂：EMPTY 回喂模型且禁伪装 OK，证据件 negative-empty.jsonl 落盘")
    void emptySearchArmWritesEvidence() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                call(1, D54TestKit.MANUAL, args("根本不存在的关键词XYZ"))));
        Map<String, ToolInvokeService.ToolPortExecutor> executors = new LinkedHashMap<>();
        executors.put(D54TestKit.MANUAL, port(List::of));
        var harness = D54TestKit.harness(D54TestKit.readOnlyProps(), executors,
                ToolRetryPolicy.DEFAULT, null);
        try {
            var provider = new CatalogToolCallbackProvider(harness.catalog(), harness.service());
            var model = new ScriptedChatModel(script, DefaultToolCallingManager.builder().build());
            var aiProps = new AiProperties();
            aiProps.setApiKey("stub-key-non-blank");
            var service = new DeepSeekAiChatService(model, aiProps);
            service.setModelFacingToolCallbacks(provider);
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            service.chat(invocation("查一下 XYZ 的处理规程"), ThinkingSettings.legacyDefault());
            JsonNode node = JSON.readTree(model.toolPayloads.get(0));
            assertEquals("EMPTY", node.path("status").asText(), node.toString());
            assertEquals("TOOL_EMPTY", node.path("reasonCode").asText());
            assertEquals(0, node.path("items").size());
            D54TestKit.appendEvidence("chain", "negative-empty.jsonl",
                    JSON.writeValueAsString(Map.of(
                            "scenario", "S15",
                            "face", "MODEL",
                            "tool", D54TestKit.MANUAL,
                            "status", node.path("status").asText(),
                            "reasonCode", node.path("reasonCode").asText(),
                            "traceId", node.path("traceId").asText(),
                            "items", 0)) + '\n');
        } finally {
            harness.close();
        }
    }

    @Test
    @DisplayName("CHAIN-3 工具失败臂：模型面证据件 negative-fault-model-face.jsonl 与 HTTP 面同源")
    void faultArmWritesEvidence() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                call(1, D54TestKit.MANUAL, args("触发端口异常"))));
        Map<String, ToolInvokeService.ToolPortExecutor> executors = new LinkedHashMap<>();
        executors.put(D54TestKit.MANUAL, args -> {
            throw new IllegalStateException("unexpected null view value from fixture arm");
        });
        var harness = D54TestKit.harness(D54TestKit.readOnlyProps(), executors,
                ToolRetryPolicy.DEFAULT, null);
        try {
            var provider = new CatalogToolCallbackProvider(harness.catalog(), harness.service());
            var model = new ScriptedChatModel(script, DefaultToolCallingManager.builder().build());
            var aiProps = new AiProperties();
            aiProps.setApiKey("stub-key-non-blank");
            var service = new DeepSeekAiChatService(model, aiProps);
            service.setModelFacingToolCallbacks(provider);
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            service.chat(invocation("端口炸了会怎样"), ThinkingSettings.legacyDefault());
            JsonNode node = JSON.readTree(model.toolPayloads.get(0));
            assertEquals("ERROR", node.path("status").asText(), node.toString());
            assertEquals("TOOL_UPSTREAM_ERROR", node.path("reasonCode").asText());
            D54TestKit.appendEvidence("chain", "negative-fault-model-face.jsonl",
                    JSON.writeValueAsString(Map.of(
                            "scenario", "S16",
                            "face", "MODEL",
                            "tool", D54TestKit.MANUAL,
                            "status", node.path("status").asText(),
                            "reasonCode", node.path("reasonCode").asText(),
                            "payloadHasException", node.toString().contains("Exception"),
                            "modelTurns", model.turns())) + '\n');
        } finally {
            harness.close();
        }
    }

    // ==================== 结构护栏（禁在测试里造第二权威） ====================

    @Test
    @DisplayName("GUARD-1 桩模型未被直接调 callback（回路由 manager 执行，证未手工冒充）")
    void callbacksAreExecutedByManagerNotTest() throws Exception {
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                call(1, D54TestKit.MANUAL, args("看看回路"))));
        try (var f = loop(script, true)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            // 本测试全程只调 service.chat(...)；若回调被测试直接调用，则 prompts 会为空
            // 而 toolPayloads 非空——此断言把该形态钉死为红。
            f.service().chat(invocation("走一遍真回路"), ThinkingSettings.legacyDefault());
            assertEquals(1, f.model().prompts.size());
            assertFalse(f.model().toolPayloads.isEmpty());
            ToolDefinition def = f.provider().getToolCallbacks()[0].getToolDefinition();
            assertNotNull(def.name());
            assertEquals(new TreeSet<>(f.harness().catalog().names()),
                    java.util.Arrays.stream(f.provider().getToolCallbacks())
                            .map(c -> c.getToolDefinition().name())
                            .collect(Collectors.toCollection(TreeSet::new)));
        }
    }

}
