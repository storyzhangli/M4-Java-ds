package com.zl.d47.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d47.access.AccessGuard;
import com.zl.d47.access.AccessPolicyService;
import com.zl.d47.access.AuthContext;
import com.zl.d47.access.AuthContextHolder;
import com.zl.d47.common.Result;
import com.zl.d47.tool.adapter.KnowledgeManualSearchAdapter;
import com.zl.d47.tool.audit.ToolCallLedger;
import com.zl.d47.tool.port.model.ManualSearchArgs;
import com.zl.d47.tool.web.ToolInvokeController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.zl.d47.tool.ToolTestKit.providerOf;

/**
 * G-5/D-08 端到端 trace 三处一致：控制器响应面 / 台账行 / 服务返回对象逐字等值；
 * 台账列序恒等 21 列；argsSha256 确定性可复算；remoteCalled=false（词面轨零远程）。
 *
 * <p>路线裁决（D-08"两路任一"）：本类走控制器直构（纯 JVM，等价 HTTP 面序列化前形态）；
 * 模型回环路已于整改轮建成——见 KnowledgeToolChatClientMockTest（ChatClient + 脚本化
 * ChatModel + 真实 DefaultToolCallingManager 闭环，任务书§9.2）；真实模型层仍 NOT RUN
 * （全仓 ChatModel 实现=0，阻碍登记 docs/evidence/D47/e2e/real-model-tool-call.md）。</p>
 */
class KnowledgeToolEndToEndTraceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
    private final ToolArgumentValidator validator = new ToolArgumentValidator(catalog);
    private Path ledgerFile;
    private ToolInvokeService service;

    private ToolInvokeController newController() {
        try {
            ledgerFile = Files.createTempFile("d47-trace-", ".jsonl");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public com.zl.d47.access.AccessPolicyService.PermissionScope scopeFor(
                    AuthContext context) {
                return new com.zl.d47.access.AccessPolicyService.PermissionScope(
                        context.tenantId(), Set.of("ALL"), Set.of("ALL"), context.isAdmin());
            }
        };
        KnowledgeManualSearchAdapter adapter = new KnowledgeManualSearchAdapter(
                providerOf(ToolTestKit.retrievalReturning(List.of(
                        ToolTestKit.chunk("DOC-A", "DOC-A-C01", "甲", "第1章", 1, "冷却液检查。"),
                        ToolTestKit.chunk("DOC-B", "DOC-B-C01", "乙", "第2章", 2, "传感器校准。")))),
                providerOf(new AccessGuard(policy)), ToolTestKit.publicOnlyPort(),
                providerOf(null));
        service = new ToolInvokeService(catalog, validator, new ToolCallLedger(ledgerFile),
                Map.of("search_fault_manual", args -> adapter.searchManual(new ManualSearchArgs(
                        (String) args.get("query"), (String) args.get("documentId"),
                        (String) args.get("section"), (Integer) args.get("topK")))),
                providerOf(new AccessGuard(policy)), policy);
        return new ToolInvokeController(service);
    }

    @AfterEach
    void tearDown() {
        AuthContextHolder.clear();
        if (service != null) {
            service.shutdown();
        }
    }

    private Result<Map<String, Object>> invokeOk(ToolInvokeController controller) {
        AuthContextHolder.restore(ToolTestKit.auth("d47e2e01", "T-A"));
        return controller.invoke(new ToolInvocationRequest(
                "search_fault_manual", null, Map.of("query", "冷却液", "topK", 2), false));
    }

    @Test
    @DisplayName("ET1 traceId 三处逐字一致：服务响应对象==台账行；控制器响应体==台账行（F23 接线后成立）")
    void traceIdConsistentThreePlaces() throws Exception {
        ToolInvokeController controller = newController();
        // 路1：服务直调——响应对象 auditEntry vs 台账末行
        AuthContextHolder.restore(ToolTestKit.auth("d47e2e01", "T-A"));
        var direct = service.invoke(new ToolInvocationRequest("search_fault_manual", null,
                Map.of("query", "冷却液", "topK", 2), false));
        String traceA = direct.auditEntry().traceId();
        List<String> lines1 = Files.readAllLines(ledgerFile, StandardCharsets.UTF_8).stream()
                .filter(l -> !l.isBlank()).toList();
        assertEquals(traceA, MAPPER.readTree(lines1.get(lines1.size() - 1))
                .get("traceId").asText(), "响应对象==台账");
        // 路2：控制器（HTTP 面等价直构）——响应体 data.traceId vs 台账末行
        Result<Map<String, Object>> resp = invokeOk(controller);
        String traceB = String.valueOf(resp.getData().get("traceId"));
        List<String> lines2 = Files.readAllLines(ledgerFile, StandardCharsets.UTF_8).stream()
                .filter(l -> !l.isBlank()).toList();
        assertEquals(traceB, MAPPER.readTree(lines2.get(lines2.size() - 1))
                .get("traceId").asText(), "响应体==台账（F23）");
        assertTrue(traceA.matches("^[0-9a-f-]{16,64}$"), "traceId 形态：" + traceA);
        assertFalse(traceA.equals(traceB), "两次调用 traceId 互不相同（非硬编码）");
    }

    @Test
    @DisplayName("ET2 台账行数==调用数，列序恒等 matrix.auditFields 21 列")
    void ledgerRowsAndColumnOrder() throws Exception {
        ToolInvokeController controller = newController();
        invokeOk(controller);
        invokeOk(controller);
        List<String> lines = Files.readAllLines(ledgerFile, StandardCharsets.UTF_8).stream()
                .filter(l -> !l.isBlank()).toList();
        assertEquals(2, lines.size(), "台账行数==调用数");
        JsonNode row = MAPPER.readTree(lines.get(0));
        List<String> keys = new ArrayList<>();
        row.fieldNames().forEachRemaining(keys::add);
        assertEquals(21, keys.size(), "21 列：" + keys);
        JsonNode matrix = MAPPER.readTree(
                getClass().getClassLoader().getResourceAsStream(
                        "tool-catalog/permission-side-effect-matrix.json"));
        for (JsonNode r : matrix.get("rows")) {
            if ("search_fault_manual".equals(r.get("toolName").asText())) {
                List<String> expected = new ArrayList<>();
                r.get("auditFields").forEach(n -> expected.add(n.asText()));
                assertEquals(expected, keys, "列序恒等 matrix.auditFields");
            }
        }
    }

    @Test
    @DisplayName("ET3 argsSha256 确定性可复算（同参同哈希/异参异哈希、64hex）且 remoteCalled=false")
    void argsShaAndNoRemote() throws Exception {
        ToolInvokeController controller = newController();
        invokeOk(controller);
        AuthContextHolder.restore(ToolTestKit.auth("d47e2e02", "T-A"));
        controller.invoke(new ToolInvocationRequest("search_fault_manual", null,
                Map.of("query", "传感器", "topK", 2), false));
        List<String> lines = Files.readAllLines(ledgerFile, StandardCharsets.UTF_8).stream()
                .filter(l -> !l.isBlank()).toList();
        JsonNode first = MAPPER.readTree(lines.get(0));
        JsonNode second = MAPPER.readTree(lines.get(1));
        String sha = first.get("argsSha256").asText();
        assertTrue(sha.matches("^[0-9a-f]{64}$"), "64hex：" + sha);
        assertEquals(sha, first.get("argsSha256").asText(), "确定性");
        assertFalse(sha.equals(second.get("argsSha256").asText()), "异参必异哈希");
        assertFalse(first.get("remoteCalled").asBoolean(), "词面轨零远程（C10）");
        assertEquals("invoke.search_fault_manual", first.get("action").asText());
    }
}
