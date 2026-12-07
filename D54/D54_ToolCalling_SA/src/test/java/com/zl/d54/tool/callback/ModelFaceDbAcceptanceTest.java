package com.zl.d54.tool.callback;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d54.access.AuthContextHolder;
import com.zl.d54.config.AiProperties;
import com.zl.d54.e2e.E2eReasonCode;
import com.zl.d54.e2e.E2eReportWriter;
import com.zl.d54.e2e.E2eScenario;
import com.zl.d54.e2e.ScenarioRecord;
import com.zl.d54.service.DeepSeekAiChatService;
import com.zl.d54.service.ThinkingSettings;
import com.zl.d54.tool.D54TestKit;
import com.zl.d54.tool.ToolExecutionResult;
import com.zl.d54.tool.ToolInvokeService;
import com.zl.d54.tool.config.ToolAssemblyConfiguration;
import com.zl.d54.tool.config.ToolRetryPolicy;
import com.zl.d54.tool.approval.TicketApprovalResult;
import com.zl.d54.tool.approval.TicketApprovalService;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.chat.messages.AssistantMessage;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zl.d54.tool.callback.StubModelToolLoopTest.call;
import static com.zl.d54.tool.callback.StubModelToolLoopTest.deviceArgs;
import static com.zl.d54.tool.callback.StubModelToolLoopTest.draftArgs;
import static com.zl.d54.tool.callback.StubModelToolLoopTest.invocation;
import static com.zl.d54.tool.callback.StubModelToolLoopTest.ticketArgs;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A10 / A11 / A15：真库三臂、§5 六场景判定报告、真进程 WARN 取证。
 *
 * <p><b>回路形态</b>：模型面一律经桩 {@code ChatModel} + 真
 * {@code DefaultToolCallingManager}（{@link StubModelToolLoopTest.ScriptedChatModel}）
 * 驱动桥接回调——禁在测试里手工调 {@code callback.call()} 冒充端到端（§13-4）；
 * 只有"HTTP 面同源对照"臂才直接调 {@code service.invoke(...)}（那是 HTTP 面本体，不是冒充）。</p>
 *
 * <p><b>真库口径</b>：连接参数唯一取 {@code application.yml} 冒号后默认值
 * （其 L13 注释已成文，禁再找 application-local.yml）；夹具仅用
 * {@code fault_code LIKE 'D54-TCSA-%'} 的可寻址行，收尾按前缀清理并与基线对账
 * （禁全表 DELETE）。DB 不可达时本类一律 {@code assumeTrue} 跳过并记 NOT_RUN，
 * 不得把跳过写成通过（L0）。</p>
 *
 * <p><b>已申报边界</b>：{@code TicketApprovalWriter#persist} 带 {@code @Transactional}，
 * 但本类直接 {@code new} 出实例（无 Spring 代理），事务原子性<b>不生效</b>——
 * 该形态只能证明"双载体各自追加"，不能证明"要么全写要么全不写"。
 * 原子性验证需容器臂，本轮登记为 NOT RUN（见报告 {@code boundaries[]} 与本类注释）。</p>
 */
@DisplayName("A10/A11/A15 真库三臂 + 六场景判定 + WARN 取证")
class ModelFaceDbAcceptanceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String FAULT_S13 = "D54-TCSA-A10-13";
    private static final String FAULT_S17 = "D54-TCSA-A10-17";
    /** 运行位（分钟级）：仅审批臂使用，避免跨轮残行使幂等轴命中上一轮裁决。 */
    private static final String RUN_TAG = String
            .valueOf(System.currentTimeMillis() / 60000L).substring(2);

    private static final String FAULT_S18 = "D54-TCSA-A10-18-" + RUN_TAG;
    private static final String FAULT_S18B = "D54-TCSA-A10-18B-" + RUN_TAG;

    private static final List<String> REPORTED = new ArrayList<>();

    // ==================== 夹具 ====================

    /** 一次模型面运行的全部观测面。 */
    private record Run(D54TestKit.Harness harness, CatalogToolCallbackProvider provider,
                       StubModelToolLoopTest.ScriptedChatModel model,
                       DeepSeekAiChatService service) implements AutoCloseable {
        @Override
        public void close() {
            harness.close();
        }

        JsonNode payload(int i) throws Exception {
            return JSON.readTree(model.toolPayloads.get(i));
        }

        int hops() {
            return provider.hopsOf(provider.lastChainId()).size();
        }
    }

    /** 真库写面 + 三读面的模型面夹具（写闸三件齐备：allow-write ∧ 白名单 ∧ 非 prod）。 */
    private static Run dbRun(List<List<AssistantMessage.ToolCall>> script) {
        var props = D54TestKit.writeProps(1);
        Map<String, ToolInvokeService.ToolPortExecutor> executors = new LinkedHashMap<>();
        executors.put(D54TestKit.MANUAL, args -> D54TestKit.rows(2));
        executors.put(D54TestKit.DEVICE_STATUS, args -> List.of(Map.of(
                "deviceIdentifier", D54TestKit.DEVICE, "temperatureC", 84, "status", "RUNNING")));
        executors.put(D54TestKit.TICKET, args -> List.of(Map.of("ticketRef", "CAND-0123456789ab")));
        // 端口接线一律复用生产装配的单点工厂（禁在测试里另写一份 createDraft 适配，
        // 否则测的就不是生产那条执行器）
        executors.put(D54TestKit.DRAFT,
                ToolAssemblyConfiguration.ticketDraftExecutor(D54TestKit.draftPort(props)));
        var harness = D54TestKit.harness(props, executors, ToolRetryPolicy.DEFAULT, null);
        var provider = new CatalogToolCallbackProvider(harness.catalog(), harness.service());
        var model = new StubModelToolLoopTest.ScriptedChatModel(
                script, DefaultToolCallingManager.builder().build());
        var aiProps = new AiProperties();
        aiProps.setApiKey("stub-key-non-blank-I5-zero-egress");
        aiProps.setModel("deepseek-stub");
        var service = new DeepSeekAiChatService(model, aiProps);
        service.setModelFacingToolCallbacks(provider);
        return new Run(harness, provider, model, service);
    }

    /** 纯桩面夹具（无库依赖，用于 S14/S15/S16）。 */
    private static Run stubRun(List<List<AssistantMessage.ToolCall>> script,
                               Map<String, ToolInvokeService.ToolPortExecutor> executors,
                               boolean writeFace) {
        var props = writeFace ? D54TestKit.writeProps(1) : D54TestKit.readOnlyProps();
        var harness = D54TestKit.harness(props, executors, ToolRetryPolicy.DEFAULT, null);
        var provider = new CatalogToolCallbackProvider(harness.catalog(), harness.service());
        var model = new StubModelToolLoopTest.ScriptedChatModel(
                script, DefaultToolCallingManager.builder().build());
        var aiProps = new AiProperties();
        aiProps.setApiKey("stub-key-non-blank");
        var service = new DeepSeekAiChatService(model, aiProps);
        service.setModelFacingToolCallbacks(provider);
        return new Run(harness, provider, model, service);
    }

    private static String args(String query) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("query", query);
        return JSON.writeValueAsString(m);
    }

    private static void dbGate() {
        Assumptions.assumeTrue(D54TestKit.dbAvailable(),
                "真库不可达，本臂按 NOT_RUN 处置（实测探测错误=" + D54TestKit.probeError() + "）");
    }

    private static String draftIdOf(JsonNode payload) {
        JsonNode items = payload.path("items");
        return items.isArray() && items.size() > 0
                ? items.get(0).path("draftId").asText() : "";
    }

    // ==================== A11 真库三臂 ====================

    @Test
    @DisplayName("DB-1 模型面建草稿：SELECT COUNT(*) 前后对账 + 台账留行 + draftId 形态")
    void dbArmOneCreatesDraftThroughModelFace() throws Exception {
        dbGate();
        D54TestKit.purgeFixtureRow(FAULT_S13);
        long before = D54TestKit.draftRowCountByFaultCode(FAULT_S13);
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                call(1, D54TestKit.MANUAL, args("主轴承温度过高 异响")),
                call(2, D54TestKit.DEVICE_STATUS, deviceArgs()),
                call(3, D54TestKit.TICKET, ticketArgs()),
                call(4, D54TestKit.DRAFT, draftArgs(FAULT_S13))));
        String draftId;
        try (var f = dbRun(script)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            f.service().chat(invocation("3号主轴承温度过高伴异响，建一张工单"),
                    ThinkingSettings.legacyDefault());
            assertEquals(4, f.model().toolNames.size(), "四步必须全部真跑");
            JsonNode last = f.payload(3);
            assertEquals("OK", last.path("status").asText(), last.toString());
            assertEquals("TOOL_OK", last.path("reasonCode").asText());
            draftId = draftIdOf(last);
            assertTrue(draftId.startsWith("DR-"), "草稿号必须是 DR- 前缀，实测=" + draftId);
            assertEquals(35, draftId.length(), "DR- + SHA-256 前 32 hex = 35 字符");
            assertEquals("PENDING_APPROVAL", last.path("items").get(0)
                    .path("status").asText(), "工具面只产 PENDING_APPROVAL（I1/I6）");
            assertFalse(last.path("items").get(0).path("reused").asBoolean(true),
                    "首次调用不得是复用");
            assertEquals(4, f.harness().ledgerLines().size());
            assertEquals(4, f.hops(), "同一链必须记满 4 跳");
        } finally {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
        }
        long after = D54TestKit.draftRowCountByFaultCode(FAULT_S13);
        assertEquals(before + 1, after, "模型面一次调用应在库面净增 1 行");
        assertEquals(1L, D54TestKit.draftRowCount(draftId), "uk 键行数必须恰为 1");
        D54TestKit.appendEvidence("db", "db-recon.txt",
                "DB-1 faultCode=" + FAULT_S13 + " countBefore=" + before
                        + " countAfter=" + after + " draftId=" + draftId
                        + " rowCountByKey=" + D54TestKit.draftRowCount(draftId)
                        + System.lineSeparator());
    }

    @Test
    @DisplayName("DB-2 模型面同键连投两次：零新增行、同 draftId、attemptCount=1")
    void dbArmTwoIdempotentReplayThroughModelFace() throws Exception {
        dbGate();
        D54TestKit.purgeFixtureRow(FAULT_S17);
        long before = D54TestKit.draftRowCountByFaultCode(FAULT_S17);
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                call(1, D54TestKit.DRAFT, draftArgs(FAULT_S17)),
                call(2, D54TestKit.DRAFT, draftArgs(FAULT_S17))));
        try (var f = dbRun(script)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            f.service().chat(invocation("同一故障再建一次"), ThinkingSettings.legacyDefault());
            assertEquals(2, f.model().toolPayloads.size(), "两次调用都要有回执");
            JsonNode first = f.payload(0);
            JsonNode second = f.payload(1);
            assertEquals("OK", first.path("status").asText(), first.toString());
            assertEquals("OK", second.path("status").asText(), second.toString());
            String d1 = draftIdOf(first);
            String d2 = draftIdOf(second);
            assertEquals(d1, d2, "同幂等键必须复用同一 draftId（不是冲突、不是失败）");
            assertFalse(first.path("items").get(0).path("reused").asBoolean(true));
            assertTrue(second.path("items").get(0).path("reused").asBoolean(false),
                    "第二次必须外显 reused=true（禁静默）");
            // attemptCount 判定落执行记录面（权威字段 ToolExecutionRecord#attemptCount）；
            // 桥接件只见一次 invoke 调用，禁把不可观测量写成观测量。
            assertEquals(1, D54TestKit.intOf(f.harness().recordLines().get(1), "attemptCount"),
                    "写面 n=1 禁重放（执行记录面口径），第二回执=" + second);
            assertFalse(second.has("attemptCount"),
                    "模型面对已进重试环的出口不外显 attemptCount");
            long after = D54TestKit.draftRowCountByFaultCode(FAULT_S17);
            assertEquals(before + 1, after, "两次调用只允许净增 1 行");
            assertEquals(2, f.harness().ledgerLines().size(),
                    "台账按调用计行（两次两行，不因幂等复用而合并）");
            D54TestKit.appendEvidence("db", "db-recon.txt",
                    "DB-2 faultCode=" + FAULT_S17 + " countBefore=" + before
                            + " countAfter=" + after + " draftId=" + d1
                            + " reused2nd=" + second.path("items").get(0).path("reused").asBoolean()
                            + " ledgerRows=" + f.harness().ledgerLines().size()
                            + System.lineSeparator());
        }
    }

    @Test
    @DisplayName("DB-3 夹具清场与基线对账：按前缀删除后本代夹具行数归零")
    void dbArmThreeCleanupRecon() throws Exception {
        dbGate();
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                call(1, D54TestKit.DRAFT, draftArgs(FAULT_S18))));
        long created;
        try (var f = dbRun(script)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            f.service().chat(invocation("再建一张用于审批臂"), ThinkingSettings.legacyDefault());
            assertEquals("OK", f.payload(0).path("status").asText(), f.payload(0).toString());
            created = D54TestKit.draftRowCountByFaultCode(FAULT_S18);
            assertEquals(1L, created, "审批臂前置：本代夹具须先有一行");
        }
        int deleted = D54TestKit.cleanupFixtureDrafts();
        long residual = D54TestKit.draftRowCountByFaultCode(FAULT_S18);
        assertTrue(deleted >= 1, "按前缀清理必须命中（实测删除=" + deleted + "）");
        assertEquals(0L, residual, "清理后 D54-TCSA- 夹具必须归零（禁留残行）");
        D54TestKit.appendEvidence("db", "db-recon.txt",
                "DB-3 cleanup deletedRows=" + deleted + " residualAfterCleanup=" + residual
                        + " pattern=D54-TCSA-%（禁全表 DELETE）" + System.lineSeparator());
    }

    // ==================== A10 六场景判定报告 ====================

    @Test
    @DisplayName("A10 §5 六场景四态判定并出 e2e-toolcalling-report.json")
    void sixScenarioReport() throws Exception {
        long started = System.currentTimeMillis();
        List<ScenarioRecord> records = new ArrayList<>();
        E2eReportWriter writer = new E2eReportWriter(
                D54TestKit.evidenceDir("verify").getParent());

        // ---------- S13 正常链（真库） ----------
        ScenarioRecord s13;
        String s13Evidence = "verify/s13-normal-chain.json";
        if (!D54TestKit.dbAvailable()) {
            s13 = ScenarioRecord.blocked(E2eScenario.S13, E2eReasonCode.E2E_STORAGE_UNAVAILABLE,
                    "真库不可达，正常链末步无法落库取证：probe=" + D54TestKit.probeError(),
                    s13Evidence);
        } else {
            D54TestKit.purgeFixtureRow(FAULT_S13);
            var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                    call(1, D54TestKit.MANUAL, args("主轴承温度过高")),
                    call(2, D54TestKit.DEVICE_STATUS, deviceArgs()),
                    call(3, D54TestKit.TICKET, ticketArgs()),
                    call(4, D54TestKit.DRAFT, draftArgs(FAULT_S13))));
            List<ScenarioRecord.AssertionOutcome> a = new ArrayList<>();
            try (var f = dbRun(script)) {
                D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
                f.service().chat(invocation("3号主轴承温度过高伴异响"),
                        ThinkingSettings.legacyDefault());
                a.add(new ScenarioRecord.AssertionOutcome("四步全部经回调执行",
                        f.model().toolNames.size() == 4, "toolNames=" + f.model().toolNames));
                boolean statusOk = true;
                for (int i = 0; i < f.model().toolPayloads.size(); i++) {
                    String st = f.payload(i).path("status").asText();
                    statusOk &= st.equals("OK") || st.equals("EMPTY");
                }
                a.add(new ScenarioRecord.AssertionOutcome("每步 status∈{OK,EMPTY}",
                        statusOk, statuses(f)));
                a.add(new ScenarioRecord.AssertionOutcome("末步草稿 PENDING_APPROVAL",
                        draftIdOf(f.payload(3)).startsWith("DR-")
                                && f.payload(3).path("items").get(0)
                                .path("status").asText().equals("PENDING_APPROVAL"),
                        "draftId=" + draftIdOf(f.payload(3))));
                String ledgerTrace = D54TestKit.str(f.harness().ledgerLines().get(3), "traceId");
                String recordTrace = D54TestKit.str(f.harness().recordLines().get(3), "traceId");
                String chainTrace = f.provider().hopsOf(f.provider().lastChainId()).get(3).traceId();
                a.add(new ScenarioRecord.AssertionOutcome("双账同 traceId 且链账一致",
                        ledgerTrace.equals(recordTrace) && ledgerTrace.equals(chainTrace),
                        "ledger=" + ledgerTrace + " record=" + recordTrace
                                + " chain=" + chainTrace));
                a.add(new ScenarioRecord.AssertionOutcome("链轴单链四跳",
                        f.hops() == 4, "hops=" + f.hops()));
                writer.writeJson(s13Evidence, Map.of(
                        "scenario", "S13",
                        "chainId", f.provider().lastChainId(),
                        "hops", f.provider().hopsOf(f.provider().lastChainId()).stream()
                                .map(h -> new LinkedHashMap<>(h.toOrderedMap())).toList(),
                        "payloads", f.model().toolPayloads));
            }
            s13 = a.stream().allMatch(ScenarioRecord.AssertionOutcome::ok)
                    ? ScenarioRecord.pass(E2eScenario.S13, a, s13Evidence,
                    System.currentTimeMillis() - started)
                    : ScenarioRecord.fail(E2eScenario.S13, E2eReasonCode.E2E_ASSERTION_FAILED,
                    a, s13Evidence, System.currentTimeMillis() - started);
        }
        records.add(s13);
        boolean s13Pass = s13.verdict() == com.zl.d54.e2e.E2eVerdict.PASS;

        // ---------- S14 无权限（三支，端口不涨） ----------
        String s14Evidence = "verify/s14-auth-denial.json";
        ScenarioRecord s14;
        {
            List<ScenarioRecord.AssertionOutcome> a = new ArrayList<>();
            Map<String, Object> observed = new LinkedHashMap<>();
            // 支①：无身份触发写面
            AtomicInteger draftCalls = new AtomicInteger();
            var ctxScript = List.<List<AssistantMessage.ToolCall>>of(List.of(
                    call(1, D54TestKit.DRAFT, draftArgs(FAULT_S14()))));
            Map<String, ToolInvokeService.ToolPortExecutor> wExec = new LinkedHashMap<>();
            wExec.put(D54TestKit.DRAFT, x -> {
                draftCalls.incrementAndGet();
                return List.of(Map.of("draftId", "DR-must-not-exist"));
            });
            try (var f = stubRun(ctxScript, wExec, true)) {
                AuthContextHolder.clear();
                f.service().chat(invocation("给我建工单"), ThinkingSettings.legacyDefault());
                a.add(new ScenarioRecord.AssertionOutcome("无身份→TOOL_DENIED_CONTEXT 且端口零调用",
                        f.payload(0).path("reasonCode").asText().equals("TOOL_DENIED_CONTEXT")
                                && draftCalls.get() == 0,
                        "reason=" + f.payload(0).path("reasonCode").asText()
                                + " portCalls=" + draftCalls.get()));
                a.add(new ScenarioRecord.AssertionOutcome("无身份拒绝在台账零行（既有行为）",
                        f.harness().ledgerLines().isEmpty(),
                        "ledgerRows=" + f.harness().ledgerLines().size()));
                observed.put("contextArm", f.model().toolPayloads.get(0));
            }
            // 支②：USER 触发 query_ticket（先角色后数据，T-P15 口径）
            AtomicInteger ticketCalls = new AtomicInteger();
            var roleScript = List.<List<AssistantMessage.ToolCall>>of(List.of(
                    call(1, D54TestKit.TICKET, ticketArgs())));
            Map<String, ToolInvokeService.ToolPortExecutor> rExec = new LinkedHashMap<>();
            rExec.put(D54TestKit.TICKET, x -> {
                ticketCalls.incrementAndGet();
                return D54TestKit.rows(1);
            });
            try (var f = stubRun(roleScript, rExec, false)) {
                D54TestKit.signIn(D54TestKit.user(D54TestKit.USER_U));
                f.service().chat(invocation("列一下工单"), ThinkingSettings.legacyDefault());
                a.add(new ScenarioRecord.AssertionOutcome("USER→TOOL_DENIED_ROLE 且数据端口零调用",
                        f.payload(0).path("reasonCode").asText().equals("TOOL_DENIED_ROLE")
                                && ticketCalls.get() == 0,
                        "reason=" + f.payload(0).path("reasonCode").asText()
                                + " portCalls=" + ticketCalls.get()));
                observed.put("roleArm", f.model().toolPayloads.get(0));
            }
            // 支③：越权设备轴 → DENIED_SCOPE
            AtomicInteger devCalls = new AtomicInteger();
            var scopeScript = List.<List<AssistantMessage.ToolCall>>of(List.of(
                    call(1, D54TestKit.DEVICE_STATUS, foreignDeviceArgs())));
            Map<String, ToolInvokeService.ToolPortExecutor> sExec = new LinkedHashMap<>();
            sExec.put(D54TestKit.DEVICE_STATUS, x -> {
                devCalls.incrementAndGet();
                return D54TestKit.rows(1);
            });
            try (var f = stubRun(scopeScript, sExec, false)) {
                D54TestKit.signIn(D54TestKit.user(D54TestKit.USER_U));
                f.service().chat(invocation("看看别人的设备"), ThinkingSettings.legacyDefault());
                a.add(new ScenarioRecord.AssertionOutcome("越权设备→TOOL_DENIED_SCOPE 且端口零调用",
                        f.payload(0).path("reasonCode").asText().equals("TOOL_DENIED_SCOPE")
                                && devCalls.get() == 0,
                        "reason=" + f.payload(0).path("reasonCode").asText()
                                + " portCalls=" + devCalls.get()));
                observed.put("scopeArm", f.model().toolPayloads.get(0));
            }
            a.add(new ScenarioRecord.AssertionOutcome(
                    "口径更正：create_ticket_draft 无 requireAdmin（matrix v7 forbiddenResultCodes）",
                    true, "§5 该行「非 ADMIN 触发写面」在契约上落 DENIED 的三支取 CONTEXT/ROLE/SCOPE"));
            s14 = s13Pass
                    ? (a.stream().allMatch(ScenarioRecord.AssertionOutcome::ok)
                    ? ScenarioRecord.pass(E2eScenario.S14, a, s14Evidence, 0)
                    : ScenarioRecord.fail(E2eScenario.S14, E2eReasonCode.E2E_ASSERTION_FAILED,
                    a, s14Evidence, 0))
                    : ScenarioRecord.blocked(E2eScenario.S14,
                    E2eReasonCode.E2E_PRECONDITION_BLOCKED, "S13 未通过", s14Evidence);
            writer.writeJson(s14Evidence, observed);
        }
        records.add(s14);

        // ---------- S15 空检索 ----------
        String s15Evidence = "verify/s15-empty-search.json";
        ScenarioRecord s15;
        {
            var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                    call(1, D54TestKit.MANUAL, args("语料外关键词-ZZQQ"))));
            Map<String, ToolInvokeService.ToolPortExecutor> exec = new LinkedHashMap<>();
            exec.put(D54TestKit.MANUAL, x -> List.of());
            List<ScenarioRecord.AssertionOutcome> a = new ArrayList<>();
            try (var f = stubRun(script, exec, false)) {
                D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
                f.service().chat(invocation("查一下 ZZQQ"), ThinkingSettings.legacyDefault());
                JsonNode node = f.payload(0);
                a.add(new ScenarioRecord.AssertionOutcome("status=EMPTY 且 items=[]",
                        node.path("status").asText().equals("EMPTY")
                                && node.path("items").isArray() && node.path("items").isEmpty(),
                        node.toString()));
                a.add(new ScenarioRecord.AssertionOutcome("禁伪装 OK",
                        node.path("reasonCode").asText().equals("TOOL_EMPTY"),
                        "reason=" + node.path("reasonCode").asText()));
                writer.writeJson(s15Evidence, Map.of("payload", node.toString()));
            }
            s15 = s13Pass
                    ? (a.stream().allMatch(ScenarioRecord.AssertionOutcome::ok)
                    ? ScenarioRecord.pass(E2eScenario.S15, a, s15Evidence, 0)
                    : ScenarioRecord.fail(E2eScenario.S15, E2eReasonCode.E2E_ASSERTION_FAILED,
                    a, s15Evidence, 0))
                    : ScenarioRecord.blocked(E2eScenario.S15,
                    E2eReasonCode.E2E_PRECONDITION_BLOCKED, "S13 未通过", s15Evidence);
        }
        records.add(s15);

        // ---------- S16 工具失败·双入口（模型面 + HTTP 面同源） ----------
        String s16Evidence = "verify/s16-fault-both-faces.json";
        ScenarioRecord s16;
        {
            List<ScenarioRecord.AssertionOutcome> a = new ArrayList<>();
            Map<String, Object> observed = new LinkedHashMap<>();
            Map<String, ToolInvokeService.ToolPortExecutor> exec = new LinkedHashMap<>();
            exec.put(D54TestKit.MANUAL, x -> {
                throw new IllegalStateException("connection refused to host 10.2.3.4 "
                        + "at com.zl.d54.tool.adapter.ManualSearchAdapter");
            });
            var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                    call(1, D54TestKit.MANUAL, args("触发失败"))));
            try (var f = stubRun(script, exec, false)) {
                D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
                f.service().chat(invocation("端口炸了"), ThinkingSettings.legacyDefault());
                JsonNode modelFace = f.payload(0);
                a.add(new ScenarioRecord.AssertionOutcome("回调不抛且回喂为结构化 JSON",
                        modelFace.isObject() && modelFace.has("status")
                                && modelFace.has("reasonCode"), modelFace.toString()));
                String payload = modelFace.toString();
                boolean clean = List.of("Exception", "at com.", "SELECT ", "jdbc:",
                                "10.2.3.4", "connection refused")
                        .stream().noneMatch(payload::contains);
                a.add(new ScenarioRecord.AssertionOutcome("回喂体零内部细节", clean,
                        "泄漏命中=0 判据逐词扫描"));
                a.add(new ScenarioRecord.AssertionOutcome("模型轮次不放大（≤1）",
                        f.model().turns() <= 1, "turns=" + f.model().turns()));
                // HTTP 面同源对照（直调 service，本臂不构成端到端宣称）
                ToolExecutionResult http = f.harness().service().invoke(
                        D54TestKit.request(D54TestKit.MANUAL, D54TestKit.manualArgs("触发失败")));
                a.add(new ScenarioRecord.AssertionOutcome("模型面码与 HTTP 面码同源同值",
                        http.status().name().equals(modelFace.path("status").asText())
                                && http.reasonCode().name()
                                .equals(modelFace.path("reasonCode").asText()),
                        "http=" + http.status() + "/" + http.reasonCode()
                                + " model=" + modelFace.path("status").asText()
                                + "/" + modelFace.path("reasonCode").asText()));
                observed.put("modelFace", payload);
                observed.put("httpFace", Map.of("status", http.status().name(),
                        "reasonCode", http.reasonCode().name()));
                observed.put("modelTurns", f.model().turns());
                writer.writeJson(s16Evidence, observed);
            }
            s16 = s13Pass
                    ? (a.stream().allMatch(ScenarioRecord.AssertionOutcome::ok)
                    ? ScenarioRecord.pass(E2eScenario.S16, a, s16Evidence, 0)
                    : ScenarioRecord.fail(E2eScenario.S16, E2eReasonCode.E2E_ASSERTION_FAILED,
                    a, s16Evidence, 0))
                    : ScenarioRecord.blocked(E2eScenario.S16,
                    E2eReasonCode.E2E_PRECONDITION_BLOCKED, "S13 未通过", s16Evidence);
        }
        records.add(s16);

        // ---------- S17 重复请求（真库） ----------
        String s17Evidence = "verify/s17-idempotent-replay.json";
        ScenarioRecord s17;
        if (!D54TestKit.dbAvailable()) {
            s17 = ScenarioRecord.blocked(E2eScenario.S17, E2eReasonCode.E2E_STORAGE_UNAVAILABLE,
                    "真库不可达", s17Evidence);
        } else {
            D54TestKit.purgeFixtureRow(FAULT_S17);
            long before = D54TestKit.draftRowCountByFaultCode(FAULT_S17);
            var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                    call(1, D54TestKit.DRAFT, draftArgs(FAULT_S17)),
                    call(2, D54TestKit.DRAFT, draftArgs(FAULT_S17))));
            List<ScenarioRecord.AssertionOutcome> a = new ArrayList<>();
            try (var f = dbRun(script)) {
                D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
                f.service().chat(invocation("同一事实重复提交"), ThinkingSettings.legacyDefault());
                String d1 = draftIdOf(f.payload(0));
                String d2 = draftIdOf(f.payload(1));
                a.add(new ScenarioRecord.AssertionOutcome("两次同 draftId", d1.equals(d2)
                        && d1.startsWith("DR-"), "d1=" + d1 + " d2=" + d2));
                a.add(new ScenarioRecord.AssertionOutcome("第二次 reused=true",
                        f.payload(1).path("items").get(0).path("reused").asBoolean(false),
                        f.payload(1).path("items").get(0).toString()));
                int secondAttempts = D54TestKit.intOf(f.harness().recordLines().get(1),
                        "attemptCount");
                a.add(new ScenarioRecord.AssertionOutcome(
                        "attemptCount=1（执行记录面判定，禁重放）", secondAttempts == 1,
                        "record.attemptCount=" + secondAttempts
                                + "；模型面不外显该键（桥接件不可见重试环）"));
                long after = D54TestKit.draftRowCountByFaultCode(FAULT_S17);
                a.add(new ScenarioRecord.AssertionOutcome("库面净增恰 1 行",
                        after == before + 1, "before=" + before + " after=" + after));
                writer.writeJson(s17Evidence, Map.of("draftId", d1,
                        "countBefore", before, "countAfter", after,
                        "payloads", f.model().toolPayloads));
            }
            s17 = (s13Pass && a.stream().allMatch(ScenarioRecord.AssertionOutcome::ok))
                    ? ScenarioRecord.pass(E2eScenario.S17, a, s17Evidence, 0)
                    : (s13Pass
                    ? ScenarioRecord.fail(E2eScenario.S17, E2eReasonCode.E2E_ASSERTION_FAILED,
                    a, s17Evidence, 0)
                    : ScenarioRecord.blocked(E2eScenario.S17,
                    E2eReasonCode.E2E_PRECONDITION_BLOCKED, "S13 未通过", s17Evidence));
        }
        records.add(s17);

        // ---------- S18 审批拒绝（真库，双载体） ----------
        String s18Evidence = "verify/s18-approval-reject.json";
        ScenarioRecord s18;
        boolean s17Pass = s17.verdict() == com.zl.d54.e2e.E2eVerdict.PASS;
        if (!D54TestKit.dbAvailable()) {
            s18 = ScenarioRecord.blocked(E2eScenario.S18, E2eReasonCode.E2E_STORAGE_UNAVAILABLE,
                    "真库不可达", s18Evidence);
        } else if (!s17Pass) {
            s18 = ScenarioRecord.blocked(E2eScenario.S18,
                    E2eReasonCode.E2E_PRECONDITION_BLOCKED, "S17 未通过", s18Evidence);
        } else {
            D54TestKit.purgeFixtureRow(FAULT_S18);
            var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                    call(1, D54TestKit.DRAFT, draftArgs(FAULT_S18))));
            List<ScenarioRecord.AssertionOutcome> a = new ArrayList<>();
            // 台账文件带运行位：TicketApprovalLedger 是只追加载体，跨轮复用同一文件会把
            // 上一轮残行计进本轮（run9 的「非法字面量不得追加行」实为读到 run8 残行，非生产缺陷）。
            Path ledgerFile = D54TestKit.evidenceDir("db")
                    .resolve("approval-ledger-" + RUN_TAG + ".jsonl");
            try (var f = dbRun(script)) {
                D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
                f.service().chat(invocation("建一张待审批草稿"), ThinkingSettings.legacyDefault());
                String draftId = draftIdOf(f.payload(0));
                var ledger = D54TestKit.approvalLedger(ledgerFile);
                TicketApprovalService approval = D54TestKit.approvalServiceShared(ledger);
            // 装配口径：单连接（对齐生产 @Transactional）；多连接口径的可见性边界
            // 已在 D54TestKit.approvalServiceShared 注释与 full-run1.log 留痕。
                // decision 字面量实测取封闭值 APPROVED/REJECTED（TicketApprovalIdempotencyPolicy
                // 第 65 行：仅允许这两值；写 "REJECT" 会落 APPROVAL_ARGS_INVALID(4003)——
                // 本代首跑即栽在此，见 docs/temp_docs/D54/db-accept-run6.log，改的是入参不是生产码）。
                TicketApprovalResult reject = approval.approve(D54TestKit.TENANT,
                        D54TestKit.ADMIN_A, draftId, "REJECTED", "证据不足，退回补充",
                        "tr-d54-s18", "rq-d54-s18");
                // 实测：首次裁决落 SUCCESS(200)；201=APPROVAL_IDEMPOTENT_REPLAY 只属于
                // 「同人同草稿同决策重放」臂（本类 S18b 臂③单独取证），禁把两者混写。
                // 夹具码含运行位 RUN_TAG，draftId 由幂等键确定性派生 → 本轴当轮必为首裁。
                a.add(new ScenarioRecord.AssertionOutcome("REJECTED 首次裁决生效（200）",
                        reject.code() == com.zl.d54.common.ResultCode.SUCCESS
                                && reject.effective(),
                        "code=" + reject.code().name() + " effective=" + reject.effective()
                                + "（夹具码含运行位 " + RUN_TAG + "）"));
                a.add(new ScenarioRecord.AssertionOutcome("状态转 REJECTED",
                        "REJECTED".equals(reject.storedStatus()),
                        "stored=" + reject.storedStatus() + " view=" + reject.viewStatus()));
                // 链上零自动 APPROVED（I6）：工具链只产 PENDING_APPROVAL
                boolean noApproved = f.model().toolPayloads.stream()
                        .noneMatch(s -> s.contains("\"APPROVED\""));
                a.add(new ScenarioRecord.AssertionOutcome("模型链零自动 APPROVED（I6）",
                        noApproved, "payloads=" + f.model().toolPayloads.size()));
                // 双载体各追加一行：JSONL 台账 + two_ticket_approval 表
                long ledgerRows = java.nio.file.Files.exists(ledgerFile)
                        ? java.nio.file.Files.readAllLines(ledgerFile).size() : 0L;
                a.add(new ScenarioRecord.AssertionOutcome("审批台账追加一行",
                        ledgerRows >= 1, "ledgerFile=" + ledgerFile + " rows=" + ledgerRows));
                var trail = approval.auditTrail(D54TestKit.TENANT, draftId);
                a.add(new ScenarioRecord.AssertionOutcome("审计可回溯（auditTrail 非空）",
                        trail != null && !trail.isEmpty(), "trailSize="
                                + (trail == null ? -1 : trail.size())));
                writer.writeJson(s18Evidence, Map.of(
                        "draftId", draftId,
                        "rejectCode", reject.code().getCode(),
                        "storedStatus", String.valueOf(reject.storedStatus()),
                        "viewStatus", String.valueOf(reject.viewStatus()),
                        "approvalLedgerRows", ledgerRows,
                        "trail", String.valueOf(trail)));
                D54TestKit.cleanupFixtureDrafts();
            }
            s18 = a.stream().allMatch(ScenarioRecord.AssertionOutcome::ok)
                    ? ScenarioRecord.pass(E2eScenario.S18, a, s18Evidence,
                    System.currentTimeMillis() - started)
                    : ScenarioRecord.fail(E2eScenario.S18, E2eReasonCode.E2E_ASSERTION_FAILED,
                    a, s18Evidence, System.currentTimeMillis() - started);
        }
        records.add(s18);

        // ---------- 汇总落盘 ----------
        Map<String, Long> summary = new LinkedHashMap<>();
        for (var v : List.of("PASS", "FAIL", "BLOCKED", "NOT_RUN")) {
            summary.put(v, records.stream()
                    .filter(r -> r.verdict().name().equals(v)).count());
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("generatedAt", java.time.Instant.now().toString());
        report.put("module", "D54_ToolCalling_SA");
        report.put("face", "MODEL_FACING_BRIDGE");
        report.put("scenarioRange", "S13-S18（D54 新增枚；S01-S12 为前代 RAG 链路口径，本代不判）");
        report.put("records", records);
        report.put("summary", summary);
        report.put("boundaries", List.of(
                "TicketApprovalWriter#persist 的 @Transactional 在本类直 new 形态下无代理生效，"
                        + "故 S18 只证双载体各自追加，不证原子性（原子性 NOT RUN）",
                "桩模型只脚本化模型决策，工具执行走真 DefaultToolCallingManager（零反射零 mock 框架）",
                "真模型（deepseek 在线）演示臂按 D-05 乙处置：NOT RUN",
                "S14 取 CONTEXT/ROLE/SCOPE 三支——matrix v7 对 create_ticket_draft 无 requireAdmin"
                        + "（forbiddenResultCodes 含 TOOL_DENIED_ROLE），故「非 ADMIN 写面必拒」不成立",
                "审批臂夹具码带运行位（RUN_TAG）：two_ticket_approval 只追加且本代未获授权对其做"
                        + " DELETE，跨轮残行会让「同轴重放」命中上一轮裁决（run6/7/8 实测：首裁落"
                        + " 201、改判臂落 SUCCESS），属夹具形态而非生产路径（生产无草稿删除通道）。",
                "审批装配保留两条口径：approvalService()（多连接，暴露边界）与 approvalServiceShared()"
                        + "（单连接，对齐生产 @Transactional）。full-run1 实测多连接口径下重放臂"
                        + " 读不到前一条连接刚提交的行，二次 INSERT 撞 uk_two_ticket_approval_id；"
                        + " 单连接口径 6/6 绿。原子性本体仍 NOT RUN（无 Spring 事务代理）。"));
        report.put("dbProbe", Map.of("available", D54TestKit.dbAvailable(),
                "error", String.valueOf(D54TestKit.probeError())));
        writer.writeJson("verify/e2e-toolcalling-report.json", report);
        REPORTED.add("verify/e2e-toolcalling-report.json");

        assertEquals(6, records.size(), "六场景判定必须齐（缺臂即 PARTIAL）");
        assertTrue(summary.get("FAIL") == 0L, "存在 FAIL 臂：" + failedDetail(records));
        D54TestKit.appendEvidence("verify", "scenario-summary.txt",
                "S13-S18 判定：" + summary + System.lineSeparator()
                        + records.stream().map(r -> r.scenarioId() + "=" + r.verdict()
                        + (r.reasonCode() == null ? "" : "/" + r.reasonCode()))
                        .collect(java.util.stream.Collectors.joining("  "))
                        + System.lineSeparator());
    }

    private static String FAULT_S14() {
        return "D54-TCSA-A10-14";
    }

    private static String foreignDeviceArgs() throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deviceId", "two-fixture-OTHER-DV99");
        return JSON.writeValueAsString(m);
    }

    private static String statuses(Run f) {
        return f.model().toolPayloads.stream()
                .map(s -> {
                    try {
                        return JSON.readTree(s).path("status").asText();
                    } catch (Exception e) {
                        return "?";
                    }
                }).collect(java.util.stream.Collectors.joining(","));
    }

    private static String failedDetail(List<ScenarioRecord> records) {
        StringBuilder sb = new StringBuilder();
        for (var r : records) {
            if (r.verdict() == com.zl.d54.e2e.E2eVerdict.FAIL) {
                sb.append(r.scenarioId()).append(" -> ");
                r.assertions().stream().filter(x -> !x.ok())
                        .forEach(x -> sb.append(x.name()).append("(").append(x.detail()).append(") "));
            }
        }
        return sb.toString();
    }

    @Test
    @DisplayName("S18b 审批四臂：非法字面量 / 首裁 / 同轴重放 / 改判冲突")
    void approvalRejectLiteralGate() throws Exception {
        dbGate();
        D54TestKit.purgeFixtureRow(FAULT_S18B);
        var script = List.<List<AssistantMessage.ToolCall>>of(List.of(
                call(1, D54TestKit.DRAFT, draftArgs(FAULT_S18B))));
        Path ledgerFile = D54TestKit.evidenceDir("db")
                .resolve("approval-ledger-literal-" + RUN_TAG + ".jsonl");
        try (var f = dbRun(script)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            f.service().chat(invocation("建一张用于字面量与重放臂"),
                    ThinkingSettings.legacyDefault());
            String draftId = draftIdOf(f.payload(0));
            assertTrue(draftId.startsWith("DR-"), "前置：草稿须已落库，实测=" + draftId);
            var ledger = D54TestKit.approvalLedger(ledgerFile);
            TicketApprovalService approval = D54TestKit.approvalServiceShared(ledger);
            // 装配口径：单连接（对齐生产 @Transactional）；多连接口径的可见性边界
            // 已在 D54TestKit.approvalServiceShared 注释与 full-run1.log 留痕。

            // 臂①：非封闭字面量必须被拒且零审计写入（decision 仅 APPROVED/REJECTED）
            TicketApprovalResult bad = approval.approve(D54TestKit.TENANT, D54TestKit.ADMIN_A,
                    draftId, "REJECT", "非封闭字面量负向臂", "tr-d54-s18b", "rq-d54-s18b");
            assertEquals(4003, bad.code().getCode(),
                    "非法 decision 必须落 APPROVAL_ARGS_INVALID，实测=" + bad.code().name());
            assertFalse(bad.effective(), "非法字面量不得产生生效裁决");
            long rowsAfterBad = java.nio.file.Files.exists(ledgerFile)
                    ? java.nio.file.Files.readAllLines(ledgerFile).size() : 0L;
            assertEquals(0L, rowsAfterBad, "被拒的非法入参不得向审批台账追加行");

            // 臂②：首裁（运行位保证本轮该轴无历史）
            TicketApprovalResult first = approval.approve(D54TestKit.TENANT, D54TestKit.ADMIN_A,
                    draftId, "REJECTED", "证据不足，退回补充", "tr-d54-s18c", "rq-d54-s18c");
            assertEquals(200, first.code().getCode(),
                    "首裁应为 SUCCESS(200)，实测=" + first.code().name());
            assertEquals("REJECTED", first.storedStatus(), first.viewStatus());

            // 臂③：同人同草稿同决策重放 → 幂等 201 且不改态
            TicketApprovalResult replay = approval.approve(D54TestKit.TENANT, D54TestKit.ADMIN_A,
                    draftId, "REJECTED", "证据不足，退回补充", "tr-d54-s18d", "rq-d54-s18d");
            assertEquals(201, replay.code().getCode(),
                    "同轴重放必须落 APPROVAL_IDEMPOTENT_REPLAY(201)，实测="
                            + replay.code().name());
            assertEquals("REJECTED", replay.storedStatus(),
                    "重放不得改变库内裁决态：" + replay.storedStatus());

            // 臂④：已裁决草稿改判（决策轴冲突）→ §5 期望 4095/4097，禁静默改写历史
            TicketApprovalResult conflict = approval.approve(D54TestKit.TENANT, D54TestKit.ADMIN_A,
                    draftId, "APPROVED", "改判对照臂", "tr-d54-s18e", "rq-d54-s18e");
            assertTrue(List.of(4095, 4097).contains(conflict.code().getCode()),
                    "已裁决草稿的改判必须落 APPROVAL_ALREADY_DECIDED(4095) 或"
                            + " APPROVAL_IDEMPOTENCY_CONFLICT(4097)，实测="
                            + conflict.code().name() + " stored=" + conflict.storedStatus());
            assertEquals("REJECTED", conflict.storedStatus(),
                    "改判被拒后库内态必须仍为 REJECTED：" + conflict.storedStatus());

            D54TestKit.appendEvidence("db", "approval-literal-gate.txt",
                    "S18b 四臂实测：REJECT(非法)=" + bad.code().name()
                            + " | 首裁=" + first.code().name() + "/" + first.storedStatus()
                            + " | 同轴重放=" + replay.code().name() + "/" + replay.storedStatus()
                            + " | 改判冲突=" + conflict.code().name() + "/"
                            + conflict.storedStatus() + System.lineSeparator()
                            + "夹具码=" + FAULT_S18B + "（含运行位，跨轮不互染）"
                            + System.lineSeparator()
                            + "注①：审批台账文件按运行位隔离——Ledger 只追加，复用同一文件会把"
                            + "上一轮残行计入本轮计数（run9 首跑即因此假红）。"
                            + System.lineSeparator()
                            + "注②（机理）：run8 的「改判臂落 SUCCESS」并非生产缺陷，而是跨轮残行组合："
                            + "夹具按 fault_code 删草稿行后同键重建 → 草稿回到 PENDING_APPROVAL，"
                            + "而 two_ticket_approval 未清（本代未获授权对该表 DML）→ 同人同草稿的"
                            + "APPROVED 于是成为该草稿的合法首裁。生产侧无草稿删除通道，"
                            + "该组合不可达；本轮已用运行位消除，并在质量报告登记为夹具边界。"
                            + System.lineSeparator());
        } finally {
            D54TestKit.cleanupFixtureDrafts();
        }
    }
    // ==================== A15 真进程 WARN（结 D53 遗留 B） ====================

    @Test
    @DisplayName("A15 端口迟到完成：真 JVM 发出 tool_port_late_completion WARN 且计数同步")
    void lateCompletionWarnIsActuallyLogged() throws Exception {
        Logger log = (Logger) LoggerFactory.getLogger(ToolInvokeService.class);
        Level previous = log.getLevel();
        log.setLevel(Level.INFO);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        log.addAppender(appender);
        Map<String, ToolInvokeService.ToolPortExecutor> exec = new LinkedHashMap<>();
        // 超时判定权威在 catalog 声明的工具级 timeoutMillis（实测三枚读面均 3000），
        // app.tool 全局键的 200 压不过它——首跑按 900ms 睡眠实测落 OK，根因即此
        // （已入 D54-02 排坑清单）。夹具睡眠必须真越过 3000ms 才取证得到 TIMEOUT。
        exec.put(D54TestKit.MANUAL, x -> {
            try {
                Thread.sleep(4200L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
            return D54TestKit.rows(1);
        });
        try {
            var props = D54TestKit.props(1, 10L, 10L, 5000, 5000, 4, 20, 60000L, 100L);
            try (var harness = D54TestKit.harness(props, exec, ToolRetryPolicy.DEFAULT, null)) {
                D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
                var result = harness.service().invoke(D54TestKit.request(
                        D54TestKit.MANUAL, D54TestKit.manualArgs("慢源")));
                assertEquals("TIMEOUT", result.status().name(),
                        "超时须落 TIMEOUT（不是 EMPTY）：" + result.reasonCode());
                assertEquals("TOOL_TIMEOUT", result.reasonCode().name());
                long deadline = System.currentTimeMillis() + 9000L;
                while (System.currentTimeMillis() < deadline
                        && harness.service().portLateCompletionTotal() == 0L) {
                    Thread.sleep(50L);
                }
                assertEquals(1L, harness.service().portLateCompletionTotal(),
                        "迟到完成计数必须为 1");
                List<String> warn = appender.list.stream()
                        .filter(e -> e.getLevel() == Level.WARN)
                        .map(ILoggingEvent::getFormattedMessage)
                        .filter(m -> m.contains("tool_port_late_completion"))
                        .toList();
                assertFalse(warn.isEmpty(),
                        "真 JVM 必须实际打出 WARN 行（D53 遗留 B 结项点），实测事件="
                                + appender.list.stream()
                                .map(ILoggingEvent::getFormattedMessage).toList());
                D54TestKit.appendEvidence("observability", "late-completion-warn.log",
                        "A15 真进程 WARN 原文：" + System.lineSeparator() + warn.get(0)
                                + System.lineSeparator()
                                + "同步计数 portLateCompletionTotal="
                                + harness.service().portLateCompletionTotal()
                                + System.lineSeparator()
                                + "超时判定：" + result.status() + "/" + result.reasonCode()
                                + System.lineSeparator());
            }
        } finally {
            log.detachAppender(appender);
            log.setLevel(previous);
            AuthContextHolder.clear();
        }
    }
}
