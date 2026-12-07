package com.zl.d54.tool.config;

import com.zl.d54.tool.ToolSideEffect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T6 族：重试策略取值与统一不等式（D53 任务书 §4 裁决二、§5.2、§9 族 T6）。
 *
 * <p>覆盖点：三键默认值与区间、越界即抛（I8）、退避序列与 clamp、
 * 写面硬顶、统一不等式的<b>边界两侧</b>（含"恰好相等必须放行"的 off-by-one 纪律）。</p>
 */
class ToolRetryPolicyTest {

    // ==================== 默认值与在册契约 ====================

    @Test
    @DisplayName("T6-1 默认 maxAttempts=1（与 matrix 在册「不重试」同口径，fail-closed）")
    void defaultsAreNoRetry() {
        assertEquals(1, ToolRetryPolicy.MAX_ATTEMPTS_DEFAULT, "默认必须为 1：matrix 逐行在册文案是不重试");
        assertEquals(500L, ToolRetryPolicy.INITIAL_BACKOFF_DEFAULT);
        assertEquals(2000L, ToolRetryPolicy.MAX_BACKOFF_DEFAULT);
        assertTrue(ToolRetryPolicy.DEFAULT.retryDisabled());
    }

    @Test
    @DisplayName("T6-2 区间常量冻结：1..3 / 0..5000 / 0..10000（对齐模型层 @Min(1)@Max(3)）")
    void rangesAreFrozen() {
        assertEquals(1, ToolRetryPolicy.MAX_ATTEMPTS_MIN);
        assertEquals(3, ToolRetryPolicy.MAX_ATTEMPTS_MAX);
        assertEquals(0L, ToolRetryPolicy.INITIAL_BACKOFF_MIN);
        assertEquals(5000L, ToolRetryPolicy.INITIAL_BACKOFF_MAX);
        assertEquals(0L, ToolRetryPolicy.MAX_BACKOFF_MIN);
        assertEquals(10000L, ToolRetryPolicy.MAX_BACKOFF_MAX);
        assertEquals(1, ToolRetryPolicy.DB_WRITE_ATTEMPTS_HARD_CAP);
    }

    @Test
    @DisplayName("T6-3 DEFAULT 实例与常量族同值（禁两处各写一套字面量，I9）")
    void defaultInstanceMatchesConstants() {
        assertEquals(ToolRetryPolicy.MAX_ATTEMPTS_DEFAULT, ToolRetryPolicy.DEFAULT.maxAttempts());
        assertEquals(ToolRetryPolicy.INITIAL_BACKOFF_DEFAULT, ToolRetryPolicy.DEFAULT.initialBackoffMillis());
        assertEquals(ToolRetryPolicy.MAX_BACKOFF_DEFAULT, ToolRetryPolicy.DEFAULT.maxBackoffMillis());
    }

    // ==================== 越界即抛（I8）====================

