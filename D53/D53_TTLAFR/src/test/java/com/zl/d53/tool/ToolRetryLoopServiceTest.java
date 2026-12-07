package com.zl.d53.tool;

import com.zl.d53.common.ResultCode;
import com.zl.d53.knowledge.retrieval.RetrievalException;
import com.zl.d53.tool.config.ToolProperties;
import com.zl.d53.tool.config.ToolRetryPolicy;
import com.zl.d53.tool.fault.FaultInjectingToolPortExecutor;
import com.zl.d53.tool.fault.FaultInjectingToolPortExecutor.Fault;
import com.zl.d53.tool.port.DataUnavailableException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T1–T10 服务级故障矩阵族（D53 §7 + §11 A8）。
 *
 * <p><b>断言落点</b>：真 {@link ToolInvokeService} 重试环 + 真 catalog/validator/台账 +
 * 真端口装饰器（{@link FaultInjectingToolPortExecutor}），无任何 mock 框架
 * （项目规则：禁以不匹配 Stub 制造假绿）。</p>
 *
 * <p><b>与 D45 的口径差异（必须显式改判，禁悄悄改绿）</b>：
 * {@code D45/D45_TC_PASM} 的 {@code ToolTimeoutTest} 断言「超时后端口调用计数恒 1」。
 * 本代只读面（{@code NONE/AUDIT_ONLY}）在 {@code maxAttempts>1} 时<b>允许</b>超时重投，
 * 故该断言只在「默认配置 {@code maxAttempts=1}」下继续成立——本类
 * {@link #t1DefaultPolicyIsByteEquivalentToPreChange()} 即该口径的在册替代证点；
 * D45 原件属前代冻结件，本轮不改（§8/L1）。</p>
 */
class ToolRetryLoopServiceTest {

    /** 快速臂统一用零退避（确定性时序，禁让回归靠 sleep 堆时间）。 */
    private static final ToolRetryPolicy FAST3 = ToolRetryPolicy.of(3, 0L, 0L);
    private static final ToolRetryPolicy FAST2 = ToolRetryPolicy.of(2, 0L, 0L);

    @AfterEach
    void cleanUp() {
        D53TestKit.signOut();
    }

    // ==================== T1 默认态＝改造前逐字等价 ====================

    @Test
    @DisplayName("T1 默认策略（maxAttempts=1）：离线故障一次即止、态码与改造前一致（④A 零变化）")
    void t1DefaultPolicyIsByteEquivalentToPreChange() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.always(null, Fault.OFFLINE);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), ToolRetryPolicy.DEFAULT)) {

            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("液压泵异响")));

            assertEquals(ToolStatus.UNSUPPORTED, r.status(), "离线映射必须落 UNSUPPORTED（既有码表）");
            assertEquals(ToolReasonCode.TOOL_DATA_UNAVAILABLE, r.reasonCode());
            assertEquals(1, port.callCount(), "默认配置下端口必须恰好调用 1 次（D45 口径的在册替代证点）");
            Map<String, Object> rec = h.lastRecord();
            assertEquals(1, D53TestKit.intOf(rec, "attemptCount"));
            assertEquals("OFFLINE", D53TestKit.str(rec, "faultKind"),
                    "默认态未启用重试 → 禁记 RETRY_EXHAUSTED（不得谎报已用尽）");
            assertTrue(h.service().retryPolicySnapshot().retryDisabled());
            assertEquals(1, h.service().effectiveMaxAttempts(ToolSideEffect.NONE));
            assertEquals(List.of(), r.items());
            assertEquals(1, h.ledgerLines().size(), "权威台账一次调用只 1 行（不因重试多记）");
        }
    }

    // ==================== T2 只读面受控重投 ====================

    @Test
    @DisplayName("T2 只读面 + 离线：maxAttempts=3 时端口恰好 3 次，台账仍 1 行，记录账 attemptCount=3")
    void t2ReadOnlyRetriesUpToCap() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.always(null, Fault.OFFLINE);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), FAST3)) {

            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("液压泵异响")));

            assertEquals(3, port.callCount(), "只读面离线属 allowlist 内故障，必须重投到上界");
            assertEquals(ToolStatus.UNSUPPORTED, r.status());
            assertEquals(ToolReasonCode.TOOL_DATA_UNAVAILABLE, r.reasonCode());
            assertEquals(3, D53TestKit.intOf(h.lastRecord(), "attemptCount"));
            assertEquals("RETRY_EXHAUSTED", D53TestKit.str(h.lastRecord(), "faultKind"),
                    "启用重试且用尽 → 记录账 faultKind 必须可辨");
            assertEquals(1, h.ledgerLines().size(), "重试不得放大权威台账行数（I5）");
            assertEquals(3, port.injectedCount(), "注入次数必须与真实调用次数同轨");
        }
    }

    @Test
    @DisplayName("T2b 退避序列真实生效：maxAttempts=2 + initial=120 → 总耗时 ≥ 120 ms 且 < 单工具超时×2")
    void t2bBackoffIsActuallyApplied() {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.always(null, Fault.OFFLINE);
        ToolRetryPolicy withBackoff = ToolRetryPolicy.of(2, 120L, 120L);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), withBackoff)) {

            long t0 = System.currentTimeMillis();
            h.service().invoke(D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));
            long spent = System.currentTimeMillis() - t0;

            assertEquals(2, port.callCount());
            assertTrue(spent >= 110, "退避未生效？实测=" + spent + " ms");
            assertTrue(spent < 3000, "退避被误当成第二次端口等待？实测=" + spent + " ms");
        }
    }

    @Test
    @DisplayName("T2c 第 2 次成功即停止重投（不得把成功当失败继续跑）")
    void t2cStopsAtFirstSuccess() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.stub(D53TestKit.rows(2), 1, Fault.OFFLINE);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), FAST3)) {

            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("液压泵异响")));

            assertEquals(2, port.callCount(), "第 1 次注入失败、第 2 次成功 → 必须停在 2");
            assertEquals(ToolStatus.OK, r.status());
            assertEquals(ToolReasonCode.TOOL_OK, r.reasonCode());
            assertEquals(2, r.items().size());
            Map<String, Object> rec = h.lastRecord();
            assertEquals(2, D53TestKit.intOf(rec, "attemptCount"));
            // <b>刻意的列语义</b>（§5.2 定稿）：{@code faultKind} 记的是「本次调用<b>遇到的</b>
            // 末次真实故障分类」，<b>不是</b>「最终结局」——最终结局另有 finalStatus/
            // finalReasonCode 两列承载。因此「重投一次后成功」必须留痕为
            // attemptCount=2 + faultKind=OFFLINE + finalStatus=OK，
            // 这正是本代主题「失败恢复」在观测面上唯一可查询的形态（清掉它就退化成
            // "看不出这次成功是否靠重试"）。RETRY_EXHAUSTED 只在重试被启用且真用尽时出现。
            assertEquals("OFFLINE", D53TestKit.str(rec, "faultKind"),
                    "恢复型故障必须留痕（成功结局不清空 faultKind，见本方法注释）");
            assertEquals("OK", D53TestKit.str(rec, "finalStatus"));
        }
    }

    // ==================== T3 写面绝对不重试（I1 红线）====================

    @Test
    @DisplayName("T3 写面 + maxAttempts=3：DB_WRITE 端口仍恰好调用 1 次（I1 绝对红线）")
    void t3WriteFaceNeverRetries() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.always(null, Fault.OFFLINE);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.DRAFT, port,
                D53TestKit.writeProps(3), FAST3)) {

            ToolExecutionResult r = h.service().invoke(D53TestKit.request(D53TestKit.DRAFT,
                    D53TestKit.draftArgs(D53TestKit.DEVICE, "D53-TTLAFR-T3", "2026-12-07T09:00:00Z")));

            assertEquals(1, port.callCount(),
                    "写面重试会造成重复落库/幂等键漂移——本代唯一红线，必须恒 1");
            assertEquals(ToolStatus.UNSUPPORTED, r.status());
            assertEquals("DB_WRITE", D53TestKit.str(h.lastRecord(), "sideEffect"));
            assertEquals(1, D53TestKit.intOf(h.lastRecord(), "attemptCount"));
            assertEquals("OFFLINE", D53TestKit.str(h.lastRecord(), "faultKind"),
                    "写面永不进入'用尽'语义");
            assertEquals(1, h.service().effectiveMaxAttempts(ToolSideEffect.DB_WRITE),
                    "策略层写面硬顶必须为 1");
        }
    }

    @Test
    @DisplayName("T3b 写面 + 超时故障同样不重投（TIMEOUT 在 DB_WRITE 档不可重试）")
    void t3bWriteTimeoutNotRetried() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.always(null, Fault.TIMEOUT);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.DRAFT, port,
                D53TestKit.writeProps(3), FAST3)) {

            ToolExecutionResult r = h.service().invoke(D53TestKit.request(D53TestKit.DRAFT,
                    D53TestKit.draftArgs(D53TestKit.DEVICE, "D53-TTLAFR-T3B", "2026-12-07T09:00:00Z")));

            assertEquals(1, port.callCount());
            assertEquals(ToolStatus.TIMEOUT, r.status());
            assertEquals(ToolReasonCode.TOOL_TIMEOUT, r.reasonCode());
            assertEquals("TIMEOUT", D53TestKit.str(h.lastRecord(), "faultKind"));
            assertEquals(1, D53TestKit.intOf(h.lastRecord(), "attemptCount"));
        }
    }

    // ==================== T4 结构性不可达不重投（KP3 口径保护）====================

    @Test
    @DisplayName("T4 DataUnavailableException＝数据面结构性不存在，即便 maxAttempts=3 也只调 1 次")
    void t4StructuralUnavailabilityNotRetried() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.always(null, Fault.DATA_UNAVAILABLE);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), FAST3)) {

            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));

            assertEquals(1, port.callCount(),
                    "重试一个'压根不存在的数据面'无意义，且会改掉 D45–D52 的 UNSUPPORTED 一次即止口径");
            assertEquals(ToolStatus.UNSUPPORTED, r.status());
            assertEquals(ToolReasonCode.TOOL_DATA_UNAVAILABLE, r.reasonCode());
            assertEquals("OFFLINE", D53TestKit.str(h.lastRecord(), "faultKind"));
            assertEquals(1, D53TestKit.intOf(h.lastRecord(), "attemptCount"));
        }
    }

    @Test
    @DisplayName("T4b 端口抛 DataUnavailableException 的异常类型即判据（同类文案的普通异常仍按离线重投）")
    void t4bTypedVsTextualOfflineAreDistinguished() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor textual =
                FaultInjectingToolPortExecutor.always(null, Fault.OFFLINE);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, textual,
                D53TestKit.readOnlyProps(), FAST3)) {
            h.service().invoke(D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));
            assertEquals(3, textual.callCount(), "文案型离线＝传输故障，允许重投");
        }
        AtomicInteger typedCalls = new AtomicInteger();
        // 单参 lambda＝实现 {@code execute(Map)}（双参面是 default 方法，服务侧调用它即委托过来），
        // 执行线程仍是 service 的虚拟线程 → 超时/异常分类路径与真实端口完全同轨。
        ToolInvokeService.ToolPortExecutor typed = args -> {
            typedCalls.incrementAndGet();
            throw new DataUnavailableException("该数据面在本仓不存在（结构性声明，KP3）");
        };
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, typed,
                D53TestKit.readOnlyProps(), FAST3)) {
            h.service().invoke(D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));
            assertEquals(1, typedCalls.get(), "类型化声明＝结构性缺席，不重投");
        }
    }

    // ==================== T5 故障形态×结局 参数化矩阵 ====================

    /**
     * §7 T5：逐故障形态断言「重试次数 / 对外态码 / 记录账 faultKind」三元组。
     *
     * @param fault          注入形态
     * @param expectedCalls  期望端口调用次数（maxAttempts=3 前提下）
     * @param status         期望对外状态
     * @param reason         期望对外码
     * @param expectedFault  期望记录账 faultKind
     */
    @ParameterizedTest(name = "T5 {0} → 调用{1}次 / {2} / {3} / faultKind={4}")
    @CsvSource({
            "OFFLINE,          3, UNSUPPORTED,  TOOL_DATA_UNAVAILABLE, RETRY_EXHAUSTED",
            "TIMEOUT,          3, TIMEOUT,      TOOL_TIMEOUT,          RETRY_EXHAUSTED",
            "RATE_LIMITED,     3, ERROR,        TOOL_UPSTREAM_ERROR,   RETRY_EXHAUSTED",
            "UPSTREAM_ERROR,   3, ERROR,        TOOL_UPSTREAM_ERROR,   RETRY_EXHAUSTED",
            "DUPLICATE,        1, ERROR,        TOOL_UPSTREAM_ERROR,   DUPLICATE",
            "DATA_UNAVAILABLE, 1, UNSUPPORTED,  TOOL_DATA_UNAVAILABLE, OFFLINE"
    })
    void t5FaultMatrix(Fault fault, int expectedCalls, ToolStatus status,
                       ToolReasonCode reason, String expectedFault) throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port = FaultInjectingToolPortExecutor.always(null, fault);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), FAST3)) {

            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("液压泵异响")));

            assertEquals(expectedCalls, port.callCount(), fault + " 的重投次数与授权矩阵不符");
            assertEquals(status, r.status(), fault + " 的对外状态不符");
            assertEquals(reason, r.reasonCode(), fault + " 的对外码不符");
            Map<String, Object> rec = h.lastRecord();
            assertEquals(expectedFault, D53TestKit.str(rec, "faultKind"), fault + " faultKind 不符");
            assertEquals(expectedCalls, D53TestKit.intOf(rec, "attemptCount"),
                    fault + " 记录账 attemptCount 必须等于真实调用数");
            assertEquals(status.name(), D53TestKit.str(rec, "finalStatus"));
            assertEquals(reason.code(), D53TestKit.str(rec, "finalReasonCode"),
                    "记录账的 finalReasonCode 与权威台账同源（同一 entry 取值）");
        }
    }

    @ParameterizedTest(name = "T5b 写面{0} 恒 1 次调用（I1 逐形态复核）")
    @CsvSource({"OFFLINE", "TIMEOUT", "RATE_LIMITED", "UPSTREAM_ERROR", "DUPLICATE", "DATA_UNAVAILABLE"})
    void t5bWriteFaceOneCallPerFault(Fault fault) {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port = FaultInjectingToolPortExecutor.always(null, fault);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.DRAFT, port,
                D53TestKit.writeProps(3), FAST3)) {
            h.service().invoke(D53TestKit.request(D53TestKit.DRAFT,
                    D53TestKit.draftArgs(D53TestKit.DEVICE, "D53-TTLAFR-T5B-" + fault.name(),
                            "2026-12-07T09:00:00Z")));
            assertEquals(1, port.callCount(), fault + " 下写面不得重投");
        }
    }

    // ==================== T6 越权不是故障（I7）====================

    @Test
    @DisplayName("T6 端口线程抛 AUTH_* → 走既有码表短路，不进重试判定（越权非故障）")
    void t6AuthDeniedShortCircuitsWithoutRetry() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        AtomicInteger calls = new AtomicInteger();
        ToolInvokeService.ToolPortExecutor port = args -> {
            calls.incrementAndGet();
            throw new RetrievalException(ResultCode.APPROVAL_FORBIDDEN,
                    "INJECTED AUTH_FORBIDDEN (D53 测试面)", "AUTH_FORBIDDEN");
        };
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), FAST3)) {

            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));

            assertEquals(1, calls.get(), "越权重试＝把权限判定当故障反复试探，禁（I7）");
            assertEquals(ToolStatus.DENIED, r.status());
            assertEquals(ToolReasonCode.TOOL_DENIED_SCOPE, r.reasonCode(),
                    "AUTH_FORBIDDEN 在非 query_ticket 工具上映射 SCOPE（冻结映射表）");
            Map<String, Object> rec = h.lastRecord();
            assertEquals(1, D53TestKit.intOf(rec, "attemptCount"));
            assertNull(D53TestKit.str(rec, "faultKind"), "越权不得记成故障分类");
            assertEquals("DENIED", D53TestKit.str(rec, "finalStatus"));
            assertEquals("DENY", h.ledgerLines().get(0).get("permissionDecision"),
                    "越权出口的权限轴必须是 DENY（与预算拒的 ALLOW 分列）");
        }
    }

    @Test
    @DisplayName("T6b 非 AUTH_ 前缀的 RetrievalException 不伪装成 DENIED（落 UPSTREAM_ERROR 且可重投）")
    void t6bNonAuthRetrievalIsUpstream() {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        AtomicInteger calls = new AtomicInteger();
        ToolInvokeService.ToolPortExecutor port = args -> {
            calls.incrementAndGet();
            throw new RetrievalException(ResultCode.AI_UNAVAILABLE,
                    "INJECTED 语料服务故障（非越权）", "RETRIEVAL_DOWN");
        };
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), FAST2)) {
            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));
            assertEquals(2, calls.get(), "非越权的语料故障按上游故障处理（可重投）");
            assertEquals(ToolStatus.ERROR, r.status());
            assertEquals(ToolReasonCode.TOOL_UPSTREAM_ERROR, r.reasonCode());
        }
    }

    // ==================== T7 四门拒绝不产生尝试（attemptCount=0）====================

    @ParameterizedTest(name = "T7 {0} 路径：端口零调用、记录账 attemptCount=0")
    @CsvSource({
            "NO_CONTEXT,   DENIED,       TOOL_DENIED_CONTEXT",
            "BAD_ARG,      ARGS_INVALID, TOOL_ARGS_INVALID",
            "UNKNOWN_TOOL, DENIED,       TOOL_UNKNOWN"
    })
    void t7PrePortRejectionsHaveNoAttempt(String arm, ToolStatus status, ToolReasonCode code)
            throws IOException {
        AtomicInteger calls = new AtomicInteger();
        ToolInvokeService.ToolPortExecutor port = args -> {
            calls.incrementAndGet();
            return List.of();
        };
        ToolInvocationRequest req = switch (arm) {
            case "BAD_ARG" -> D53TestKit.request(D53TestKit.MANUAL, Map.of()); // 缺 required=query
            case "UNKNOWN_TOOL" -> D53TestKit.request("peek_user_password", Map.of());
            default -> D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响"));
        };
        try (D53TestKit.Harness h = D53TestKit.harnessFor(
                "UNKNOWN_TOOL".equals(arm) ? "peek_user_password" : D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), FAST3)) {
            if (!"NO_CONTEXT".equals(arm)) {
                D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
            }
            ToolExecutionResult r = h.service().invoke(req);
            assertEquals(status, r.status(), arm + " 状态不符");
            assertEquals(code, r.reasonCode(), arm + " 码不符");
            assertEquals(0, calls.get(), arm + " 属四门拒绝，端口不得被调用");
            Map<String, Object> rec = h.lastRecord();
            assertEquals(0, D53TestKit.intOf(rec, "attemptCount"), "无尝试必须如实记 0，禁记 1");
            assertTrue(h.ledgerLines().size() >= 1);
        }
    }

    // ==================== T8 超时＝调用方放弃（I6 取证）====================

    @Test
    @DisplayName("T8a 默认策略超时：调用方 3 s 放弃，端口线程仍跑完（副作用未知，禁谎报无副作用）")
    void t8aTimeoutLeavesPortRunning() throws Exception {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.blocking(null, 4200L);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), ToolRetryPolicy.DEFAULT)) {

            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));

            assertEquals(ToolStatus.TIMEOUT, r.status());
            assertEquals(ToolReasonCode.TOOL_TIMEOUT, r.reasonCode());
            assertEquals(3000, r.timeoutMillis(), "响应面必须报声明超时（目录 spec），不是实际等待");
            assertTrue(r.elapsedMillis() >= 2900 && r.elapsedMillis() < 3600,
                    "等待量应落在声明超时附近，实测=" + r.elapsedMillis());
            assertEquals(1, port.callCount());
            awaitCounter(port::lateCompletedCount, 1, 3000);
            assertEquals(1, port.lateCompletedCount(),
                    "I6 核心证据：调用方已放弃，端口线程照常跑完 → 副作用未知");
            assertEquals(0, port.interruptReceivedCount(),
                    "CompletableFuture.cancel(true) 的 mayInterruptIfRunning 被忽略（不中断线程）");
            assertEquals("TIMEOUT", D53TestKit.str(h.lastRecord(), "faultKind"));
        }
    }

    @Test
    @DisplayName("T8d FIX-Q6：迟到完成必须在<b>生产侧</b>可观测（service 计数，不依赖测试注入器）")
    void t8dLateCompletionIsObservableOnProductionSide() throws Exception {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.blocking(null, 3600L);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), ToolRetryPolicy.DEFAULT)) {

            assertEquals(0L, h.service().portLateCompletionTotal(), "起点必须为 0，禁残留计数");
            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));
            assertEquals(ToolStatus.TIMEOUT, r.status());
            // 修复前：I6 只写在注释里，生产侧对"放弃后端口仍跑完"零观测面。
            // 修复后：service 自带计数（虚拟线程收尾时 gaveUp 已置位 → 计一次）。
            awaitCounter(() -> (int) Math.min(Integer.MAX_VALUE,
                    h.service().portLateCompletionTotal()), 1, 3000);
            assertEquals(1L, h.service().portLateCompletionTotal(),
                    "一次超时放弃＋一次端口完成＝恰好 1，禁多计（正常完成不得计入）");
        }
    }

    @Test
    @DisplayName("T8e FIX-Q6 负向：端口<b>按时</b>完成时迟到计数必须仍为 0（禁把正常调用记成未知副作用）")
    void t8eNormalCompletionIsNotCountedAsLate() {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL,
                FaultInjectingToolPortExecutor
                        .stub(D53TestKit.rows(1), 0,
                                FaultInjectingToolPortExecutor.Fault.NONE),
                D53TestKit.readOnlyProps(), ToolRetryPolicy.DEFAULT)) {
            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));
            assertEquals(ToolStatus.OK, r.status());
            assertEquals(0L, h.service().portLateCompletionTotal(),
                    "未放弃等待＝不存在迟到完成，计数必须保持 0");
        }
    }

    @Test
    @DisplayName("T8b 只读面超时重投（maxAttempts=2）：两次等待各自独立，链时不超发")
    void t8bTimeoutRetriedWithinChain() throws Exception {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.blocking(null, 4200L);
        long t0 = System.currentTimeMillis();
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), FAST2)) {

            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));

            long wall = System.currentTimeMillis() - t0;
            assertEquals(2, port.callCount(), "只读面超时属 allowlist，应重投 1 次");
            assertEquals(ToolStatus.TIMEOUT, r.status());
            assertTrue(wall < 9500,
                    "两次 3 s 等待 + 零退避应远小于链预算 10 s，实测=" + wall + " ms");
            assertTrue(r.elapsedMillis() >= 5900, "两次尝试的墙钟都应计入 elapsed，实测="
                    + r.elapsedMillis());
            awaitCounter(port::lateCompletedCount, 2, 4000);
            assertEquals(2, port.lateCompletedCount());
            assertEquals(2, D53TestKit.intOf(h.lastRecord(), "attemptCount"));
            assertEquals("RETRY_EXHAUSTED", D53TestKit.str(h.lastRecord(), "faultKind"));
        }
    }

    @Test
    @DisplayName("T8c 链剩余不足时按剩余量收紧等待（D50 T-B5-2 口径在重试环下仍成立）")
    void t8cChainRemainingTightensWait() {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.blocking(null, 2600L);
        ToolProperties props = D53TestKit.props(3, 0L, 0L, 3000, 1800, 8, 16, 60000L, 250L);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port, props, FAST3)) {
            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));
            assertEquals(ToolStatus.TIMEOUT, r.status());
            assertTrue(r.elapsedMillis() < 2600,
                    "链剩 1800 ms 必须把等待从 3000 收紧到剩余量，实测=" + r.elapsedMillis());
            assertEquals(3000, r.timeoutMillis(), "收紧只影响等待量，不改响应面声明值（data 键禁增）");
            assertEquals(1, port.callCount(), "链见底后不再重投（时间轴余量判据）");
        }
    }

    // ==================== T9 中断即止 ====================

    @Test
    @DisplayName("T9 端口等待期被中断：停止重投且重新置位中断状态（禁把'要求停止'变成'多跑几次'）")
    void t9InterruptStipsRetry() throws Exception {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        // 端口阻塞 2000 ms < 声明超时 3000 ms ⇒ 不中断本应成功；中断点落在 future.get 等待期。
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.blocking(null, 2000L);
        java.util.concurrent.atomic.AtomicReference<ToolExecutionResult> result =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<Throwable> failure =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean interruptReasserted = new java.util.concurrent.atomic.AtomicBoolean();
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), FAST3)) {
            Thread worker = new Thread(() -> {
                D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A)); // ThreadLocal 随线程
                try {
                    result.set(h.service().invoke(
                            D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响"))));
                } catch (Throwable t) {
                    failure.set(t);
                } finally {
                    // Java 惯例：吞掉 InterruptedException 的方法<b>必须重新置位</b>中断状态，
                    // 让调用方自己决定后续动作（"清除并继续跑"才是真正的隐患）。
                    interruptReasserted.set(Thread.currentThread().isInterrupted());
                    D53TestKit.signOut();
                }
            }, "d53-interrupt-arm");
            worker.start();
            Thread.sleep(400); // 让 worker 越过 acquire，进入 get 等待（400 ms ≪ 2000 ms 阻塞）
            worker.interrupt();
            worker.join(9000);

            assertNull(failure.get(), "中断不得让 invoke 抛出：" + failure.get());
            assertNotNull(result.get(), "worker 未在时限内返回，中断即止未生效");
            assertEquals(ToolStatus.ERROR, result.get().status(),
                    "中断结局沿用既有 ERROR 面（禁新增码义）");
            assertEquals(ToolReasonCode.TOOL_UPSTREAM_ERROR, result.get().reasonCode());
            assertEquals(1, port.callCount(), "中断后必须停止重投，实测=" + port.callCount());
            Map<String, Object> rec = h.lastRecord();
            assertEquals(1, D53TestKit.intOf(rec, "attemptCount"));
            assertEquals("UPSTREAM_ERROR", D53TestKit.str(rec, "faultKind"));
            assertEquals(1, h.ledgerLines().size());
            assertTrue(interruptReasserted.get(),
                    "service 吞 InterruptedException 后必须重新置位中断状态（Java 惯例，禁静默清除）");
            assertTrue(result.get().elapsedMillis() < 1800,
                    "应在 2 s 阻塞结束前就返回，实测=" + result.get().elapsedMillis());
        }
    }

    @Test
    @DisplayName("T9b 中断落在<b>取得许可</b>阶段：走既有预算闸语义 DENIED+TOOL_TIMEOUT，端口零调用（D50 口径未被我改动）")
    void t9bInterruptDuringAckeepsExistingGate() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        AtomicInteger calls = new AtomicInteger();
        ToolInvokeService.ToolPortExecutor port = args -> {
            calls.incrementAndGet();
            return List.of();
        };
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), FAST3)) {
            // 进入 invoke 前置中断位 ⇒ 首个可中断点 Semaphore.tryAcquire 即抛出
            Thread.currentThread().interrupt();
            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));
            boolean wasInterrupted = Thread.interrupted(); // 读并清位，避免污染后续用例
            assertTrue(wasInterrupted,
                    "预算闸捕获 InterruptedException 后必须重新置位（ToolBudgetGuard#acquire 既有纪律，本代未改）");
            assertEquals(0, calls.get(), "许可都没拿到，端口不得被调用");
            assertEquals(ToolStatus.DENIED, r.status(),
                    "取得许可失败＝既有预算闸拒绝语义（D50 在册），禁被本代改成 ERROR");
            assertEquals(ToolReasonCode.TOOL_TIMEOUT, r.reasonCode());
            assertEquals(0, D53TestKit.intOf(h.lastRecord(), "attemptCount"), "无尝试如实记 0");
        }
    }

    // ==================== T10 成功结局的记录账完整性 ====================

    @Test
    @DisplayName("T10 成功臂记录账 15 列齐备、时间戳非空、与台账 traceId/requestId 逐字相同（两账同源）")
    void t10SuccessRecordIsCompleteAndCrossAccountConsistent() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.stub(D53TestKit.rows(3), 0, Fault.NONE);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), FAST3)) {

            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("液压泵异响")));
            assertEquals(ToolStatus.OK, r.status());

            Map<String, Object> rec = h.lastRecord();
            assertEquals(List.of("traceId", "requestId", "toolName", "sideEffect", "attemptCount",
                            "firstAttemptAt", "lastAttemptEndAt", "elapsedMillis", "budgetGate",
                            "admitted", "perTurn", "chainUsedMillis", "faultKind", "finalStatus",
                            "finalReasonCode"),
                    List.copyOf(rec.keySet()), "执行记录账列序/列名是 §5.2 冻结口径，禁漂移");
            String traceId = String.valueOf(h.ledgerLines().get(0).get("traceId"));
            String requestId = String.valueOf(h.ledgerLines().get(0).get("requestId"));
            assertEquals(traceId, rec.get("traceId"), "两账必须同源可 JOIN");
            assertEquals(requestId, rec.get("requestId"));
            assertNotNull(D53TestKit.str(rec, "firstAttemptAt"), "成功臂必须有首次尝试时间");
            assertNotNull(D53TestKit.str(rec, "lastAttemptEndAt"));
            assertEquals(1, D53TestKit.intOf(rec, "attemptCount"));
            assertEquals(0, h.service().execRecordSkippedTotal(), "已挂载记录账不得计 skip");
        }
    }

    @Test
    @DisplayName("T10b 记录账未挂载：主链零阻断 + skip 计数如实递增（禁谎报零写入）")
    void t10bMissingLedgerIsCountedNotSilent() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.stub(D53TestKit.rows(1), 0, Fault.NONE);
        D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), ToolRetryPolicy.DEFAULT);
        h.service().attachExecutionRecordLedger(null);
        assertNull(h.service().execRecordFile(), "未挂载时诊断面必须返回 null（验收件据此记 NOT RUN）");

        ToolExecutionResult r = h.service().invoke(
                D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));

        assertEquals(ToolStatus.OK, r.status(), "观测账缺失禁阻断只读主链");
        assertEquals(1, h.service().execRecordSkippedTotal());
        assertEquals(0, h.recordLines().size());
        assertEquals(1, h.ledgerLines().size(), "权威台账照常写（两账互不依赖）");
    }

    @Test
    @DisplayName("T10c 记录账落点不可写：写失败可见且主链不阻断（禁静默）")
    void t10cUnwritableRecordSinkDoesNotBlock() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor port =
                FaultInjectingToolPortExecutor.stub(D53TestKit.rows(1), 0, Fault.NONE);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL, port,
                D53TestKit.readOnlyProps(), ToolRetryPolicy.DEFAULT)) {
            // 指向目录本身＝必然写失败（Files.writeString 对目录抛 IOException）
            h.service().attachExecutionRecordLedger(
                    new com.zl.d53.tool.audit.ToolExecutionRecordLedger(h.recordFile().getParent()));
            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));
            assertFalse(java.nio.file.Files.exists(h.recordFile()),
                    "落点是目录，记录文件不应被创建");
            assertEquals(ToolStatus.OK, r.status(), "审计副本写失败禁阻断业务返回");
            assertEquals(1, h.service().execRecordWriteFailedTotal(), "写失败必须计数可见（禁静默）");
            assertEquals(0, h.service().execRecordSkippedTotal(), "已挂载＝不计 skip，两者语义禁互洗");
            assertEquals(1, h.ledgerLines().size(), "权威台账不受观测账失败影响");
        }
    }

    // ==================== 辅助：有界轮询（禁裸 sleep 断言异步）====================

    private static void awaitCounter(java.util.function.IntSupplier supplier, int expected,
                                     long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline && supplier.getAsInt() < expected) {
            TimeUnit.MILLISECONDS.sleep(50);
        }
    }
}
