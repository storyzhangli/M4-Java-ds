package com.zl.d48.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d48.equipment.model.EquipmentTicketCandidate;
import com.zl.d48.history.ChatHistoryService;
import com.zl.d48.history.model.ChatSession;
import com.zl.d48.history.model.HistoryMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 白名单出栈面（T-P17，KP5）：双向等集、截断上限、原话术不回显、candidateOnly
 * 必出、updatedAt 只能是消息真实时间或 null（H2 禁 now 兜底）。反例必须被杀死。
 */
class TicketFieldWhitelistTest {

    @TempDir
    Path tmp;

    private final ObjectMapper json = new ObjectMapper();

    @AfterEach
    void tearDown() {
        TicketTestKit.signOut();
    }

    @Test
    @DisplayName("WL-1 查询面出栈键集 == TicketView 声明 6 字段（双向等集，多一少一都算失败）")
    void queryViewKeysExactlyDeclared() throws Exception {
        TicketTestKit.signInAs("d48u-wl1", "ADMIN");
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES));

        ToolExecutionResult r = h.query(Map.of("deviceIdentifier", "CNC-A7"));
        assertThat(r.items()).hasSize(1);

        JsonNode row = json.valueToTree(r.items().get(0));
        assertThat(streamNames(row)).containsExactlyInAnyOrder(
                "ticketId", "deviceIdentifier", "faultCode", "category", "statusNote", "updatedAt");
    }

    @Test
    @DisplayName("WL-2 详情面出栈键集 == 声明 14 字段（missingInformation 已降级，原列表键禁出现）")
    void detailViewKeysExactlyDeclared() throws Exception {
        TicketTestKit.signInAs("d48u-wl2", "ADMIN");
        EquipmentTicketCandidate c = TicketTestKit.syntheticCandidate(3);
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(List.of()),
                TicketTestKit.providerOf(null), List.of(c));

        ToolExecutionResult r = h.detail(Map.of("ticketRef", TicketTestKit.refFor("d48u-wl2", c)));
        assertThat(r.items()).hasSize(1);

        JsonNode row = json.valueToTree(r.items().get(0));
        assertThat(streamNames(row)).containsExactlyInAnyOrder(
                "ticketRef", "symptomSummary", "ticketCategory", "candidateStatus", "sourceType",
                "deviceModel", "deviceIdentifier", "faultCode", "candidateOnly",
                "observedSymptoms", "uncertaintyNote", "missingInformationCount",
                "missingInformationCategories", "updatedAt");
        assertThat(row.has("missingInformation")).as("原始话术列表键禁出现").isFalse();
    }

    @Test
    @DisplayName("WL-3 反例截断：8 症状→5 条、260 字→201（含省略号）、400 字摘要→201、5 缺项→≤5 类别且零话术回显")
    void oversizedInputsTruncated() throws Exception {
        TicketTestKit.signInAs("d48u-wl3", "ADMIN");
        EquipmentTicketCandidate big = TicketTestKit.oversizedCandidate();
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(List.of()),
                TicketTestKit.providerOf(null), List.of(big));

        ToolExecutionResult r = h.detail(Map.of("ticketRef", TicketTestKit.refFor("d48u-wl3", big)));
        JsonNode row = json.valueToTree(r.items().get(0));

        assertThat(row.path("observedSymptoms")).hasSize(5);
        for (JsonNode symptom : row.path("observedSymptoms")) {
            assertThat(symptom.asText().length()).isLessThanOrEqualTo(201);
        }
        assertThat(row.path("symptomSummary").asText().length()).isLessThanOrEqualTo(201);
        assertThat(row.path("uncertaintyNote").asText().length()).isLessThanOrEqualTo(201);
        assertThat(row.path("missingInformationCount").asInt()).isEqualTo(5);
        // 受控类别映射（"其它待补充项"→OTHER）且原话术零回显
        assertThat(textOf(row.path("missingInformationCategories")))
                .contains("DEVICE_IDENTITY", "SYMPTOM", "SAFETY_STATE", "FAULT_CODE", "OTHER")
                .doesNotContain("请补充");
        assertThat(row.path("candidateOnly").asBoolean()).as("KP2 恒 true 必出").isTrue();
    }

    @Test
    @DisplayName("WL-4 updatedAt：history 缺席→null；有消息→消息真实时间（非 now()），与候选链解耦")
    void updatedAtRealTimeNotNullFallback() throws Exception {
        TicketTestKit.signInAs("d48u-wl4", "ADMIN");

        // 臂 1：无 history → null（诚实缺席，非伪造）
        TicketTestKit.Harness hNull = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES),
                TicketTestKit.providerOf(null));
        ToolExecutionResult rNull = hNull.query(Map.of("deviceIdentifier", "CNC-A7"));
        assertThat(json.valueToTree(rNull.items().get(0)).path("updatedAt").isNull())
                .as("history 不可得必须 null，禁 now 兜底").isTrue();

        // 臂 2：有 history 固定时刻 → ISO 等于该时刻换算，非当前时间
        LocalDateTime fixed = LocalDateTime.of(2026, 11, 30, 9, 15, 30);
        ChatHistoryService history = mock(ChatHistoryService.class);
        ChatSession session = new ChatSession();
        session.setSessionId("sess-real-1");
        when(history.pageSessions(eq("d48u-wl4"), anyInt(), anyInt()))
                .thenReturn(new ChatHistoryService.PageResult<>(List.of(session), 1, 1, 1));
        HistoryMessage userMsg = new HistoryMessage();
        userMsg.setRole(ChatHistoryService.ROLE_USER);
        userMsg.setContent(TicketTestKit.MSG_SYMPTOM);
        userMsg.setCreatedAt(fixed.minusDays(1));
        userMsg.setUpdatedAt(fixed);
        when(history.getContextWindow(anyString())).thenReturn(List.of(userMsg));

        TicketTestKit.Harness hFix = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES),
                TicketTestKit.providerOf(history));
        ToolExecutionResult rFix = hFix.query(Map.of("deviceIdentifier", "CNC-A7"));
        String updatedAt = json.valueToTree(rFix.items().get(0)).path("updatedAt").asText();
        String expected = fixed.atZone(java.time.ZoneId.systemDefault()).toInstant().toString();

        assertThat(updatedAt).isEqualTo(expected);
        assertThat(java.time.Instant.parse(updatedAt).getEpochSecond())
                .as("距 2026-12-01 至少 1 天，绝非 now() 伪造")
                .isLessThan(java.time.Instant.now().getEpochSecond() - 86400);
    }

    @Test
    @DisplayName("WL-5 身份/PII 零出栈：userId/tenantId/deptId 键与消息原文均不入响应 items")
    void noIdentityOrPiiInPayload() throws Exception {
        TicketTestKit.signInAs("d48u-wl5", "ADMIN");
        EquipmentTicketCandidate c = TicketTestKit.syntheticCandidate(9);
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(List.of()),
                TicketTestKit.providerOf(null), List.of(c));

        ToolExecutionResult q = h.query(Map.of("deviceIdentifier", "DEV-SYNTH-9"));
        ToolExecutionResult d = h.detail(Map.of("ticketRef", TicketTestKit.refFor("d48u-wl5", c)));

        String payload = json.writeValueAsString(q.items()) + json.writeValueAsString(d.items());
        for (String banned : List.of("userId", "tenantId", "deptId", "sessionId", "d48u-wl5",
                "T-D48", "DEPT-1")) {
            assertThat(payload).doesNotContain(banned);
        }
    }

    private static List<String> streamNames(JsonNode obj) {
        List<String> out = new java.util.ArrayList<>();
        obj.fieldNames().forEachRemaining(out::add);
        return out;
    }

    private static String textOf(JsonNode array) {
        StringBuilder sb = new StringBuilder();
        array.forEach(n -> sb.append(n.asText()).append('|'));
        return sb.toString();
    }
}
