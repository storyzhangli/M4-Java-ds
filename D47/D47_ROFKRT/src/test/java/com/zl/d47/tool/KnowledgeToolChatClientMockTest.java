package com.zl.d47.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d47.access.AccessGuard;
import com.zl.d47.access.AccessPolicyService;
import com.zl.d47.access.AuthContext;
import com.zl.d47.access.AuthContextHolder;
import com.zl.d47.knowledge.KnowledgeChunk;
import com.zl.d47.tool.adapter.KnowledgeManualSearchAdapter;
import com.zl.d47.tool.audit.ToolCallLedger;
import com.zl.d47.tool.port.model.ManualSearchArgs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.function.FunctionToolCallback;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.zl.d47.tool.ToolTestKit.chunk;
import static com.zl.d47.tool.ToolTestKit.providerOf;

/**
 * 整改六第一层：ChatClient + 脚本化 ChatModel 的真实 Tool Calling 闭环（任务书§9.2）。
 *
 * <p>1.1.8 架构事实（javap 实测）：无 AbstractChatModel/ToolCallingAdvisor——
 * 工具执行循环由 ChatModel 实现方通过 {@link ToolCallingManager} 承载。本测试的
 * ScriptedChatModel 即按该契约实现：模型响应脚本化（mock 语义），而
 * 工具解析、{@code callback.call(JSON)} 执行、{@link ToolResponseMessage} 组装、
 * 循环收敛判断全部走 Spring AI <b>真实 DefaultToolCallingManager</b>。</p>
 *
 * <p>ToolCallback 函数体桥接 {@link ToolInvokeService}（非裸调 adapter）：模型
 * 环路与 HTTP 环路共用同一门禁+台账（任务书链路图"应用安全执行门"）。</p>
 *
 * <p>第二层（真实模型）NOT_RUN：全仓 ChatModel 实现=0（自研 AiChatService 无
 * tool 协议），阻碍登记 e2e/real-model-tool-call.md。</p>
 */
class KnowledgeToolChatClientMockTest {

    /** 工具入参（Jackson 反序列化目标；与 schema 四字段一致）。 */
    record ToolArgs(String query, String documentId, String section, Integer topK) {
    }

    private static final String SCHEMA_JSON = """
            {"type":"object","additionalProperties":false,"required":["query"],\
            "properties":{"query":{"type":"string"},"documentId":{"type":"string"},\
            "section":{"type":"string"},"topK":{"type":"integer","minimum":1,"maximum":5}}}""";

    /**
     * 脚本化模型：响应按队列出牌；tool_calls 时按框架契约交真实
     * DefaultToolCallingManager 执行并携带新 Prompt 重入（官方实现同款循环）。
     */
    static final class ScriptedChatModel implements ChatModel {
        final Deque<ChatResponse> script = new ArrayDeque<>();
        final List<Prompt> observed = new ArrayList<>();
        private final ToolCallingManager manager = DefaultToolCallingManager.builder().build();

        void enqueue(ChatResponse response) {
            script.add(response);
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            observed.add(prompt);
            ChatResponse response = script.removeFirst();
            while (response.getResult() != null
                    && response.getResult().getOutput().hasToolCalls()
                    && ToolCallingChatOptions.isInternalToolExecutionEnabled(prompt.getOptions())) {
                var result = manager.executeToolCalls(prompt, response);
                prompt = new Prompt(result.conversationHistory(), prompt.getOptions());
                observed.add(prompt);
                response = script.removeFirst();
            }
            return response;
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ToolCallingChatOptions.builder().build();
        }
    }

    private final KnowledgeChunk c1 = chunk("DOC-MOCK-01", "DOC-MOCK-01-C01",
            " mock 手册甲", "第1章", 1, "冷却液液位低于下刻线必须停机补充。");
    private final Path ledgerFile;
    private final AtomicInteger portCalls = new AtomicInteger();
    private final ToolInvokeService service;

