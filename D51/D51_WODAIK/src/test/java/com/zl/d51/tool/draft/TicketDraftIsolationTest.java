package com.zl.d51.tool.draft;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d51.tool.ToolExecutionResult;
import com.zl.d51.tool.ToolReasonCode;
import com.zl.d51.tool.ToolStatus;
import com.zl.d51.tool.adapter.CreateTicketDraftToolAdapter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T5 隔离族（D51任务书 §6.5 与 §9.1 T5）。
 *
 * <p>本族守的是一条极易被忽视的闭环风险：写面新造的草稿行若被读面工具回读，
 * 「草稿待审批」就会被系统自己当成「真实工单存在」，形成自造事实。防线有两条，
 * 本族两条都测：① 代码面——既有六枚读面工具的实现零引用新表；② 契约面——
 * 草稿状态词汇与草稿标识不出现在任何读面声明里。</p>
 */
class TicketDraftIsolationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final List<String> READ_ONLY_TOOLS = List.of("search_fault_manual",
            "get_device_status", "query_ticket", "get_ticket_detail", "query_spare_part",
            "get_spare_part_stock");

    @TempDir
    Path tmp;

    private static Path mainSources() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++, dir = dir.getParent()) {
            Path candidate = dir.resolve("src").resolve("main").resolve("java");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("定位 src/main/java 失败");
    }

    private static Path catalogFile() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++, dir = dir.getParent()) {
            Path candidate = dir.resolve("src").resolve("main").resolve("resources")
                    .resolve("tool-catalog").resolve("tool-catalog.json");
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("定位 tool-catalog.json 失败");
    }

    @Test
    @DisplayName("T5-1 代码面隔离：新表仅被 draft 包引用，六枚读面工具实现零引用")
    void newTableIsReferencedOnlyByDraftPackage() throws IOException {
        List<String> hits = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(mainSources())) {
            for (Path p : walk.filter(x -> x.toString().endsWith(".java")).toList()) {
                String text = Files.readString(p);
                if (text.contains("two_ticket_draft") || text.contains("TwoTicketDraft")) {
                    hits.add(mainSources().relativize(p).toString().replace('\\', '/'));
                }
            }
        }
        assertThat(hits).as("引用新表的源文件清单（须全部落在 draft 包内）").isNotEmpty();
        // 允许名单：draft 包本体 + 写面适配器 + 装配点（后者只做 bean 接线，不含读面 SQL）
        List<String> allowedOutsideDraft = List.of(
                "com/zl/d51/tool/adapter/CreateTicketDraftToolAdapter.java",
                "com/zl/d51/tool/config/ToolAssemblyConfiguration.java");
        assertThat(hits).allSatisfy(h -> assertThat(allowedOutsideDraft.contains(h)
                || h.startsWith("com/zl/d51/tool/draft/")).as("新表引用越界于 " + h).isTrue());
        // 六枚读面工具的实现与端口零引用新表（§6.5 防线的代码侧证据）据）
        assertThat(hits).noneMatch(h -> h.startsWith("com/zl/d51/tool/port/")
                || (h.startsWith("com/zl/d51/tool/adapter/") && !h.endsWith("CreateTicketDraftToolAdapter.java")));
    }

    @Test
    @DisplayName("T5-2 契约面隔离：读面 allowedFields 不含草稿标识；写面行 forbiddenFields 显式封三键")
    void draftIdentifiersNeverDeclaredOnReadOnlySurface() throws IOException {
        JsonNode root = MAPPER.readTree(catalogFile().toFile());
        Set<String> forbidden = Set.of("draftId", "idempotencyKey", "idempotency_key",
                "faultWindowBucket", "PENDING_APPROVAL");
        for (JsonNode tool : root.path("tools")) {
            String name = tool.path("toolName").asText();
            if (READ_ONLY_TOOLS.contains(name)) {
                List<String> fields = new ArrayList<>();
                tool.path("allowedFields").forEach(x -> fields.add(x.asText()));
                assertThat(fields).as(name + " 的 allowedFields 禁含草稿标识/草稿状态").doesNotContainAnyElementsOf(forbidden);
                assertThat(tool.path("valueDomains").toString()).doesNotContain("PENDING_APPROVAL");
                assertThat(tool.path("dataAvailability").asText()).doesNotContain("DRAFT");
            }
        }
    }

    @Test
    @DisplayName("T5-3 调用面隔离：建草稿后 query_ticket 结果集不含该 draftId")
    void draftInvisibleToQueryTicket() throws IOException {
        String draftId = "DR-" + "7".repeat(32);
        Map<String, Object> ticket = new LinkedHashMap<>();
        ticket.put("deviceIdentifier", DraftTestKit.DEVICE);
        ticket.put("ticketRef", "TK-2026-0001");
        List<Object> ticketRows = List.of(Map.copyOf(ticket));

        DraftTestKit.CountingExecutor ticketStub = new DraftTestKit.CountingExecutor(() -> ticketRows, null);
        DraftTestKit.CountingExecutor draftStub = new DraftTestKit.CountingExecutor(
                DraftTestKit.draftItems(draftId), null);
        Map<String, DraftTestKit.Harness> ignored = Map.of();
        assertThat(ignored).isEmpty();

        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false,
                Map.of("query_ticket", ticketStub, DraftTestKit.TOOL, draftStub));
        DraftTestKit.signIn(DraftTestKit.admin(DraftTestKit.ACTOR));
        try {
            ToolExecutionResult created = harness.callDraft(DraftTestKit.validArgs());
            ToolExecutionResult queried = harness.call("query_ticket", Map.of("deviceIdentifier", DraftTestKit.DEVICE));

            assertThat(created.status()).isEqualTo(ToolStatus.OK);
            assertThat(queried.status()).isEqualTo(ToolStatus.OK);
            assertThat(queried.items()).hasSize(1);
            assertThat(MAPPER.valueToTree(queried.items()).toString())
                    .as("读面回读禁出现草稿标识（§6.5 自造闭环）").doesNotContain(draftId);
            assertThat(draftStub.calls()).isEqualTo(1);
            assertThat(ticketStub.calls()).isEqualTo(1);
        } finally {
            DraftTestKit.signOut();
        }
    }

    @Test
    @DisplayName("T5-4 台账面隔离：草稿行只进 create_ticket_draft 的台账行，不污染读面行")
    void ledgerRowsStaySeparated() throws IOException {
        String draftId = "DR-" + "8".repeat(32);
        List<Object> ticketRows = List.of(Map.of("ticketId", "TK-2026-0002", "status", "OPEN"));
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false,
                Map.of("query_ticket", new DraftTestKit.CountingExecutor(() -> ticketRows, null),
                        DraftTestKit.TOOL, new DraftTestKit.CountingExecutor(
                                DraftTestKit.draftItems(draftId), null)));
        DraftTestKit.signIn(DraftTestKit.admin(DraftTestKit.ACTOR));
        try {
            harness.callDraft(DraftTestKit.validArgs());
            harness.call("query_ticket", Map.of("deviceIdentifier", DraftTestKit.DEVICE));

            List<String> lines = harness.ledgerLines();
            assertThat(lines).hasSize(2);
            String draftLine = lines.stream().filter(l -> l.contains(DraftTestKit.TOOL))
                    .findFirst().orElseThrow();
            String ticketLine = lines.stream().filter(l -> l.contains("query_ticket"))
                    .findFirst().orElseThrow();

            assertThat(draftLine).contains("\"sideEffect\":\"DB_WRITE\"")
                    .contains("\"riskLevel\":\"R4_WRITE_SCOPED\"");
            assertThat(ticketLine).contains("\"sideEffect\":\"NONE\"");
            // 读面行的 targetRef 取自 ticketId 键表，禁被草稿通道串位
            assertThat(ticketLine).doesNotContain(draftId);
            DraftTestKit.assertLedgerStillTwentyOneKeys(draftLine);
            DraftTestKit.assertLedgerStillTwentyOneKeys(ticketLine);
        } finally {
            DraftTestKit.signOut();
        }
    }

    @Test
    @DisplayName("T5-5 状态词汇隔离：PENDING_APPROVAL 不出现在任何读面工具的取值域")
    void draftStatusVocabularyIsolated() throws IOException {
        JsonNode root = MAPPER.readTree(catalogFile().toFile());
        for (JsonNode tool : root.path("tools")) {
            String name = tool.path("toolName").asText();
            if (DraftTestKit.TOOL.equals(name)) {
                // 写面自身也不得把状态做成客户端可声明字段
                assertThat(tool.path("allowedFields").toString()).doesNotContain("status");
                continue;
            }
            assertThat(tool.toString()).as(name + " 禁出现草稿状态词汇").doesNotContain("PENDING_APPROVAL");
        }
    }

    @Test
    @DisplayName("T5-6 视图隔离：DraftView 七组件无正文，读面视图无 status 语义串用")
    void draftViewCarriesNoBody() throws IOException {
        String draftId = "DR-" + "9".repeat(32);
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false,
                Map.of(DraftTestKit.TOOL, new DraftTestKit.CountingExecutor(
                        DraftTestKit.draftItems(draftId), null)));
        DraftTestKit.signIn(DraftTestKit.user(DraftTestKit.ACTOR));
        try {
            ToolExecutionResult result = harness.callDraft(DraftTestKit.validArgs());
            Object item = result.items().get(0);
            assertThat(item).isInstanceOf(DraftTestKit.TaggedDraft.class);
            assertThat(item.toString()).doesNotContain(DraftTestKit.SUMMARY);
            // 生产视图类型同形状：组件集合恰七个且不含正文字段
            List<String> components = new ArrayList<>();
            for (var rc : CreateTicketDraftToolAdapter.DraftView.class.getRecordComponents()) {
                components.add(rc.getName());
            }
            assertThat(components).containsExactly("draftId", "status", "reused", "faultWindowBucket",
                    "deviceIdentifier", "faultCode", "sourceRef");
            assertThat(components).doesNotContain("symptomSummary", "category", "idempotencyKey");
        } finally {
            DraftTestKit.signOut();
        }
    }

    @Test
    @DisplayName("T5-7 拒绝路径不落库：被闸拒的调用不产生台账外副作用，读面计数仍为 0")
    void deniedCallTouchesNothing() throws IOException {
        List<Object> ticketRows = List.of(Map.of("ticketId", "TK-2026-0003", "status", "OPEN"));
        DraftTestKit.CountingExecutor ticketStub = new DraftTestKit.CountingExecutor(() -> ticketRows, null);
        DraftTestKit.CountingExecutor draftStub = new DraftTestKit.CountingExecutor(
                DraftTestKit.draftItems("DR-" + "1".repeat(32)), null);
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.writeProperties(false, List.of(DraftTestKit.TOOL)), false,
                Map.of("query_ticket", ticketStub, DraftTestKit.TOOL, draftStub));
        DraftTestKit.signIn(DraftTestKit.admin(DraftTestKit.ACTOR));
        try {
            ToolExecutionResult denied = harness.callDraft(DraftTestKit.validArgs());
            assertThat(denied.status()).isEqualTo(ToolStatus.DENIED);
            assertThat(denied.reasonCode()).isEqualTo(ToolReasonCode.TOOL_SIDE_EFFECT_FORBIDDEN);
            assertThat(draftStub.calls()).as("写面被闸拒时端口零调用").isZero();
            assertThat(ticketStub.calls()).as("写面调用禁牵连读面").isZero();
            assertThat(harness.ledgerLinesOf("query_ticket")).isZero();
            assertThat(harness.ledgerLinesOf(DraftTestKit.TOOL)).isEqualTo(1);
        } finally {
            DraftTestKit.signOut();
        }
    }
}