    @Test
    @DisplayName("T6-4 maxAttempts=0 越界抛 TOOL_CONFIG_INVALID")
    void attemptsBelowMinThrows() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ToolRetryPolicy.of(0, 500L, 2000L));
        assertTrue(e.getMessage().contains("TOOL_CONFIG_INVALID"));
        assertTrue(e.getMessage().contains("max-attempts"), "消息须点名键：" + e.getMessage());
    }

    @Test
    @DisplayName("T6-5 maxAttempts=4 越界抛（上界 3，禁与模型层口径分叉）")
    void attemptsAboveMaxThrows() {
        assertThrows(IllegalStateException.class, () -> ToolRetryPolicy.of(4, 500L, 2000L));
    }

    @Test
    @DisplayName("T6-6 initialBackoff 负值与超 5000 均拒")
    void initialBackoffBounds() {
        assertThrows(IllegalStateException.class, () -> ToolRetryPolicy.of(2, -1L, 2000L));
        assertThrows(IllegalStateException.class, () -> ToolRetryPolicy.of(2, 5001L, 10000L));
    }

    @Test
    @DisplayName("T6-7 maxBackoff 超 10000 拒（上界对齐模型层 maxBackoff=10s）")
    void maxBackoffAboveCeilingThrows() {
        assertThrows(IllegalStateException.class, () -> ToolRetryPolicy.of(2, 500L, 10001L));
    }

    @Test
    @DisplayName("T6-8 maxBackoff < initialBackoff 拒（退避反向裁剪是配置笔误，禁静默生效）")
    void maxBackoffBelowInitialThrows() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ToolRetryPolicy.of(3, 2000L, 500L));
        assertTrue(e.getMessage().contains("必须 >="), "消息须给修复方向：" + e.getMessage());
    }

    @Test
    @DisplayName("T6-9 区间两端点合法（含等号，禁 off-by-one）")
    void rangeEndpointsLegal() {
        assertEquals(1, ToolRetryPolicy.of(1, 0L, 0L).maxAttempts());
        assertEquals(3, ToolRetryPolicy.of(3, 5000L, 10000L).maxAttempts());
    }

    // ==================== sideEffect 分级上界 ====================

    @Test
    @DisplayName("T6-10 DB_WRITE 恒 1：配置为 3 也压不回写面（I1 第一道锁）")
    void dbWriteHardCapIgnoresConfig() {
        ToolRetryPolicy aggressive = ToolRetryPolicy.of(3, 0L, 0L);
        assertEquals(1, aggressive.effectiveMaxAttempts(ToolSideEffect.DB_WRITE),
                "写面自动重试=可能双写，绝对红线");
        assertEquals(1, ToolRetryPolicy.DEFAULT.effectiveMaxAttempts(ToolSideEffect.DB_WRITE));
    }

    @Test
    @DisplayName("T6-11 只读三面取配置值（NONE/AUDIT_ONLY/REMOTE_READ 同权）")
    void readOnlySidesTakeConfiguredValue() {
        ToolRetryPolicy three = ToolRetryPolicy.of(3, 0L, 0L);
        assertEquals(3, three.effectiveMaxAttempts(ToolSideEffect.NONE));
        assertEquals(3, three.effectiveMaxAttempts(ToolSideEffect.AUDIT_ONLY));
        assertEquals(3, three.effectiveMaxAttempts(ToolSideEffect.REMOTE_READ));
    }

    @Test
    @DisplayName("T6-12 配置越界值在策略层再夹一次（双保险，禁把 4 直接透传给环）")
    void configuredValueIsClampedEvenIfRecordBypassed() {
        // record 紧凑构造器已拦 4；此处验证夹取逻辑本身（用合法值 3 走夹取路径）
        assertEquals(3, ToolRetryPolicy.of(3, 0L, 0L).effectiveMaxAttempts(ToolSideEffect.NONE));
        assertFalse(ToolRetryPolicy.of(2, 0L, 0L).retryDisabled());
    }

    // ==================== 退避序列 ====================

    @Test
    @DisplayName("T6-13 退避序列 500→1000→2000 并在 maxBackoff 处 clamp")
    void exponentialBackoffSeries() {
        ToolRetryPolicy p = ToolRetryPolicy.of(3, 500L, 2000L);
        assertEquals(0L, p.backoffMillisBefore(1), "首次之前无退避");
        assertEquals(500L, p.backoffMillisBefore(2));
        assertEquals(1000L, p.backoffMillisBefore(3));
        assertEquals(2000L, p.backoffMillisBefore(4), "4 次位仍算：500<<2=2000，恰好等于上限");
        assertEquals(2000L, p.backoffMillisBefore(9), "深层位被 clamp，禁指数爆炸");
    }

    @Test
    @DisplayName("T6-14 initial=0 表示无退避（测试确定性臂），不是 bug 值")
    void zeroInitialMeansNoBackoff() {
        ToolRetryPolicy p = ToolRetryPolicy.of(3, 0L, 0L);
        assertEquals(0L, p.backoffMillisBefore(2));
        assertEquals(0L, p.backoffMillisBefore(3));
    }

    @Test
    @DisplayName("T6-15 移位溢出兜底（attempt 极大时返回上限而非负数）")
    void shiftOverflowGuarded() {
        long huge = ToolRetryPolicy.backoffFor(60, 5000L, 10000L);
        assertEquals(10000L, huge, "5000<<58 会溢出为 0/负，必须 clamp 到上限");
        assertTrue(huge >= 0L);
    }

    @Test
    @DisplayName("T6-16 Σbackoff 为真实序列上界（n=3 → 500+1000=1500，非线性 2×500）")
    void totalBackoffUsesRealSeries() {
        assertEquals(1500L, ToolRetryPolicy.totalBackoffMillis(3, 500L, 2000L));
        assertEquals(500L, ToolRetryPolicy.totalBackoffMillis(2, 500L, 2000L));
        assertEquals(0L, ToolRetryPolicy.totalBackoffMillis(1, 500L, 2000L));
    }

    // ==================== 统一不等式（§4 裁决二第 4 条）====================

    @Test
    @DisplayName("T6-17 默认态不等式成立：250+1×3000+0=3250 ≤ 10000")
    void inequalityHoldsForDefaults() {
        ToolRetryPolicy.validateBudgetInequality(250L, 3000, 1, 500L, 2000L, 10000L);
    }

    @Test
    @DisplayName("T6-18 n=2 合法：250+2×3000+500=6750 ≤ 10000（任务书示例逐字复算）")
    void inequalityAllowsTwoAttempts() {
        ToolRetryPolicy.validateBudgetInequality(250L, 3000, 2, 500L, 2000L, 10000L);
    }

    @Test
    @DisplayName("T6-19 n=3 越界即抛：250+3×3000+(500+1000)=10750 > 10000")
    void inequalityRejectsThreeAttemptsAtDefaultBudget() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ToolRetryPolicy.validateBudgetInequality(250L, 3000, 3, 500L, 2000L, 10000L));
        assertTrue(e.getMessage().contains("10750"), "消息须给实测最坏值：" + e.getMessage());
        assertTrue(e.getMessage().contains("chainBudget=10000"));
    }

    @Test
    @DisplayName("T6-20 边界含等号：worst 恰等于 chainBudget 必须放行（禁 off-by-one）")
    void inequalityBoundaryEqualIsLegal() {
        ToolRetryPolicy.validateBudgetInequality(250L, 3000, 2, 500L, 2000L, 6750L);
    }

    @Test
    @DisplayName("T6-21 边界外 1 ms 必拒：6751 > 6750")
    void inequalityOneOverBoundaryThrows() {
        assertThrows(IllegalStateException.class,
                () -> ToolRetryPolicy.validateBudgetInequality(250L, 3000, 2, 500L, 2000L, 6750L - 1L));
    }

    @Test
    @DisplayName("T6-22 chainBudget≤0 视为链时轴未启用，不等式不适用（与 Guard 同口径）")
    void inequalitySkippedWhenChainBudgetDisabled() {
        ToolRetryPolicy.validateBudgetInequality(250L, 3000, 3, 500L, 2000L, 0L);
        ToolRetryPolicy.validateBudgetInequality(250L, 3000, 3, 500L, 2000L, -1L);
    }

    @Test
    @DisplayName("T6-23 抬链预算后 n=3 合法（证明拒的是配置组合，不是 n=3 本身）")
    void inequalityAllowsThreeAttemptsWhenChainBudgetRaised() {
        ToolRetryPolicy.validateBudgetInequality(250L, 3000, 3, 500L, 2000L, 11000L);
    }

    @Test
    @DisplayName("T6-24 不等式内部先校三键区间（禁拿越界值算最坏耗时）")
    void inequalityValidatesRangesFirst() {
        assertThrows(IllegalStateException.class,
                () -> ToolRetryPolicy.validateBudgetInequality(250L, 3000, 9, 500L, 2000L, 100000L));
    }

    @Test
    @DisplayName("T6-25 toString 暴露 retryDisabled（日志面可读，禁只打数字）")
    void toStringCarriesDisabledFlag() {
        assertTrue(ToolRetryPolicy.DEFAULT.toString().contains("retryDisabled=true"));
        assertTrue(ToolRetryPolicy.of(2, 0L, 0L).toString().contains("maxAttempts=2"));
    }

    // ==================== FIX-Q3 / FIX-Q1 回归臂（缺陷扫描整改）====================

    @Test
    @DisplayName("Q3-1 clampAttempts 是唯一钳制口径：0→1、9→3、2→2（算式两项必须同 n，禁混用）")
    void clampAttemptsIsSingleSource() {
        assertEquals(1, ToolRetryPolicy.clampAttempts(0));
        assertEquals(1, ToolRetryPolicy.clampAttempts(1));
        assertEquals(2, ToolRetryPolicy.clampAttempts(2));
        assertEquals(3, ToolRetryPolicy.clampAttempts(3));
        assertEquals(3, ToolRetryPolicy.clampAttempts(9));
        assertEquals(1, ToolRetryPolicy.clampAttempts(-5));
    }

    @Test
    @DisplayName("Q3-2 totalBackoffMillis 对越界 n 与钳制后 n 同值（原实现 timeout 项按裸 n、退避项按钳制 n，口径分裂）")
    void backoffSumIsClampedConsistently() {
        // 3 次尝试的退避序列上界 = backoffFor(2) + backoffFor(3) = 500 + 1000 = 1500
        assertEquals(1500L, ToolRetryPolicy.totalBackoffMillis(3, 500L, 2000L));
        assertEquals(ToolRetryPolicy.totalBackoffMillis(3, 500L, 2000L),
                ToolRetryPolicy.totalBackoffMillis(9, 500L, 2000L),
                "n>3 不得凭空多算一段退避（静态方法可被绕过 validate 直接调用）");
        assertEquals(0L, ToolRetryPolicy.totalBackoffMillis(1, 500L, 2000L));
    }

    @Test
    @DisplayName("Q1-1 逐工具最坏链时：某工具 timeout 抬高后必须点名越界（全局不等式用 properties 值会漏判）")
    void perToolWorstCaseNamesOverrunningTool() {
        // 口径：worst_i = acquireWait(250) + n×timeout_i + Σbackoff(1..n-1)
        //       backoff(2)=500, backoff(3)=min(1000,2000)=1000 → Σ(3)=1500
        var tools = java.util.Map.<String, ToolRetryPolicy.AttemptCeiling>of(
                "fast_read_tool", new ToolRetryPolicy.AttemptCeiling(ToolSideEffect.AUDIT_ONLY, 1000),
                "slow_remote_tool", new ToolRetryPolicy.AttemptCeiling(ToolSideEffect.REMOTE_READ, 4000));
        // n=2：慢工具 worst = 250 + 2×4000 + 500 = 8750 ≤ 10000；快工具 250 + 2000 + 500 = 2750 → 均不越界
        assertTrue(ToolRetryPolicy.perToolWorstCaseViolations(250L, tools, 2, 500L, 2000L, 10000L)
                .isEmpty(), "n=2 时两个工具都应在预算内");
        // n=3：慢工具 worst = 250 + 3×4000 + 1500 = 13750 > 10000 → 点名；快工具 4750 仍安全
        var bad = ToolRetryPolicy.perToolWorstCaseViolations(250L, tools, 3, 500L, 2000L, 10000L);
        assertEquals(1, bad.size(), "只应有慢工具越界，实际=" + bad);
        assertTrue(bad.get(0).contains("slow_remote_tool"), "必须点名：" + bad);
        assertTrue(bad.get(0).contains("13750"), "必须给实测最坏值，禁只说越界：" + bad);
    }

    @Test
    @DisplayName("Q1-2 写面按 n_i=1 计入逐工具算式（即使全局配 n=3，写工具也只算一次超时）")
    void perToolWorstCaseRespectsWriteHardCap() {
        var tools = java.util.Map.<String, ToolRetryPolicy.AttemptCeiling>of(
                "create_ticket_draft", new ToolRetryPolicy.AttemptCeiling(ToolSideEffect.DB_WRITE, 3000));
        // 250 + 1×3000 + 0 = 3250 ≤ 10000
        assertTrue(ToolRetryPolicy.perToolWorstCaseViolations(250L, tools, 3, 500L, 2000L, 10000L)
                .isEmpty(), "写面恒 1，不得按 n=3 误判越界");
        // 写工具 timeout 抬到 10000：250 + 1×10000 = 10250 > 10000 → 仍应点名（与重试无关的真实链时问题）
        var slow = java.util.Map.<String, ToolRetryPolicy.AttemptCeiling>of(
                "create_ticket_draft", new ToolRetryPolicy.AttemptCeiling(ToolSideEffect.DB_WRITE, 10000));
        assertEquals(1, ToolRetryPolicy.perToolWorstCaseViolations(250L, slow, 3, 500L, 2000L, 10000L).size());
    }

    @Test
    @DisplayName("Q1-3 退化入参不炸：空表/链时未启用/null 档位（守卫侧禁因校验本身抛 NPE）")
    void perToolWorstCaseDegenerateInputs() {
        var tools = java.util.Map.<String, ToolRetryPolicy.AttemptCeiling>of(
                "t", new ToolRetryPolicy.AttemptCeiling(ToolSideEffect.NONE, 3000));
        assertTrue(ToolRetryPolicy.perToolWorstCaseViolations(250L, tools, 3, 500L, 2000L, 0L).isEmpty());
        assertTrue(ToolRetryPolicy.perToolWorstCaseViolations(250L, java.util.Map.of(), 3, 500L, 2000L, 100L).isEmpty());
        assertTrue(ToolRetryPolicy.perToolWorstCaseViolations(250L, null, 3, 500L, 2000L, 100L).isEmpty());
        var withNull = new java.util.LinkedHashMap<String, ToolRetryPolicy.AttemptCeiling>();
        withNull.put("nullCeiling", null);
        withNull.put("nullSideEffect", new ToolRetryPolicy.AttemptCeiling(null, 9999));
        assertTrue(ToolRetryPolicy.perToolWorstCaseViolations(250L, withNull, 3, 500L, 2000L, 100L).isEmpty(),
                "不在册的档位交由契约对账面判，本式不猜");
    }
}