    KnowledgeToolChatClientMockTest() {
        try {
            ledgerFile = Files.createTempFile("d47-chat-", ".jsonl");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public AccessPolicyService.PermissionScope scopeFor(AuthContext context) {
                return new AccessPolicyService.PermissionScope(
                        context.tenantId(), Set.of("ALL"), Set.of("ALL"), context.isAdmin());
            }
        };
        AccessGuard guard = new AccessGuard(policy);
        KnowledgeManualSearchAdapter adapter = new KnowledgeManualSearchAdapter(
                providerOf(ToolTestKit.retrievalReturning(List.of(c1))),
                providerOf(guard), ToolTestKit.publicOnlyPort(), providerOf(null));
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
        service = new ToolInvokeService(catalog, new ToolArgumentValidator(catalog),
                new ToolCallLedger(ledgerFile),
                Map.of("search_fault_manual", args -> {
                    portCalls.incrementAndGet();
                    return adapter.searchManual(new ManualSearchArgs(
                            (String) args.get("query"), (String) args.get("documentId"),
                            (String) args.get("section"), (Integer) args.get("topK")));
                }),
                providerOf(guard), policy);
    }

    @AfterEach
    void tearDown() {
        AuthContextHolder.clear();
        service.shutdown();
    }

    /** 模型环路桥接：ToolCallback 函数体走 ToolInvokeService（门禁+台账同一入口）。 */
    private ChatClient chatClient(ChatModel model) {
        var callback = FunctionToolCallback.<ToolArgs, String>builder("search_fault_manual",
                        input -> {
                            Map<String, Object> args = new HashMap<>();
                            args.put("query", input.query());
                            if (input.documentId() != null) {
                                args.put("documentId", input.documentId());
                            }
                            if (input.section() != null) {
                                args.put("section", input.section());
                            }
                            if (input.topK() != null) {
                                args.put("topK", input.topK());
                            }
                            var result = service.invoke(new ToolInvocationRequest(
                                    "search_fault_manual", null, args, false));
                            try {
                                return new ObjectMapper().writeValueAsString(Map.of(
                                        "status", result.status().name(),
                                        "reasonCode", result.reasonCode().code(),
                                        "items", result.items()));
                            } catch (Exception e) {
                                throw new IllegalStateException(e);
                            }
                        })
                .description("检索设备故障维护手册知识库")
                .inputSchema(SCHEMA_JSON)
                .inputType(ToolArgs.class)
                .build();
        return ChatClient.builder(model)
                .defaultOptions(ToolCallingChatOptions.builder()
                        .internalToolExecutionEnabled(true).build())
                .defaultToolCallbacks(callback)
                .build();
    }

