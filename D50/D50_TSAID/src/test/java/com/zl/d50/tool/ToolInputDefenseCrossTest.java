package com.zl.d50.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.zl.d50.tool.config.ToolBudgetPolicy;
import com.zl.d50.tool.config.ToolProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 输入防御（T-A2/T-A3/T-A4）与四码不互洗／台账闭合（T-X1/T-X2/T-X3），共 30 例。
 *
 * <p><b>双臂口径</b>：长度/字符集类断言同时走两臂——① 直连 {@link ToolArgumentValidator}
 * 读<b>具体违规文本</b>（证明是"全局长度上限"拦的，而不是碰巧被 pattern 拦的）；
 * ② 经 {@link ToolInvokeService} 真装配链读四码（证明拒绝确实落成
 * {@code ARGS_INVALID}，不是只在校验器里自嗨）。只跑①不跑②＝假绿。</p>
 *
 * <p><b>诚实边界（D50-19）</b>：schema 的 {@code pattern} 是<b>字符集守卫</b>，
 * 不是 SQL 关键字过滤器。{@code DV--1} 这类"字符集合法的注入形"必然放行——
 * 真正拦它的是端口层参数化查询。本类把这条写成断言，禁后人误以为 pattern 兜住了注入。</p>
 */
class ToolInputDefenseCrossTest {

    @AfterEach
    void signOut() {
        ToolTestKit.signOut();
    }

    private static ToolCatalog catalog() throws Exception {
        return new ToolCatalog(new ToolCatalogLoader().load());
    }

    private static ToolArgumentValidator validator() throws Exception {
        return new ToolArgumentValidator(catalog());
    }

    private static boolean violationContains(ToolArgumentValidator.ValidationResult vr, String token) {
        return vr.violations().stream().anyMatch(v -> v.contains(token));
    }

    private static ToolProperties props(int maxConcurrent, int maxInvocations, long windowMillis,
                                        long acquireWaitMillis, int chainBudgetMillis) {
        ToolProperties p = new ToolProperties();
        p.setMaxConcurrentInvocations(maxConcurrent);
        p.setMaxInvocationsPerWindow(maxInvocations);
        p.setInvocationWindowMillis(windowMillis);
        p.setInvocationAcquireWaitMillis(acquireWaitMillis);
        p.setChainBudgetMillis(chainBudgetMillis);
        return p;
    }

    private static Supplier<List<Object>> oneRow() {
        return ToolTestKit.items(1);
    }

    private static final String MANUAL = "search_fault_manual";

    // ==================== T-A2 超长（6）====================

    @Test
    @DisplayName("T-A2-1 query 199 字（全局 200 内）→ 放行")
    void a2_1_insideGlobalCap(@TempDir Path tmp) throws Exception {
        ToolArgumentValidator.ValidationResult vr = validator()
                .validate(MANUAL, Map.of("query", "轴".repeat(199)));
        assertThat(vr.ok()).isTrue();
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_a21"));
        assertThat(h.call(MANUAL, Map.of("query", "轴".repeat(199))).status())
                .isNotEqualTo(ToolStatus.ARGS_INVALID);
    }

    @Test
    @DisplayName("T-A2-2 query 恰 200 字（边界含等号，长度比较用严格大于）→ 放行")
    void a2_2_atBoundaryPasses(@TempDir Path tmp) throws Exception {
        ToolArgumentValidator.ValidationResult vr = validator()
                .validate(MANUAL, Map.of("query", "轴".repeat(200)));
        assertThat(vr.violations()).isEmpty();
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_a22"));
        assertThat(h.call(MANUAL, Map.of("query", "轴".repeat(200))).reasonCode())
                .isEqualTo(ToolReasonCode.TOOL_EMPTY); // 放行到执行面，空结果不落失败
    }

