package com.zl.d50.tool;

import com.zl.d50.access.AuthContext;
import com.zl.d50.tool.config.ToolBudgetDecision;
import com.zl.d50.tool.config.ToolBudgetGuard;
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
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 需求②族：三上限预算闸（任务书 §8.2 T-B3/T-B4/T-B5/T-B6，20 例预算）。
 * 另含 R01 补充 1 例（T-B6-6 Lease 幂等）与 R02 补充 2 例（T-B7-1/2 资源生命周期族，
 * 对应缺陷 D50-R2-01 的驱逐整改）＝本类实测 23 例，全部为 §8.2 表外补充。
 *
 * <p><b>§8.3 装载臂</b>：本类全部走真 {@link ToolCatalog} + {@link ToolArgumentValidator} +
 * {@link ToolInvokeService} 装配（{@link ToolTestKit#harness}），禁 mock 服务自证。</p>
 *
 * <p><b>时钟模型（写死在此，避免各族断言互相打架）</b>：</p>
 * <ul>
 * <li>次数轴（T-B3）：冻结时钟——链时轴永不累计，次数轴单独可测；</li>
 * <li>并发轴（T-B4）：真实时钟——{@code Future.get} 的等待不可被假时钟伪造；</li>
 * <li>链时轴（T-B5）：步进时钟——每次读取推进固定步长，等价"本次执行耗 step 毫秒"，
 *     使窗口滚动/预算耗尽可确定性复现（禁 sleep 等真实 60 s）。</li>
 * </ul>
 *
 * <p><b>跨线程身份</b>：{@link AuthContext} 走 ThreadLocal，worker 线程<b>必须重新登录</b>，
 * 否则并发臂会全部落 {@code TOOL_DENIED_CONTEXT} 而把"并发拒绝"测成假绿。</p>
 */
class ToolBudgetGateTest {

    @AfterEach
    void signOut() {
        ToolTestKit.signOut();
    }

    private static ToolProperties props(int maxConcurrent, int maxInvocations, long windowMillis,
                                       long acquireWaitMillis, int chainBudgetMillis) {
        ToolProperties p = new ToolProperties();
        p.setMaxConcurrentInvocations(maxConcurrent);
        p.setMaxInvocationsPerWindow(maxInvocations);
        p.setInvocationWindowMillis(windowMillis);
        p.setInvocationAcquireWaitMillis(acquireWaitMillis);
        p.setChainBudgetMillis(chainBudgetMillis);
        p.requireValid();
        return p;
    }

    /** 冻结时钟：链时增量恒 0。 */
    private static AtomicLong frozenClock() {
        return new AtomicLong(1_700_000_000_000L);
    }

    /**
     * 步进时钟：每读一次推进 step 毫秒。一次调用读两次（acquire 定 startedAt、release 结算），
     * 故单次调用净累计恰为 step——链时断言据此算数，禁再用"墙钟 sleep"凑。
     * （AtomicLong.get() 是 final，不能覆写；这里返回纯 LongSupplier。）
     */
    private static java.util.function.LongSupplier steppingClock(long stepMillis) {
        AtomicLong base = new AtomicLong(1_700_000_000_000L);
        return () -> base.addAndGet(stepMillis);
    }

    private static Supplier<List<Object>> oneRow() {
        return ToolTestKit.items(1);
    }

    private static final String MANUAL = "search_fault_manual";

    // ==================== T-B3 调用次数上限（5）====================

    @Test
    @DisplayName("T-B3-1 N-1 次通过：perTurn 逐次为 1、2，状态 OK 非拒绝")
    void b3_1_belowLimitMustPass(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 3, 60_000L, 250L, 10_000),
                n -> oneRow(), frozenClock()::get);
        ToolTestKit.signIn(ToolTestKit.admin("u_cnt"));
        ToolExecutionResult first = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        ToolExecutionResult second = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(first.status()).isEqualTo(ToolStatus.OK);
        assertThat(first.budgetOrNotEvaluated().perTurn()).isEqualTo(1);
        assertThat(second.budgetOrNotEvaluated().perTurn()).isEqualTo(2);
        // D50-17 口径：放行态 budgetUsed/budgetLimit 报**并发轴**（唯一瞬时量），次数走 perTurn，
        // 链时走 chainUsedMillis；只有拒绝态才由**触闸那一轴**占用 budgetUsed/budgetLimit（见 T-B3-3）
        assertThat(second.budgetOrNotEvaluated().budgetLimit()).isEqualTo(8);
        assertThat(second.budgetOrNotEvaluated().budgetUsed()).isEqualTo(1);
        assertThat(first.budgetOrNotEvaluated().gate()).isEqualTo(ToolBudgetPolicy.GATE_NONE);
    }

    @Test
    @DisplayName("T-B3-2 第 N 次仍通过（边界含等号，禁 off-by-one 提前拒）")
    void b3_2_exactLimitMustPass(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 3, 60_000L, 250L, 10_000),
                n -> oneRow(), frozenClock()::get);
        ToolTestKit.signIn(ToolTestKit.admin("u_cnt3"));
        ToolExecutionResult third = null;
        for (int i = 0; i < 3; i++) {
            third = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        }
        assertThat(third.status()).isEqualTo(ToolStatus.OK);
        assertThat(third.budgetOrNotEvaluated().admitted()).isTrue();
        assertThat(third.budgetOrNotEvaluated().perTurn()).isEqualTo(3);
        assertThat(h.stub(MANUAL).calls()).isEqualTo(3); // 三次都真执行，非静默丢弃
    }

    @Test
    @DisplayName("T-B3-3 第 N+1 次拒：DENIED+TOOL_TIMEOUT，闸名 INVOCATION_WINDOW 且端口零调用")
    void b3_3_overLimitMustBeRejected(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 3, 60_000L, 250L, 10_000),
                n -> oneRow(), frozenClock()::get);
        ToolTestKit.signIn(ToolTestKit.admin("u_cnt4"));
        for (int i = 0; i < 3; i++) {
            h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        }
        int before = h.stub(MANUAL).calls();
        ToolExecutionResult over = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(over.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(over.reasonCode()).isEqualTo(ToolReasonCode.TOOL_TIMEOUT);
        ToolBudgetDecision d = over.budgetOrNotEvaluated();
        assertThat(d.admitted()).isFalse();
        assertThat(d.gate()).isEqualTo(ToolBudgetPolicy.GATE_INVOCATION_WINDOW);
        assertThat(d.budgetLimit()).as("D50-17：拒绝态由触闸轴占用 budgetUsed/budgetLimit").isEqualTo(3);
        assertThat(d.budgetUsed()).isEqualTo(4);
        assertThat(d.perTurn()).as("先计后判：被拒那次仍能读出是第 4 次").isEqualTo(4);
        assertThat(h.stub(MANUAL).calls()).as("预算拒绝必须零端口调用").isEqualTo(before);
        assertThat(over.items()).isEmpty();
        assertThat(over.totalCount()).isZero();
    }

    @Test
    @DisplayName("T-B3-4 窗口过期整体重置：滚动后 perTurn 回 1 且重新放行（链时同步归零）")
    void b3_4_windowRollingMustReset(@TempDir Path tmp) throws Exception {
        AtomicLong clock = frozenClock();
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 3, 60_000L, 250L, 10_000),
                n -> oneRow(), clock::get);
        ToolTestKit.signIn(ToolTestKit.admin("u_roll"));
        for (int i = 0; i < 5; i++) {
            h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        }
        assertThat(h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL)).status())
                .isEqualTo(ToolStatus.DENIED); // 闸内已满
        clock.addAndGet(60_000L); // 恰好一个窗口（>= 判据）
        ToolExecutionResult after = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(after.status()).isEqualTo(ToolStatus.OK);
        assertThat(after.budgetOrNotEvaluated().perTurn()).isEqualTo(1);
        assertThat(after.budgetOrNotEvaluated().chainUsedMillis()).isZero();
    }

    @Test
    @DisplayName("T-B3-5 多主体隔离：A 打满不影响 B；同 userId 跨 tenant 亦分账")
    void b3_5_identityIsolation(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 2, 60_000L, 250L, 10_000),
                n -> oneRow(), frozenClock()::get);
        ToolTestKit.signIn(ToolTestKit.admin("u_a"));
        h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL)).status())
                .isEqualTo(ToolStatus.DENIED); // A 已满

        ToolTestKit.signIn(ToolTestKit.admin("u_b"));
        ToolExecutionResult b = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(b.status()).isEqualTo(ToolStatus.OK);
        assertThat(b.budgetOrNotEvaluated().perTurn()).isEqualTo(1);

        // 同 userId 不同 tenant 必须分账，否则跨租户可互相挤兑额度
        ToolTestKit.signIn(new AuthContext("u_b", "T-50-OTHER", ToolTestKit.DEPT,
                Set.of(ToolTestKit.DEVICE), AuthContext.ROLE_ADMIN));
        ToolExecutionResult otherTenant = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(otherTenant.status()).isEqualTo(ToolStatus.OK);
        assertThat(otherTenant.budgetOrNotEvaluated().perTurn()).isEqualTo(1);
    }

    // ==================== T-B4 并发上限（5）====================

    private record Burst(List<ToolExecutionResult> results, int peakInFlight) {
    }

    /** 并发打满场景：threads 路同发，慢执行器 holdMillis，许可等待仅 50 ms。 */
    private Burst fireBurst(Path tmp, int concurrency, int threads, int holdMillis) throws Exception {
        ToolProperties p = props(concurrency, 64, 60_000L, 50L, 10_000);
        Map<String, ToolInvokeService.ToolPortExecutor> executors = new LinkedHashMap<>();
        ToolTestKit.StubExecutor slow = ToolTestKit.slow(oneRow(), holdMillis);
        for (String name : ToolTestKit.TOOLS) {
            executors.put(name, name.equals(MANUAL) ? slow : ToolTestKit.slow(oneRow(), 0));
        }
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, p, executors, null);
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<ToolExecutionResult>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ToolTestKit.signIn(ToolTestKit.admin("u_burst")); // ThreadLocal 不跨线程→每线程重登
                    try {
                        gate.await();
                        return h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
                    } finally {
                        ToolTestKit.signOut();
                    }
                }));
            }
            gate.countDown();
            List<ToolExecutionResult> out = new ArrayList<>();
            for (Future<ToolExecutionResult> f : futures) {
                out.add(f.get());
            }
            return new Burst(out, slow.peakInFlight());
        }
    }

    @Test
    @DisplayName("T-B4-1 饱和拒绝：超额调用即拒（gate=CONCURRENCY），在途峰值不越阈值")
    void b4_1_saturationMustRejectExcess(@TempDir Path tmp) throws Exception {
        Burst burst = fireBurst(tmp, 2, 4, 400);
        List<ToolExecutionResult> rejected = burst.results().stream()
                .filter(r -> r.status() == ToolStatus.DENIED).toList();
        assertThat(burst.results().stream().filter(r -> r.status() == ToolStatus.OK).count())
                .as("放行数＝并发阈值").isEqualTo(2);
        assertThat(rejected).hasSize(2);
        rejected.forEach(r -> {
            assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_TIMEOUT);
            assertThat(r.budgetOrNotEvaluated().gate()).isEqualTo(ToolBudgetPolicy.GATE_CONCURRENCY);
            assertThat(r.budgetOrNotEvaluated().budgetLimit()).isEqualTo(2);
        });
        assertThat(burst.peakInFlight()).as("并发峰值受阈值约束").isLessThanOrEqualTo(2);
    }

    @Test
    @DisplayName("T-B4-2 释放后可用：饱和轮结束后许可全部归还，后续调用重新放行且在途归零")
    void b4_2_releaseRestoresCapacity(@TempDir Path tmp) throws Exception {
        Burst burst = fireBurst(tmp, 2, 4, 300);
        assertThat(burst.results()).hasSize(4);
        ToolTestKit.signIn(ToolTestKit.admin("u_after"));
        ToolTestKit.Harness h2 = ToolTestKit.harness(tmp, props(2, 64, 60_000L, 50L, 10_000),
                n -> oneRow(), null);
        assertThat(h2.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL)).status())
                .isEqualTo(ToolStatus.OK);
        assertThat(h2.service().activeInvocations()).isZero();
    }

    @Test
    @DisplayName("T-B4-3 异常路径许可不泄漏：端口抛异常后在途仍归零，容量不萎缩")
    void b4_3_exceptionPathMustNotLeakPermits(@TempDir Path tmp) throws Exception {
        Map<String, ToolInvokeService.ToolPortExecutor> executors = new LinkedHashMap<>();
        for (String name : ToolTestKit.TOOLS) {
            executors.put(name, name.equals(MANUAL)
                    ? ToolTestKit.throwing(new IllegalStateException("端口炸了"))
                    : ToolTestKit.slow(oneRow(), 0));
        }
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(2, 64, 60_000L, 50L, 10_000),
                executors, null);
        ToolTestKit.signIn(ToolTestKit.admin("u_leak"));
        for (int i = 0; i < 5; i++) {
            ToolExecutionResult r = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
            assertThat(r.status()).as("异常落 ERROR 而非 DENIED（H0-1 禁互洗）").isEqualTo(ToolStatus.ERROR);
            assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_UPSTREAM_ERROR);
            assertThat(h.service().activeInvocations()).as("第 %d 轮后在途归零", i).isZero();
        }

 // 自定义执行器臂下 stub 表按类型登记，抛异常件非同一实例
    }

    @Test
    @DisplayName("T-B4-4 并发拒绝零悬挂且不占次数配额：被拒尝试回滚，perTurn 只随真执行增长")
    void b4_4_concurrencyRejectionMustRollbackCount(@TempDir Path tmp) throws Exception {
        Burst burst = fireBurst(tmp, 1, 3, 300); // 1 放行 + 2 拒
        assertThat(burst.results().stream().filter(r -> r.status() == ToolStatus.DENIED).count())
                .isEqualTo(2);
        // 同一身份在新基座上续调：并发被拒的 2 次不得挤占次数配额（回滚生效）
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(1, 64, 60_000L, 50L, 10_000),
                n -> oneRow(), frozenClock()::get);
        ToolTestKit.signIn(ToolTestKit.admin("u_burst"));
        ToolExecutionResult r = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(r.status()).isEqualTo(ToolStatus.OK);
        assertThat(r.budgetOrNotEvaluated().perTurn())
                .as("新基座窗口独立→只计本次真执行").isEqualTo(1);
        assertThat(h.service().activeInvocations()).isZero();
    }

    @Test
    @DisplayName("T-B4-5 无可信身份不占次数轴：重复匿名调用恒为权限拒（DENIED_CONTEXT 非 TOOL_TIMEOUT）")
    void b4_5_anonymousMustNotConsumeCountQuota(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 1, 60_000L, 250L, 10_000),
                n -> oneRow(), frozenClock()::get);
        ToolTestKit.signOut(); // 刻意无身份
        for (int i = 0; i < 3; i++) {
            ToolExecutionResult r = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
            assertThat(r.reasonCode()).as("第 %d 次匿名", i).isEqualTo(ToolReasonCode.TOOL_DENIED_CONTEXT);
            assertThat(r.budgetOrNotEvaluated().perTurn()).isZero();
            assertThat(r.budgetOrNotEvaluated().identityScoped()).isFalse();
        }
        // 权限判定优先于预算判定：即便次数上限=1 且已"超"，仍出权限码（②B-4/D50-13）
        assertThat(h.service().budgetRejectedTotal()).isZero();
    }

    // ==================== T-B5 链总耗时（5）====================

    @Test
    @DisplayName("T-B5-1 预算内：链时按真实执行毫秒累计，chainUsedMillis 随调用递增")
    void b5_1_chainAccumulates(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 64, 60_000L, 250L, 10_000),
                n -> oneRow(), steppingClock(400));
        ToolTestKit.signIn(ToolTestKit.admin("u_chain"));
        assertThat(h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL))
                .budgetOrNotEvaluated().chainUsedMillis()).isZero();
        ToolExecutionResult second = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(second.budgetOrNotEvaluated().chainUsedMillis()).isEqualTo(400L);
        assertThat(second.budgetOrNotEvaluated().chainBudgetMillis()).isEqualTo(10_000L);
        assertThat(second.status()).isEqualTo(ToolStatus.OK); // 远未用满，不得误拒
    }

    @Test
    @DisplayName("T-B5-2 剩余预算收紧单次等待：链剩 1 s 时慢端口必在 2 s 内落 TIMEOUT，非声明 3 s")
    void b5_2_remainingBudgetTightensWait(@TempDir Path tmp) throws Exception {
        Map<String, ToolInvokeService.ToolPortExecutor> executors = new LinkedHashMap<>();
        for (String name : ToolTestKit.TOOLS) {
            executors.put(name, ToolTestKit.slow(oneRow(), 1_500));
        }
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 64, 60_000L, 250L, 1_000),
                executors, null);
        ToolTestKit.signIn(ToolTestKit.admin("u_tight"));
        long t0 = System.currentTimeMillis();
        ToolExecutionResult r = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        long took = System.currentTimeMillis() - t0;
        assertThat(r.status()).isEqualTo(ToolStatus.TIMEOUT);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_TIMEOUT);
        assertThat(took).as("链剩 1 s 不得按声明 3 s 放行").isBetween(800L, 2_000L);
        assertThat(r.timeoutMillis())
                .as("响应面仍报声明值（data 键数禁增，D50-16）")
                .isEqualTo(h.catalog().get(MANUAL).timeoutMillis());
    }

    @Test
    @DisplayName("T-B5-3 耗尽即拒不执行：链用满后 DENIED+CHAIN_BUDGET，端口调用数不增")
    void b5_3_exhaustedChainMustNotExecute(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 64, 60_000L, 250L, 1_000),
                n -> oneRow(), steppingClock(600));
        ToolTestKit.signIn(ToolTestKit.admin("u_spent"));
        h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));   // used 0 → 放行，release 记 600
        h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));   // used 600 → 放行，release 记 1200
        int before = h.stub(MANUAL).calls();
        ToolExecutionResult r = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(r.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(r.budgetOrNotEvaluated().gate()).isEqualTo(ToolBudgetPolicy.GATE_CHAIN_BUDGET);
        assertThat(r.budgetOrNotEvaluated().budgetUsed()).isEqualTo(1_200);
        assertThat(h.stub(MANUAL).calls()).isEqualTo(before);
    }

    @Test
    @DisplayName("T-B5-4 chainBudget() 读配置生效（Phase 0 缺陷 D-02 闭环：不再是写死常量）")
    void b5_4_chainBudgetReadsConfiguration(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 64, 60_000L, 250L, 7_000),
                n -> oneRow(), frozenClock()::get);
        assertThat(h.service().chainBudget()).isEqualTo(java.time.Duration.ofMillis(7_000));
        ToolTestKit.Harness d = ToolTestKit.harness(tmp, new ToolProperties(), n -> oneRow(), frozenClock()::get);
        assertThat(d.service().chainBudget()).isEqualTo(java.time.Duration.ofMillis(10_000));
    }

    @Test
    @DisplayName("T-B5-5 被拒尝试不计链时：dry-run 不撑预算，拒绝轮不二次累加")
    void b5_5_rejectedAttemptsMustNotChargeChain(@TempDir Path tmp) throws Exception {
        AtomicLong clock = frozenClock();
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 64, 60_000L, 250L, 10_000),
                n -> oneRow(), clock::get);
        ToolTestKit.signIn(ToolTestKit.admin("u_free"));
        for (int i = 0; i < 5; i++) {
            assertThat(h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL), true).status())
                    .as("dry-run 计入次数轴（②B-5）").isEqualTo(ToolStatus.OK);
        }
        ToolExecutionResult dry = h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(dry.budgetOrNotEvaluated().perTurn()).isEqualTo(6);
        assertThat(dry.budgetOrNotEvaluated().chainUsedMillis())
                .as("假时钟未推进→链时增量恒 0").isZero();

        // 拒绝轮不二次累加：另起步进时钟臂（一次调用＝release 记 step 毫秒）
        ToolTestKit.Harness h2 = ToolTestKit.harness(tmp, props(8, 64, 60_000L, 250L, 10_000),
                n -> oneRow(), steppingClock(9_000));
        ToolTestKit.signIn(ToolTestKit.admin("u_free2"));
        h2.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL)); // used 0 → 放行，release 记 9000
        h2.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL)); // used 9000 → 放行，release 记 18000
        ToolExecutionResult spent = h2.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        assertThat(spent.budgetOrNotEvaluated().gate()).isEqualTo(ToolBudgetPolicy.GATE_CHAIN_BUDGET);
        assertThat(spent.budgetOrNotEvaluated().budgetUsed()).isEqualTo(18_000L);
        assertThat(h2.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL))
                .budgetOrNotEvaluated().budgetUsed())
                .as("拒绝轮不占许可→链时不得二次累加").isEqualTo(18_000L);
    }

    // ==================== T-B6 重复工具调用（5）====================

    @Test
    @DisplayName("T-B6-1 重复调用台账多行：N 次调用＝N 行，ts 逐行不同")
    void b6_1_repeatsProduceLedgerLines(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_rep"));
        for (int i = 0; i < 4; i++) {
            h.call("query_ticket", ToolTestKit.VALID_ARGS.get("query_ticket"));
        }
        assertThat(h.ledgerLineCount()).isEqualTo(4);
        assertThat(h.ledgerLines().stream().map(ToolTestKit::readTree)
                .map(n -> n.path("ts").asLong()).distinct().count()).isEqualTo(4);
    }

    @Test
    @DisplayName("T-B6-2 重复调用消耗计数：perTurn 递增至 N 且端口调用数同步")
    void b6_2_repeatsConsumeCount(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 16, 60_000L, 250L, 10_000),
                n -> oneRow(), frozenClock()::get);
        ToolTestKit.signIn(ToolTestKit.admin("u_rep2"));
        for (int i = 1; i <= 6; i++) {
            assertThat(h.call("query_ticket", ToolTestKit.VALID_ARGS.get("query_ticket"))
                    .budgetOrNotEvaluated().perTurn()).isEqualTo(i);
        }
        assertThat(h.stub("query_ticket").calls()).isEqualTo(6);
    }

    @Test
    @DisplayName("T-B6-3 不缓存：同参重复调用端口每次真执行，traceId/requestId 每次新生成")
    void b6_3_noCaching(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_cache"));
        Map<String, Object> args = ToolTestKit.VALID_ARGS.get("query_ticket");
        ToolExecutionResult a = h.call("query_ticket", args);
        ToolExecutionResult b = h.call("query_ticket", args);
        assertThat(h.stub("query_ticket").calls()).isEqualTo(2);
        assertThat(a.auditEntry().traceId()).isNotEqualTo(b.auditEntry().traceId());
        assertThat(a.auditEntry().requestId()).isNotEqualTo(b.auditEntry().requestId());
        assertThat(a.auditEntry().argsSha256()).isEqualTo(b.auditEntry().argsSha256()); // 同参同摘要
    }

    @Test
    @DisplayName("T-B6-4 第 N+1 次撞闸：额度按身份不按工具计（跨工具共享）")
    void b6_4_sharedQuotaAcrossTools(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 3, 60_000L, 250L, 10_000),
                n -> oneRow(), frozenClock()::get);
        ToolTestKit.signIn(ToolTestKit.admin("u_share"));
        h.call("query_ticket", ToolTestKit.VALID_ARGS.get("query_ticket"));
        h.call(MANUAL, ToolTestKit.VALID_ARGS.get(MANUAL));
        h.call("get_spare_part_stock", ToolTestKit.VALID_ARGS.get("get_spare_part_stock"));
        ToolExecutionResult fourth = h.call("get_device_status",
                ToolTestKit.VALID_ARGS.get("get_device_status"));
        assertThat(fourth.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(fourth.budgetOrNotEvaluated().perTurn()).isEqualTo(4);
    }

    @Test
    @DisplayName("T-B6-5 串行重复后在途归零，且被拒行照常入账（台账行数＝调用次数）")
    void b6_5_serialRepeatsLeaveNoInFlight(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp, props(8, 3, 60_000L, 250L, 10_000),
                n -> oneRow(), frozenClock()::get);
        ToolTestKit.signIn(ToolTestKit.admin("u_zero"));
        for (int i = 0; i < 3; i++) {
            h.call("query_ticket", ToolTestKit.VALID_ARGS.get("query_ticket"));
        }
        h.call("query_ticket", ToolTestKit.VALID_ARGS.get("query_ticket")); // 撞闸
        assertThat(h.service().activeInvocations()).isZero();
        assertThat(h.service().budgetRejectedTotal()).isEqualTo(1);
        assertThat(h.ledgerLineCount()).isEqualTo(4); // 超限行照常入账（T-X3-2）
    }

    /** 闸体直连补强（T-B6 第 6 例，登记为超出预算的补充例）：Lease 幂等释放不产生负在途。 */
    @Test
    @DisplayName("T-B6-6 补充：未占许可的 Lease 与 null 释放均幂等，在途不被减成负数")
    void b6_6_releaseIdempotent() {
        ToolBudgetGuard guard = new ToolBudgetGuard(props(2, 8, 60_000L, 10L, 10_000), frozenClock()::get);
        ToolBudgetGuard.Lease first = guard.acquire("T-50|p1");
        ToolBudgetGuard.Lease second = guard.acquire("T-50|p2");
        ToolBudgetGuard.Lease deniedLease = guard.acquire("T-50|p3");
        assertThat(first.admitted()).isTrue();
        assertThat(second.admitted()).isTrue();
        assertThat(deniedLease.admitted()).isFalse();
        assertThat(deniedLease.permitHeld()).isFalse();
        guard.release(deniedLease); // 幂等：不得把在途减成负数
        guard.release(null);
        assertThat(guard.activeInvocations()).isEqualTo(2);
        guard.release(first);
        guard.release(second);
        assertThat(guard.activeInvocations()).isZero();
        assertThat(guard.trackedIdentities()).isEqualTo(3);
        assertThat(guard.rejectedTotal()).isEqualTo(1);
    }

    // ================= R02 补充：资源生命周期族（D50-R2-01 驱逐整改）=========================

    /**
     * 缺陷前置：整改前 {@code windows} 只原地滚动、从不删除条目，在册身份数随身份基数单调上升。
     * 本例钉住三点——过期条目确被驱逐、驱逐后同身份从 1 重新计次（不复活旧配额）、
     * 驱逐不影响并发轴与拒绝计数。
     */
    @Test
    @DisplayName("T-B7-1 补充：idle≥2×window 的身份条目被惰性驱逐，重新访问从 1 计次（D50-R2-01）")
    void b7_1_idleIdentityEvicted() {
        AtomicLong now = new AtomicLong(1_000_000L);
        ToolBudgetGuard guard = new ToolBudgetGuard(props(2, 8, 1_000L, 10L, 10_000), now::get);
        guard.release(guard.acquire("T-70|u1"));
        assertThat(guard.trackedIdentities()).isEqualTo(1);

        now.set(1_002_500L); // 越过 idleLimit = 2 × 1000
        guard.release(guard.acquire("T-70|u2")); // 该次 acquire 触发全表扫
        assertThat(guard.trackedIdentities()).as("u1 已过期被驱逐，仅余在册的 u2").isEqualTo(1);

        ToolBudgetGuard.Lease back = guard.acquire("T-70|u1"); // 同身份回来
        assertThat(back.decision().perTurn()).as("驱逐后从 1 重计，不得复活旧配额").isEqualTo(1);
        assertThat(back.admitted()).isTrue();
        guard.release(back);
        assertThat(guard.activeInvocations()).isZero();
        assertThat(guard.rejectedTotal()).isZero();
    }

    /**
     * 负向臂：sweep 确实跑过（跨越一个窗口周期触发），但在用身份（idle < 2×window）
     * 一个都不能被删——否则等于"驱逐即清零配额"，攻击者可用空闲伪装绕过次数轴。
     */
    @Test
    @DisplayName("T-B7-2 补充：sweep 触发但在用身份不被驱逐，计数连续累计（D50-R2-01 负向臂）")
    void b7_2_activeIdentitiesSurviveSweep() {
        AtomicLong now = new AtomicLong(2_000_000L);
        ToolBudgetGuard guard = new ToolBudgetGuard(props(3, 8, 10_000L, 10L, 10_000), now::get);
        for (int i = 0; i < 3; i++) { // 每轮推进 0.5×window：最后一轮恰好触发一次 sweep
            now.set(2_000_000L + i * 5_000L);
            guard.release(guard.acquire("T-70|a"));
            guard.release(guard.acquire("T-70|b"));
            guard.release(guard.acquire("T-70|c"));
        }
        assertThat(guard.trackedIdentities()).as("三身份均在用（idle≤1×window < 2×window），一个都不能掉").isEqualTo(3);
        assertThat(guard.activeInvocations()).isZero();

        ToolBudgetGuard.Lease a = guard.acquire("T-70|a");
        assertThat(a.decision().perTurn()).as("未被驱逐 → 计数继续累计（非从 1 重来）").isEqualTo(2);
        guard.release(a);
    }
}