    private static ChatResponse toolCallResponse(String argsJson) {
        AssistantMessage msg = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall(
                        "call-001", "function", "search_fault_manual", argsJson)))
                .build();
        return new ChatResponse(List.of(new Generation(msg)));
    }

    private static ChatResponse textResponse(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    @Test
    @DisplayName("TOOL-1 闭环：脚本 tool_call→真实框架执行→结果回传第二轮→终答；端口恰 1 次")
    void fullToolCallingLoop() {
        ScriptedChatModel model = new ScriptedChatModel();
        model.enqueue(toolCallResponse("{\"query\":\"冷却液液位\"}"));
        model.enqueue(textResponse("手册：液位低于下刻线必须停机补充。"));
        AuthContextHolder.restore(ToolTestKit.auth("d47chat01", "T-A"));

        String answer = chatClient(model).prompt("主轴过热手册怎么说").call().content();

        assertEquals("手册：液位低于下刻线必须停机补充。", answer);
        assertEquals(1, portCalls.get(), "工具真实执行恰 1 次（KP9 计数判据）");
        assertEquals(2, model.observed.size(), "第二轮 Prompt 存在（循环收敛）");
        // 第二轮 Prompt 必须含 ToolResponseMessage（结果真实回传模型，非仅本地丢弃）
        Prompt second = model.observed.get(1);
        boolean hasToolResponse = second.getInstructions().stream()
                .anyMatch(m -> m instanceof ToolResponseMessage);
        assertTrue(hasToolResponse, "第二轮上下文须含工具结果："
                + second.getInstructions().stream().map(Message::getMessageType).toList());
        ToolResponseMessage trm = (ToolResponseMessage) second.getInstructions().stream()
                .filter(m -> m instanceof ToolResponseMessage).findFirst().orElseThrow();
        String payload = trm.getResponses().get(0).responseData();
        assertTrue(payload.contains("DOC-MOCK-01"), "工具结果进入模型上下文：" + payload);
        assertTrue(payload.contains("TOOL_OK"));
    }

    @Test
    @DisplayName("TOOL-2 台账联动：模型环路调用在主链同一台账落 1 行（含身份）且 traceId 非空")
    void ledgerAuditOnModelLoop() throws Exception {
        ScriptedChatModel model = new ScriptedChatModel();
        model.enqueue(toolCallResponse("{\"query\":\"冷却液\"}"));
        model.enqueue(textResponse("done"));
        long before = Files.readAllLines(ledgerFile).stream().filter(l -> !l.isBlank()).count();
        AuthContextHolder.restore(ToolTestKit.auth("d47chat02", "T-A"));
        chatClient(model).prompt("手册").call().content();
        long after = Files.readAllLines(ledgerFile).stream().filter(l -> !l.isBlank()).count();
        assertEquals(before + 1, after, "模型环路调用同样审计落账");
        List<String> lines = Files.readAllLines(ledgerFile);
        JsonNode row = new ObjectMapper().readTree(lines.get(lines.size() - 1));
        assertEquals("d47chat02", row.get("actorUserId").asText(),
                "ThreadLocal 身份在 ChatClient 同步链路不丢");
        assertEquals("invoke.search_fault_manual", row.get("action").asText());
        assertTrue(row.get("traceId").asText().length() >= 16);
    }

    @Test
    @DisplayName("TOOL-3 未选工具：模型直接终答→端口 0 次执行、台账 0 行（§9.2 断言组）")
    void noToolCallZeroExecution() throws Exception {
        ScriptedChatModel model = new ScriptedChatModel();
        model.enqueue(textResponse("无需查手册，直接回答。"));
        AuthContextHolder.restore(ToolTestKit.auth("d47chat03", "T-A"));
        String answer = chatClient(model).prompt("今天天气").call().content();
        assertEquals("无需查手册，直接回答。", answer);
        assertEquals(0, portCalls.get());
        long rows = Files.readAllLines(ledgerFile).stream().filter(l -> !l.isBlank()).count();
        assertEquals(0, rows, "未选工具零执行记录");
    }

    @Test
    @DisplayName("TOOL-4 模型给非法参数：G1 门禁拒（ARGS_INVALID 回传模型），端口零执行")
    void invalidArgsRejectedAtGate() {
        ScriptedChatModel model = new ScriptedChatModel();
        model.enqueue(toolCallResponse("{\"query\":\"x\"}")); // minLength=2 违例
        model.enqueue(textResponse("参数被拒，换问法。"));
        AuthContextHolder.restore(ToolTestKit.auth("d47chat04", "T-A"));
        String answer = chatClient(model).prompt("手册").call().content();
        assertEquals(0, portCalls.get(), "门禁先于端口（KP2）");
        ToolResponseMessage trm = (ToolResponseMessage) model.observed.get(1)
                .getInstructions().stream()
                .filter(m -> m instanceof ToolResponseMessage).findFirst().orElseThrow();
        assertTrue(trm.getResponses().get(0).responseData().contains("TOOL_ARGS_INVALID"),
                "拒绝码如实回传模型：" + trm.getResponses().get(0).responseData());
        assertEquals("参数被拒，换问法。", answer);
    }
}