    @Test
    @DisplayName("T-A2-3 query 201 字 → 全局长度上限与字段 maxLength 双重违规（非截断）")
    void a2_3_overGlobalCap(@TempDir Path tmp) throws Exception {
        ToolArgumentValidator.ValidationResult vr = validator()
                .validate(MANUAL, Map.of("query", "轴".repeat(201)));
        assertThat(vr.ok()).isFalse();
        assertThat(violationContains(vr, "全局长度上限 200")).isTrue();
        assertThat(violationContains(vr, "越界 [2,200]")).isTrue();
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_a23"));
        ToolExecutionResult r = h.call(MANUAL, Map.of("query", "轴".repeat(201)));
        assertThat(r.status()).isEqualTo(ToolStatus.ARGS_INVALID);
        assertThat(r.items()).isEmpty(); // 拒绝而非静默截断后继续执行
    }

    @Test
    @DisplayName("T-A2-4 deviceId 129 字符 → 命中该工具全局 128 档（与 search 的 200 档分档生效）")
    void a2_4_secondTierCap(@TempDir Path tmp) throws Exception {
        ToolArgumentValidator.ValidationResult vr = validator()
                .validate("get_device_status", Map.of("deviceId", "D".repeat(129)));
        assertThat(violationContains(vr, "全局长度上限 128")).isTrue();
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_a24"));
        assertThat(h.call("get_device_status", Map.of("deviceId", "D".repeat(129))).status())
                .isEqualTo(ToolStatus.ARGS_INVALID);
        // 同值在 200 档工具（query 走 pattern 任意字符）不应被同一数字误伤→分档不是全局一刀切
        assertThat(validator().validate(MANUAL, Map.of("query", "D".repeat(129))).ok()).isTrue();
    }

    @Test
    @DisplayName("T-A2-5 ticketRef 18 字符（字段 maxLength=17）→ 越界违规含精确区间")
    void a2_5_fieldMaxLengthViolation(@TempDir Path tmp) throws Exception {
        ToolArgumentValidator.ValidationResult vr = validator()
                .validate("get_ticket_detail", Map.of("ticketRef", "CAND-0123456789abc"));
        assertThat(violationContains(vr, "越界 [17,17]")).as("违规文本：%s", vr.violations()).isTrue();
        assertThat(violationContains(vr, "pattern")).isTrue(); // 18 位也破 CAND-[0-9a-f]{12}
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_a25"));
        assertThat(h.call("get_ticket_detail", Map.of("ticketRef", "CAND-0123456789abc"))
                .status()).isEqualTo(ToolStatus.ARGS_INVALID);
    }

    @Test
    @DisplayName("T-A2-6 无 maxLength 字段兜底：documentId(仅 pattern) 128 通过、129 由全局档拦")
    void a2_6_noFieldMaxLengthFallsBackToGlobal() throws Exception {
        ToolArgumentValidator v = validator();
        assertThat(v.validate("query_spare_part",
                Map.of("deviceModel", "CNC-850", "documentId", "D".repeat(128))).ok()).isTrue();
        ToolArgumentValidator.ValidationResult over = v.validate("query_spare_part",
                Map.of("deviceModel", "CNC-850", "documentId", "D".repeat(129)));
        assertThat(over.ok()).isFalse();
        assertThat(violationContains(over, "全局长度上限 128"))
                .as("字段无 maxLength 时，全局 maxArgLength 是唯一长度兜底：%s", over.violations())
                .isTrue();
    }

    // ==================== T-A3 非法枚举（5）====================

    @Test
    @DisplayName("T-A3-1 合法枚举值放行（SAFETY_RISK）")
    void a3_1_validEnumPasses(@TempDir Path tmp) throws Exception {
        assertThat(validator().validate("query_ticket",
                Map.of("deviceIdentifier", "DV-50-1", "category", "SAFETY_RISK")).ok()).isTrue();
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_a31"));
        assertThat(h.call("query_ticket", Map.of("deviceIdentifier", "DV-50-1",
                "category", "SAFETY_RISK")).status()).isEqualTo(ToolStatus.EMPTY);
    }

