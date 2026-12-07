package com.zl.d53.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d53.common.ResultCode;
import com.zl.d53.tool.audit.ToolCallLedgerEntry;
import com.zl.d53.tool.config.ToolProperties;
import com.zl.d53.tool.config.ToolRetryPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A15 族：契约一致性与在册口径固定（D53 §11 A15、§9 验收件第 3/6/11 条）。
 *
 * <p>本族的定位不是"再测一遍逻辑"，而是把<b>前代冻结契约与本代实现之间的每一处张力</b>
 * 钉成可回归的断言：一旦有人改 catalog/matrix/枚举/响应面，本族立刻红，
 * 且每条断言都写清"红的时候该改哪一侧"（禁把契约漂移伪装成测试过时）。</p>
 *
 * <p>枚举计数一律用 {@code values().length} 运行时取值——
 * 本仓已三次实测「正则数末位常量」失效（末位常量后无分隔符、构造器行同形，
 * D53 复现于 {@code ResultCode}：正则产 24，实际 23）。见 §13 死路条。</p>
 */
class ToolContractConsistencyTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Path CATALOG = Path.of("src", "main", "resources", "tool-catalog",
            "tool-catalog.json");
    private static final Path MATRIX = Path.of("src", "main", "resources", "tool-catalog",
            "permission-side-effect-matrix.json");
    private static final Path CONTROLLER = Path.of("src", "main", "java", "com", "zl", "d53",
            "tool", "web", "ToolInvokeController.java");

    /** §7.1 在册七枚（catalog v7 权威名集，改名即红）。 */
    private static final List<String> SEVEN_TOOLS = List.of(
            "search_fault_manual", "get_device_status", "query_ticket", "get_ticket_detail",
            "query_spare_part", "get_spare_part_stock", "create_ticket_draft");

    // ==================== 枚举封闭性（运行时权威）====================

    @Test
    @DisplayName("C-1 四个既有封闭枚举值数逐字不变（本代零扩值，I5/L1 未授权）")
    void existingEnumsAreUnchanged() {
        assertEquals(7, ToolStatus.values().length, "实际：" + names(ToolStatus.values()));
        assertEquals(4, ToolSideEffect.values().length, "实际：" + names(ToolSideEffect.values()));
        assertEquals(4, ToolRiskLevel.values().length, "实际：" + names(ToolRiskLevel.values()));
        assertEquals(12, ToolReasonCode.values().length, "实际：" + names(ToolReasonCode.values()));
    }

    @Test
    @DisplayName("C-2 本代唯一新增封闭枚举 ToolFailureKind＝6 值（§5.1 定案，禁后续悄悄扩值）")
    void newFailureKindEnumIsClosedAtSix() {
        assertEquals(6, ToolFailureKind.values().length, "实际：" + names(ToolFailureKind.values()));
        assertEquals(List.of("OFFLINE", "TIMEOUT", "UPSTREAM_ERROR", "RATE_LIMITED", "DUPLICATE",
                "RETRY_EXHAUSTED"), names(ToolFailureKind.values()),
                "顺序也是契约面（记录账按名取值，重排不影响语义但影响可读性）");
    }

    @Test
    @DisplayName("C-3 ResultCode 运行时定案 23（正则产 24＝把构造器行当常量，本代死路复现记录）")
    void resultCodeCountIsRuntimeAuthoritative() {
        assertEquals(23, ResultCode.values().length,
                "正则 4 空格缩进形态命中 24 个标识符，其中含构造器行 ResultCode(Integer, String)");
    }

    @Test
    @DisplayName("C-4 新枚举不入对外码面：ToolFailureKind 与 ToolReasonCode 零名称交集")
    void failureKindNeverLeaksIntoReasonCode() {
        Set<String> reasonNames = new LinkedHashSet<>(names(ToolReasonCode.values()));
        for (String kind : names(ToolFailureKind.values())) {
            assertFalse(reasonNames.contains(kind), "故障分类名不得出现在对外码表: " + kind);
        }
        assertEquals(ToolReasonCode.values().length, reasonNames.size(), "码表名重复");
    }

    // ==================== catalog / matrix 在册事实 ====================

    @Test
    @DisplayName("C-5 catalog v7 名集与七枚在册工具逐字相同，工具数 7、写面数 1")
    void catalogToolSetIsFixed() throws IOException {
        JsonNode root = MAPPER.readTree(CATALOG.toFile());
        assertEquals("v7", root.path("catalogVersion").asText());
        List<String> declared = new ArrayList<>();
        root.path("tools").forEach(n -> declared.add(n.path("toolName").asText()));
        assertEquals(SEVEN_TOOLS, declared, "catalog 名集漂移＝本代断言源需重取证（禁直接改绿）");

        int write = 0;
        for (JsonNode n : root.path("tools")) {
            if ("DB_WRITE".equals(n.path("sideEffect").asText())) {
                write++;
            }
            assertEquals(3000, n.path("timeoutMillis").asInt(),
                    "七枚工具声明超时应恒 3000（在册 timeoutMillis 8 处含 TOOL_TIMEOUT 文案）");
        }
        assertEquals(1, write, "写面枚数必须为 1（create_ticket_draft）");
        assertEquals(1, root.path("policy").path("writeToolsRegistered").asInt());
    }

    @Test
    @DisplayName("C-6 默认策略与在册契约逐字一致：七枚工具在 maxAttempts=1 下全部「不重试」")
    void defaultPolicyMatchesInBookRetryContract() throws IOException {
        JsonNode root = MAPPER.readTree(CATALOG.toFile());
        assertEquals("NONE", root.path("policy").path("retryPolicy").asText(),
                "catalog 级 retryPolicy 在册值必须仍是 NONE（本代未获授权改 catalog，L1）");
        ToolRetryPolicy def = ToolRetryPolicy.DEFAULT;
        assertTrue(def.retryDisabled(), "默认策略必须是「不重试」");
        for (JsonNode n : root.path("tools")) {
            ToolSideEffect se = ToolSideEffect.valueOf(n.path("sideEffect").asText());
            assertEquals(1, def.effectiveMaxAttempts(se),
                    n.path("toolName").asText() + " 在默认配置下的尝试数必须为 1，否则与在册"
                            + "「不重试」文案（matrix 8 处 retryPolicy 键）冲突");
        }
    }

    @Test
    @DisplayName("C-7 matrix v7 的 8 处 retryPolicy 值全部含「不重试」，且 v7 版本未被我改动")
    void matrixRetryDeclarationsAreUnwashed() throws IOException {
        String raw = Files.readString(MATRIX, StandardCharsets.UTF_8);
        assertEquals(8, count(raw, "\"retryPolicy\""),
                "matrix 原始命中数漂移（实测口径：7 个真键 + columnOrder 数组里 1 处同名字面）");
        JsonNode root = MAPPER.readTree(MATRIX.toFile());
        assertEquals("v7", root.path("matrixVersion").asText());
        List<String> values = new ArrayList<>();
        collectTextValues(root, "retryPolicy", values);
        // 实测口径（本代亲自逐处定位，纠正上一轮"8 处键"的失实描述）：
        // 原始文本 8 处命中 = 7 个真键（L26/L52/L78/L103/L129/L154/L183）
        //                + 1 处 columnOrder 数组元素同名字面（L5）
        assertEquals(7, values.size(),
                "按 JSON 结构解析出的 retryPolicy 值应恰 7 个＝在册工具行数");
        for (String v : values) {
            assertTrue(v.contains("不重试"), "在册重试契约被改写: " + v);
        }
        assertEquals(32, count(raw, "\"T-P"), "matrix 在册测试用例编号族（T-P1..T-P32）数漂移");
    }

    @Test
    @DisplayName("C-8 catalog 的 module 字段错值仍为 D53/D53_WODAIK（冻结件不擅改，本断言只固定现状并报请裁决）")
    void catalogModuleMismatchIsPinnedNotSilentlyFixed() throws IOException {
        JsonNode root = MAPPER.readTree(CATALOG.toFile());
        String declaredModule = root.path("module").asText();
        assertEquals("D53/D53_WODAIK", declaredModule,
                "本断言的存在本身就是证据：骨架第 6 次复发同名错值（D51 曾修同类）——"
                        + "catalog 属前代冻结件，L1 未授权，故只固定现状不修正");
        String actualDir = Path.of("").toAbsolutePath().getFileName().toString();
        assertFalse(declaredModule.contains(actualDir),
                "实际模块目录名=" + actualDir + " 与 catalog module 不一致（待用户拍板是否授权修）");
    }

    @Test
    @DisplayName("C-9 D53-A07 如实申报：catalog 无 REMOTE_READ/AUDIT_ONLY 承载，相应重试规则只在分类器层成立")
    void carrierGapIsDeclaredNotHidden() throws IOException {
        JsonNode root = MAPPER.readTree(CATALOG.toFile());
        List<String> effects = new ArrayList<>();
        root.path("tools").forEach(n -> effects.add(n.path("sideEffect").asText()));
        assertEquals(0, effects.stream().filter("REMOTE_READ"::equals).count(),
                "E2E 无 REMOTE_READ 形态——若未来补该形态，ToolFailureClassifier 矩阵已就位");
        assertEquals(0, effects.stream().filter("AUDIT_ONLY"::equals).count());
        assertEquals(6, effects.stream().filter("NONE"::equals).count());
        assertEquals(1, effects.stream().filter("DB_WRITE"::equals).count());
    }

    // ==================== HTTP 响应面（禁因重试扩键）====================

    @Test
    @DisplayName("C-10 响应面 data 键数恒 11：重试轨迹禁外溢到 HTTP 面（§6 硬禁）")
    void httpDataKeysStayEleven() throws IOException {
        String src = Files.readString(CONTROLLER, StandardCharsets.UTF_8);
        assertEquals(11, count(src, "data.put("),
                "本代刻意把 attemptCount/faultKind 只写进执行记录账；若有人加进响应面，此断言必红");
        for (String key : List.of("toolName", "status", "reasonCode", "items", "totalCount",
                "elapsedMillis", "timeoutMillis", "traceId", "budgetUsed", "budgetLimit", "perTurn")) {
            assertTrue(src.contains("\"" + key + "\""), "响应面缺在册键: " + key);
        }
        assertFalse(src.contains("\"attemptCount\""), "注入轨迹键禁进 HTTP 响应面");
        assertFalse(src.contains("faultKind"), "故障分类禁进 HTTP 响应面（只进记录账）");
    }

    @Test
    @DisplayName("C-11 在册「不重试」词面在 main 全树命中数不降（改前代注释文案即红）")
    void inBookWordingCountDoesNotShrink() throws IOException {
        int hits = 0;
        try (Stream<Path> s = Files.walk(Path.of("src", "main"))) {
            List<Path> files = s.filter(Files::isRegularFile).toList();
            for (Path p : files) {
                hits += count(Files.readString(p, StandardCharsets.UTF_8), "不重试");
            }
        }
        assertTrue(hits >= 18, "「不重试」在册词面命中数=" + hits
                + "（基线 18：ToolStatus/ToolReasonCode 注释 + matrix 7 行 + catalog policy + 配置注释）");
        int kp8 = 0;
        try (Stream<Path> s = Files.walk(Path.of("src", "main"))) {
            for (Path p : s.filter(Files::isRegularFile).toList()) {
                kp8 += count(Files.readString(p, StandardCharsets.UTF_8), "KP8");
            }
        }
        // 实测基线 5 处：ToolInvokeService 1 / ToolReasonCode 1 / ToolStatus 1 / ToolProperties 2
        assertTrue(kp8 >= 5, "KP8（超时不重试）在册引用数=" + kp8 + "，不得因本代改写而失链");
    }

    // ==================== 两账列口径对账 ====================

    @Test
    @DisplayName("C-12 权威台账 21 列键序不变（本代只加第 2 账，绝不扩 21 列，I5）")
    void ledgerColumnsStayTwentyOne() {
        List<String> cols = new ArrayList<>(ToolCallLedgerEntryFixture.entry().toOrderedMap().keySet());
        assertEquals(21, cols.size(), "实际列：" + cols);
        // 实测口径：台账 JSONL 键名是 <b>camelCase</b>（非 snake_case）——本断言源取生产件
        // toOrderedMap 的现场键序，禁在测试里另抄一份列名表（抄错即"测试自造契约"）。
        assertEquals(List.of("ts", "toolName", "catalogVersion", "riskLevel", "sideEffect",
                        "actorUserId", "tenantId", "role", "action", "targetRef", "requestId",
                        "traceId", "argsSha256", "paramCount", "permissionDecision", "status",
                        "reasonCode", "resultCount", "elapsedMillis", "timeoutMillis",
                        "remoteCalled"),
                cols, "台账列序=§6.6 契约列序，禁增列/改序/改名");
        for (String banned : List.of("attemptCount", "faultKind", "finalStatus", "budgetGate",
                "firstAttemptAt", "lastAttemptEndAt", "chainUsedMillis", "perTurn", "admitted")) {
            assertFalse(cols.contains(banned), "重试/记录账列混进权威台账: " + banned);
        }
    }

    @Test
    @DisplayName("C-13 两账交集键恰好 5 个（同源 JOIN 键），其余 10 列为记录账独有（分账成立）")
    void accountColumnSplitIsExact() {
        List<String> ledgerCols = new ArrayList<>(
                ToolCallLedgerEntryFixture.entry().toOrderedMap().keySet());
        List<String> recCols = List.of("traceId", "requestId", "toolName", "sideEffect",
                "attemptCount", "firstAttemptAt", "lastAttemptEndAt", "elapsedMillis", "budgetGate",
                "admitted", "perTurn", "chainUsedMillis", "faultKind", "finalStatus",
                "finalReasonCode");
        List<String> shared = new ArrayList<>(recCols);
        shared.retainAll(ledgerCols);
        // 顺序即 retainAll 按记录账列序筛出的实测交集（写死顺序＝列序变更探测器）
        assertEquals(List.of("traceId", "requestId", "toolName", "sideEffect", "elapsedMillis"),
                shared, "两账交集键集变化＝跨账 JOIN 脚本需同步改（此处是变更探测器，不是失败）");
        assertEquals(5, shared.size());
        List<String> recordOnly = new ArrayList<>(recCols);
        recordOnly.removeAll(ledgerCols);
        assertEquals(10, recordOnly.size(), "记录账独有列应恰为 D53 新增的 10 列观测面: " + recordOnly);
        // 记录账禁携带 PII 与原文（沿用台账既有摘要纪律：args 只以 sha256 进台账，记录账连摘要都不记）
        for (String banned : List.of("argsSha256", "actorUserId", "tenantId", "symptomSummary")) {
            assertFalse(recCols.contains(banned), "记录账禁承载身份/参数面字段: " + banned);
        }
    }

    // ==================== 辅助 ====================

    private static List<String> names(Enum<?>[] values) {
        List<String> out = new ArrayList<>();
        for (Enum<?> v : values) {
            out.add(v.name());
        }
        return out;
    }

    private static int count(String text, String needle) {
        int n = 0;
        int idx = 0;
        while ((idx = text.indexOf(needle, idx)) >= 0) {
            n++;
            idx += needle.length();
        }
        return n;
    }

    private static void collectTextValues(JsonNode node, String field, List<String> out) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            node.fields().forEachRemaining(e -> {
                if (e.getKey().equals(field) && e.getValue().isTextual()) {
                    out.add(e.getValue().asText());
                }
                collectTextValues(e.getValue(), field, out);
            });
        } else if (node.isArray()) {
            node.forEach(child -> collectTextValues(child, field, out));
        }
    }

    /**
     * 台账列口径的唯一断言源：走生产路径真构造一次 entry（取 toOrderedMap 现场键序），
     * 禁在测试里手写 21 参——手写等于自造契约，前代列改了本断言也不会红。
     */
    private static final class ToolCallLedgerEntryFixture {

        private ToolCallLedgerEntryFixture() {
        }

        static ToolCallLedgerEntry entry() {
            ToolProperties props = new ToolProperties();
            props.setEnabled(true);
            try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL,
                    com.zl.d53.tool.fault.FaultInjectingToolPortExecutor.stub(
                            D53TestKit.rows(1), 0,
                            com.zl.d53.tool.fault.FaultInjectingToolPortExecutor.Fault.NONE),
                    props, ToolRetryPolicy.DEFAULT)) {
                D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
                ToolExecutionResult r = h.service().invoke(
                        D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("契约对账臂")));
                assertNotNull(r.auditEntry());
                return r.auditEntry();
            } finally {
                D53TestKit.signOut();
            }
        }
    }
}