    @Test
    @DisplayName("T-A3-2 非法枚举值拒绝且违规写明取值域外")
    void a3_2_invalidEnumRejected(@TempDir Path tmp) throws Exception {
        ToolArgumentValidator.ValidationResult vr = validator().validate("query_ticket",
                Map.of("deviceIdentifier", "DV-50-1", "category", "THERMAL"));
        assertThat(violationContains(vr, "不在枚举取值域")).isTrue();
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_a32"));
        assertThat(h.call("query_ticket", Map.of("deviceIdentifier", "DV-50-1", "category", "THERMAL"))
                .reasonCode()).isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);
    }

    @Test
    @DisplayName("T-A3-3 枚举区分大小写：safety_risk 亦拒（禁 equalsIgnoreCase 放宽）")
    void a3_3_enumIsCaseSensitive() throws Exception {
        ToolArgumentValidator.ValidationResult vr = validator().validate("query_ticket",
                Map.of("deviceIdentifier", "DV-50-1", "category", "safety_risk"));
        assertThat(vr.ok()).isFalse();
        assertThat(violationContains(vr, "不在枚举取值域")).isTrue();
        // 全角同形同样不豁免（枚举是字面量比对）
        assertThat(validator().validate("query_ticket",
                Map.of("deviceIdentifier", "DV-50-1", "category", "ＳＡＦＥＴＹ＿ＲＩＳＫ")).ok()).isFalse();
    }

    @Test
    @DisplayName("T-A3-4 空串不在枚举域内（空串不等于缺省，禁当未填放过）")
    void a3_4_emptyStringNotInEnum() throws Exception {
        ToolArgumentValidator.ValidationResult vr = validator().validate("query_ticket",
                Map.of("deviceIdentifier", "DV-50-1", "category", ""));
        assertThat(vr.ok()).isFalse();
        assertThat(violationContains(vr, "不在枚举取值域")).isTrue();
    }

    @Test
    @DisplayName("T-A3-5 无 enum 字段不误判：deviceIdentifier 传枚举同名字符串照样合法")
    void a3_5_noFalsePositiveOnNonEnumFields() throws Exception {
        ToolArgumentValidator.ValidationResult vr = validator().validate("query_ticket",
                Map.of("deviceIdentifier", "SAFETY_RISK")); // 非 enum 轴，只受 pattern 约束
        assertThat(vr.ok()).as("违规：%s", vr.violations()).isTrue();
        assertThat(validator().validate(MANUAL, Map.of("query", "UNCLASSIFIED")).ok()).isTrue();
    }

    // ==================== T-A4 注入字符串（8）====================

    @Test
    @DisplayName("T-A4-1 SQL 布尔注（含空格与等号）被 deviceId 字符集守卫拒")
    void a4_1_sqlBooleanBlocked(@TempDir Path tmp) throws Exception {
        String payload = "DV-1 OR 1=1";
        ToolArgumentValidator.ValidationResult vr = validator().validate("get_device_status",
                Map.of("deviceId", payload));
        assertThat(violationContains(vr, "pattern")).as("违规：%s", vr.violations()).isTrue();
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_a41"));
        assertThat(h.call("get_device_status", Map.of("deviceId", payload)).status())
                .isEqualTo(ToolStatus.ARGS_INVALID);
    }

    @Test
    @DisplayName("T-A4-2 堆叠语句（分号+引号+注释符）被 deviceIdentifier 拒")
    void a4_2_stackedStatementBlocked(@TempDir Path tmp) throws Exception {
        String payload = "DV-1'; DROP TABLE two_tickets; --";
        assertThat(violationContains(validator().validate("query_ticket",
                Map.of("deviceIdentifier", payload)), "pattern")).isTrue();
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_a42"));
        ToolExecutionResult r = h.call("query_ticket", Map.of("deviceIdentifier", payload));
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);
        assertThat(r.auditEntry().argsSha256()).hasSize(64); // 台账只存摘要，禁原文入库
    }

    @Test
    @DisplayName("T-A4-3 路径穿越（../）被拒：斜杠不在白名单字符集")
    void a4_3_pathTraversalBlocked() throws Exception {
        assertThat(violationContains(validator().validate("get_device_status",
                Map.of("deviceId", "../../../etc/passwd")), "pattern")).isTrue();
        assertThat(violationContains(validator().validate("query_spare_part",
                Map.of("partKeyword", "..\\..\\windows\\system32")), "pattern"))
                .as("反斜杠同样不在 partKeyword 字符集").isTrue();
    }

    @Test
    @DisplayName("T-A4-4 注释符/比较符单独出现不触发 pattern——字符集守卫不是 SQL 关键字过滤（D50-19 诚实边界）")
    void a4_4_charsetGuardIsNotKeywordFilter(@TempDir Path tmp) throws Exception {
        // 该断言是"负向的负向"：证明我们没有把 pattern 吹成注入防护，防的是后续有人据此误判已加固
        assertThat(validator().validate("get_device_status", Map.of("deviceId", "DV--1")).ok())
                .as("DV--1 字符集合规，pattern 不拦关键字").isTrue();
        // 等号/空格/引号都不在字符集内（上一条正是被拒原因）；字符集合法的形似注入向量是点号/冒号/连字符
        assertThat(validator().validate("query_ticket",
                Map.of("deviceIdentifier", "DV.1.1--")).ok())
                .as("DV.1.1-- 字符集全在 [A-Za-z0-9._:-] 内，pattern 不拦关键字").isTrue();
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_a44"));
        assertThat(h.call("get_device_status", Map.of("deviceId", "DV--1")).status())
                .isEqualTo(ToolStatus.EMPTY); // 走到执行面，靠端口层参数化兜底
    }

    @Test
    @DisplayName("T-A4-5 控制字符（BEL）被 query 的 [^\\u0000-\\u001F\\u007F] 拒")
    void a4_5_controlCharBlocked(@TempDir Path tmp) throws Exception {
        String payload = "主轴\u0007过热";
        assertThat(violationContains(validator().validate(MANUAL, Map.of("query", payload)),
                "pattern")).isTrue();
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_a45"));
        assertThat(h.call(MANUAL, Map.of("query", payload)).status())
                .isEqualTo(ToolStatus.ARGS_INVALID);
    }

    @Test
    @DisplayName("T-A4-6 换行注入（日志伪造向量）被拒；台账行禁含裸换行")
    void a4_6_newlineInjectionBlockedAndLedgerStaysOneLine(@TempDir Path tmp) throws Exception {
        assertThat(validator().validate(MANUAL, Map.of("query", "过热\nINFO 伪造日志")).ok()).isFalse();
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_a46"));
        h.call(MANUAL, Map.of("query", "过热\nINFO 伪造日志")); // 被拒那次同样入账
        h.call("query_ticket", ToolTestKit.VALID_ARGS.get("query_ticket"));
        List<String> lines = h.ledgerLines();
        assertThat(lines).hasSize(2); // 2 次调用＝2 行，未被裸换行撑成 3 行
        lines.forEach(l -> ToolTestKit.assertLedgerStillTwentyOneKeys(l));
    }

    @Test
    @DisplayName("T-A4-7 全角同形（ＤＶ－１）被 ASCII 字符集守卫拒（禁 normalize 后放行）")
    void a4_7_fullwidthHomoglyphBlocked() throws Exception {
        assertThat(violationContains(validator().validate("get_device_status",
                Map.of("deviceId", "ＤＶ－１")), "pattern")).isTrue();
        // 中文在白名单字段（partKeyword/section 含一-龥）是合法业务字符，禁一刀切当注入拦
        assertThat(validator().validate("query_spare_part", Map.of("partKeyword", "主轴轴承")).ok())
                .as("中文检索词必须可用").isTrue();
    }

    @Test
    @DisplayName("T-A4-8 超长注入载荷三重拒：全局 128 + 字段 32 + pattern，且零端口调用")
    void a4_8_oversizedPayloadTripleReject(@TempDir Path tmp) throws Exception {
        String payload = "TBL-" + "9".repeat(200) + "#1";
        ToolArgumentValidator.ValidationResult vr = validator()
                .validate("get_spare_part_stock", Map.of("partRef", payload));
        assertThat(violationContains(vr, "全局长度上限 128")).isTrue();
        assertThat(violationContains(vr, "越界 [1,32]")).isTrue();
        assertThat(violationContains(vr, "pattern")).isTrue();
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_a48"));
        h.call("get_spare_part_stock", Map.of("partRef", payload));
        assertThat(h.stub("get_spare_part_stock").calls()).isZero();
        assertThat(h.ledgerLineCount()).isEqualTo(1); // 非法入参也留痕（禁静默丢弃）
    }

    // ==================== T-X1 四码不互洗（6）====================

    @Test
    @DisplayName("T-X1-1 次数超限 ≠ 参数非法：DENIED+TOOL_TIMEOUT，绝不落 ARGS_INVALID")
    void x1_1_overBudgetIsNotArgsInvalid(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 1, 60_000L, 250L, 10_000),
                n -> oneRow(), frozen());
        ToolTestKit.signIn(ToolTestKit.admin("u_x11"));
        h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        ToolExecutionResult over = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(over.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(over.reasonCode()).isEqualTo(ToolReasonCode.TOOL_TIMEOUT);
        assertThat(over.budgetOrNotEvaluated().gate()).isEqualTo(ToolBudgetPolicy.GATE_INVOCATION_WINDOW);
    }

    @Test
    @DisplayName("T-X1-2 次数超限 ≠ 数据不可用：禁把预算拒伪装成 UNSUPPORTED/DATA_UNAVAILABLE")
    void x1_2_overBudgetIsNotDataUnavailable(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 1, 60_000L, 250L, 10_000),
                n -> oneRow(), frozen());
        ToolTestKit.signIn(ToolTestKit.admin("u_x12"));
        h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        ToolExecutionResult over = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(over.status()).isNotEqualTo(ToolStatus.UNSUPPORTED);
        assertThat(over.reasonCode()).isNotEqualTo(ToolReasonCode.TOOL_DATA_UNAVAILABLE);
        assertThat(over.status()).isEqualTo(ToolStatus.DENIED); // 唯一落点
    }

    @Test
    @DisplayName("T-X1-3 真超时 ≠ 预算拒：同 TOOL_TIMEOUT 码，态必须分列 TIMEOUT / DENIED")
    void x1_3_realTimeoutDiffersFromBudgetDeny(@TempDir Path tmp) throws Exception {
        Map<String, ToolInvokeService.ToolPortExecutor> slowAll = new LinkedHashMap<>();
        for (String name : ToolTestKit.TOOLS) {
            slowAll.put(name, ToolTestKit.slow(oneRow(), 1_500));
        }
        ToolTestKit.signIn(ToolTestKit.admin("u_x13")); // 缺身份会被 G3 先拒成 DENIED，测不到超时轴
        ToolExecutionResult timedOut = ToolTestKit.harness(tmp, props(8, 64, 60_000L, 250L, 1_000),
                        slowAll, null)
                .call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(timedOut.status()).isEqualTo(ToolStatus.TIMEOUT);
        assertThat(timedOut.reasonCode()).isEqualTo(ToolReasonCode.TOOL_TIMEOUT);

        ToolTestKit.Harness h2 = ToolTestKit.harness(tmp, props(8, 1, 60_000L, 250L, 10_000),
                n -> oneRow(), frozen());
        ToolTestKit.signIn(ToolTestKit.admin("u_x13"));
        h2.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        ToolExecutionResult denied = h2.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(denied.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(denied.reasonCode()).isEqualTo(timedOut.reasonCode()); // 码同源（禁新码）
        assertThat(denied.status()).isNotEqualTo(timedOut.status());      // 态分列（可判别）
    }

    @Test
    @DisplayName("T-X1-4 空结果 ≠ 失败：EMPTY+TOOL_EMPTY 且 HTTP 面按成功返回（H0-1）")
    void x1_4_emptyIsNotFailure(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_x14"));
        ToolExecutionResult empty = h.call("query_ticket", ToolTestKit.VALID_ARGS.get("query_ticket"));
        assertThat(empty.status()).isEqualTo(ToolStatus.EMPTY);
        assertThat(empty.reasonCode()).isEqualTo(ToolReasonCode.TOOL_EMPTY);
        assertThat(empty.auditEntry().permissionDecision()).isEqualTo("ALLOW");
    }

    @Test
    @DisplayName("T-X1-5 端口未装配 ≠ 越权：UNSUPPORTED+TOOL_DATA_UNAVAILABLE，权限列仍 ALLOW")
    void x1_5_missingExecutorIsNotDenial(@TempDir Path tmp) throws Exception {
        Map<String, ToolInvokeService.ToolPortExecutor> partial = new LinkedHashMap<>();
        for (String name : ToolTestKit.TOOLS) {
            if (!name.equals("query_ticket")) {
                partial.put(name, ToolTestKit.slow(oneRow(), 0));
            }
        }
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, new ToolProperties(), partial, null);
        ToolTestKit.signIn(ToolTestKit.admin("u_x15"));
        ToolExecutionResult r = h.call("query_ticket", ToolTestKit.VALID_ARGS.get("query_ticket"));
        assertThat(r.status()).isEqualTo(ToolStatus.UNSUPPORTED);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_DATA_UNAVAILABLE);
        // D50-20（前代遗留，登记不修）：端口未装配走既有 denied() 出口，permissionDecision 恒写 DENY，
        // 即便 G3 已放行。改它属"与本轮需求无关"（9.0 相关性闸门）故不动，列为 D51 候选。
        assertThat(r.auditEntry().permissionDecision()).isEqualTo("DENY");
    }

    @Test
    @DisplayName("T-X1-6 上游异常 ≠ 越权≠不可用：ERROR+TOOL_UPSTREAM_ERROR，且禁伪装成 DENIED")
    void x1_6_upstreamErrorIsNotDenial(@TempDir Path tmp) throws Exception {
        Map<String, ToolInvokeService.ToolPortExecutor> executors = new LinkedHashMap<>();
        for (String name : ToolTestKit.TOOLS) {
            executors.put(name, name.equals(MANUAL)
                    ? ToolTestKit.throwing(new IllegalStateException("语料服务不可用"))
                    : ToolTestKit.slow(oneRow(), 0));
        }
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, new ToolProperties(), executors, null);
        ToolTestKit.signIn(ToolTestKit.admin("u_x16"));
        ToolExecutionResult r = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(r.status()).isEqualTo(ToolStatus.ERROR);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_UPSTREAM_ERROR);
        assertThat(r.auditEntry().permissionDecision()).isEqualTo("ALLOW");
    }

    // ==================== T-X2 KP09 判别式（2）====================

    @Test
    @DisplayName("T-X2-1 真超时判别：elapsedMillis 落在被收紧的等待区间内（≥900），状态 TIMEOUT")
    void x2_1_realTimeoutElapsed(@TempDir Path tmp) throws Exception {
        Map<String, ToolInvokeService.ToolPortExecutor> slowAll = new LinkedHashMap<>();
        for (String name : ToolTestKit.TOOLS) {
            slowAll.put(name, ToolTestKit.slow(oneRow(), 1_500));
        }
        ToolTestKit.signIn(ToolTestKit.admin("u_x21")); // 同 T-X1-3：无身份则先落权限拒
        ToolExecutionResult r = ToolTestKit.harness(tmp, props(8, 64, 60_000L, 250L, 1_000),
                        slowAll, null)
                .call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(r.elapsedMillis()).as("真超时必等满收紧后的窗口").isBetween(900L, 2_500L);
        assertThat(r.status()).isEqualTo(ToolStatus.TIMEOUT);
    }

    @Test
    @DisplayName("T-X2-2 预算拒判别：elapsedMillis 近零（端口零调用），与真超时可用 (status,elapsed) 唯一切分")
    void x2_2_budgetDenyElapsedNearZero(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 1, 60_000L, 250L, 10_000),
                n -> oneRow(), frozen());
        ToolTestKit.signIn(ToolTestKit.admin("u_x22"));
        h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        ToolExecutionResult denied = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(denied.elapsedMillis()).as("预算拒在执行前返回，不得耗满 timeout")
                .isLessThan(500L);
        assertThat(denied.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(h.stub(MANUAL).calls()).isEqualTo(1); // 超时那次执行过，预算那次没有
    }

    // ==================== T-X3 台账闭合（3）====================

    /** 台账 21 列逐字（{@code ToolCallLedgerEntry} record 声明序，禁改列名列序）。 */
    private static final List<String> LEDGER_KEYS = List.of(
            "ts", "toolName", "catalogVersion", "riskLevel", "sideEffect", "actorUserId",
            "tenantId", "role", "action", "targetRef", "requestId", "traceId", "argsSha256",
            "paramCount", "permissionDecision", "status", "reasonCode", "resultCount",
            "elapsedMillis", "timeoutMillis", "remoteCalled");

    @Test
    @DisplayName("T-X3-1 台账 21 列闭合且列序逐字不变（预算三轴禁进台账）")
    void x3_1_ledgerColumnsClosed(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_x31"));
        h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        JsonNode row = ToolTestKit.readTree(h.ledgerLines().get(0));
        List<String> names = new ArrayList<>();
        row.fieldNames().forEachRemaining(names::add);
        assertThat(names).containsExactlyElementsOf(LEDGER_KEYS);
        assertThat(names).doesNotContain("budgetUsed", "budgetLimit", "perTurn", "budgetGate");
        assertThat(row.path("catalogVersion").asText()).isEqualTo("v6");
        assertThat(row.path("remoteCalled").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("T-X3-2 超限行照常入账：预算拒同样留 21 列，permissionDecision=ALLOW（D50-18）")
    void x3_2_overBudgetLineStillLedgered(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 2, 60_000L, 250L, 10_000),
                n -> oneRow(), frozen());
        ToolTestKit.signIn(ToolTestKit.admin("u_x32"));
        h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL)); // 撞闸
        List<String> lines = h.ledgerLines();
        assertThat(lines).hasSize(3);
        lines.forEach(ToolTestKit::assertLedgerStillTwentyOneKeys);
        JsonNode last = ToolTestKit.readTree(lines.get(2));
        assertThat(last.path("status").asText()).isEqualTo("DENIED");
        assertThat(last.path("reasonCode").asText())
                .isEqualTo(ToolReasonCode.TOOL_TIMEOUT.code());
        assertThat(last.path("permissionDecision").asText())
                .as("权限门已放行，预算拒禁冒名权限拒（审计归因真实性）").isEqualTo("ALLOW");
        assertThat(last.path("resultCount").asInt()).isZero();
    }

    @Test
    @DisplayName("T-X3-3 参数只存摘要：argsSha256 为 64 位十六进制，paramCount 为键数，禁出现原文值")
    void x3_3_argsStoredAsDigestOnly(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_x33"));
        String secretish = "主轴过热报警怎么处理";
        h.call(MANUAL, Map.of("query", secretish, "topK", 3));
        String line = h.ledgerLines().get(0);
        JsonNode row = ToolTestKit.readTree(line);
        assertThat(row.path("argsSha256").asText()).matches("^[0-9a-f]{64}$");
        assertThat(row.path("paramCount").asInt()).isEqualTo(2);
        assertThat(line).doesNotContain(secretish); // 原文禁入台账
        assertThat(row.path("targetRef").asText()).isEqualTo("NA"); // 无可寻址资源键
        assertThat(row.path("actorUserId").asText()).isEqualTo("u_x33");
        assertThat(row.path("role").asText()).isEqualTo("ADMIN");
    }

    /** 冻结时钟（链时增量恒 0），直接返回 LongSupplier 供基座注入。 */
    private static java.util.function.LongSupplier frozen() {
        java.util.concurrent.atomic.AtomicLong base =
                new java.util.concurrent.atomic.AtomicLong(1_700_000_000_000L);
        return base::get;
    }
}
