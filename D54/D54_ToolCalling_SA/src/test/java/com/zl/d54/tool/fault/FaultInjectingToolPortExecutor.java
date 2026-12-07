package com.zl.d54.tool.fault;

import com.zl.d54.tool.ToolCallContext;
import com.zl.d54.tool.ToolInvokeService;
import com.zl.d54.tool.port.DataUnavailableException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 故障注入装饰器（D53 §5.3 / A5，手法移植 {@code knowledge.vectorstore.FaultInjectingVectorStore}
 * 的「{@code 0＝永不注入，N＝第 N 次抛}」判定式与 {@code callCount()} 观测口，F25）。
 *
 * <p><b>装配位置（D-06 甲）</b>：本类位于 <b>{@code src/test/java}</b>，且只由测试侧
 * {@link D54FaultInjectionTestConfiguration} 或纯 Java 单测直接 {@code new} 出来包装真实端口——
 * <b>不进生产装配图</b>（{@code app.tool.enabled=true} 的生产上下文中没有任何 Bean 引用它）。
 * 这比语料侧先例（注入器放 main、靠 {@code @ConditionalOnProperty} 关掉）更严：
 * 生产 jar 里连类都不存在，不存在"配置写错就开注入"的可能。</p>
 *
 * <p><b>为什么用装饰器而不是替换端口</b>：任务书 T1–T10 要求故障发生在
 * 「service → executor」这条真实调用链上，替身端口会绕过 G1–G4 之外的真实语义
 * （§13-5 禁测试绕过真实入口）。装饰器保留 delegate，注入点只多一层判定，
 * 因此断言的是 service 的重试环行为，不是替身的行为。</p>
 *
 * <p><b>超时注入的两个观测口是本代取证核心</b>（§4 裁决一）：</p>
 * <ul>
 * <li>{@link #lateCompletedCount()}：调用方已超时放弃后，端口线程<b>仍跑完</b>的次数——
 * 直接证明「TIMEOUT ≠ 无副作用」（I6）；</li>
 * <li>{@link #interruptReceivedCount()}：端口线程收到中断的次数——
 * 实测恒为 0，证明 {@code CompletableFuture.cancel(true)} 的
 * {@code mayInterruptIfRunning} 参数<b>被忽略</b>，"取消"只是完成态标记而非线程中断。</li>
 * </ul>
 *
 * <p>注入异常文案含 {@code INJECTED} 标记，<b>只留在测试进程内存</b>：
 * 按 §6 硬禁，注入原文（含调用号）禁透传 HTTP——对外只见既有 12 码语义。</p>
 */
public final class FaultInjectingToolPortExecutor implements ToolInvokeService.ToolPortExecutor {

    /** 注入的故障形态（与 {@code ToolFailureKind} 一一对应，另有 ALWAYS_OK 对照臂）。 */
    public enum Fault {
        /** 不注入，直接走 delegate。 */
        NONE,
        /** 抛 {@link DataUnavailableException}（既有码义：数据面不可用 → UNSUPPORTED）。 */
        DATA_UNAVAILABLE,
        /** 抛带"服务离线/connection refused"文案的异常 → 分类 OFFLINE。 */
        OFFLINE,
        /** 阻塞超过单工具等待，之后正常返回（用于观测"放弃后仍跑完"）→ 分类 TIMEOUT。 */
        TIMEOUT,
        /** 抛 429/限流文案异常 → 分类 RATE_LIMITED。 */
        RATE_LIMITED,
        /** 抛 duplicate-response 文案异常 → 分类 DUPLICATE。 */
        DUPLICATE,
        /** 抛无特征文案的运行时异常 → 分类 UPSTREAM_ERROR。 */
        UPSTREAM_ERROR
    }

    private final ToolInvokeService.ToolPortExecutor delegate;
    private final List<Map<String, Object>> fallbackPayload;
    private final long blockMillis;
    /** 每次调用应注入的故障；越界取 {@link #tailFault}（默认 NONE＝放行）。 */
    private final Fault[] sequence;
    private final Fault tailFault;

    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger injected = new AtomicInteger();
    private final AtomicInteger lateCompleted = new AtomicInteger();
    private final AtomicInteger interruptReceived = new AtomicInteger();
    /** 最近一次被放弃（调用方超时）后端口仍完成的标识，供跨账对账断言。 */
    private volatile String lastInjectedMessage;

    private FaultInjectingToolPortExecutor(ToolInvokeService.ToolPortExecutor delegate,
                                           List<Map<String, Object>> fallbackPayload,
                                           long blockMillis, Fault[] sequence, Fault tailFault) {
        this.delegate = delegate;
        this.fallbackPayload = fallbackPayload == null ? List.of() : List.copyOf(fallbackPayload);
        this.blockMillis = blockMillis;
        this.sequence = sequence == null ? new Fault[0] : sequence.clone();
        this.tailFault = tailFault == null ? Fault.NONE : tailFault;
    }

    /** 第 {@code failOnCall} 次注入 {@code fault}；{@code 0＝永不}，{@code -1＝每次都注入}。 */
    public static FaultInjectingToolPortExecutor onCall(ToolInvokeService.ToolPortExecutor delegate,
                                                         int failOnCall, Fault fault) {
        return new FaultInjectingToolPortExecutor(delegate, List.of(), 0L,
                sequenceFor(failOnCall, fault), failOnCall == -1 ? fault : Fault.NONE);
    }

    /** 第 1 次即注入（最常用臂）。 */
    public static FaultInjectingToolPortExecutor firstCall(ToolInvokeService.ToolPortExecutor delegate,
                                                           Fault fault) {
        return onCall(delegate, 1, fault);
    }

    /** 每次调用都注入（"始终失败"臂，用于重试耗尽/预算不放大取证）。 */
    public static FaultInjectingToolPortExecutor always(ToolInvokeService.ToolPortExecutor delegate,
                                                        Fault fault) {
        return onCall(delegate, -1, fault);
    }

    /** 按调用序号逐次注入（多故障叠加臂，如 T8）。 */
    public static FaultInjectingToolPortExecutor sequence(ToolInvokeService.ToolPortExecutor delegate,
                                                          Fault... faults) {
        return new FaultInjectingToolPortExecutor(delegate, List.of(), 0L,
                faults == null ? new Fault[0] : faults, Fault.NONE);
    }

    /** 无 delegate 的纯桩：返回固定载荷（{@code 1..N} 条 map），用于计数与裁剪断言。 */
    public static FaultInjectingToolPortExecutor stub(List<Map<String, Object>> payload,
                                                      int failOnCall, Fault fault) {
        return new FaultInjectingToolPortExecutor(null, payload, 0L,
                sequenceFor(failOnCall, fault), failOnCall == -1 ? fault : Fault.NONE);
    }

    /** {@code failOnCall>0}：仅此序号注入；{@code 0}：永不；{@code -1}：由 tail 承担。 */
    private static Fault[] sequenceFor(int failOnCall, Fault fault) {
        if (failOnCall <= 0) {
            return new Fault[0];
        }
        Fault[] seq = new Fault[failOnCall];
        for (int i = 0; i < seq.length; i++) {
            seq[i] = Fault.NONE;
        }
        seq[failOnCall - 1] = fault;
        return seq;
    }

    /** 超时臂：阻塞 {@code blockMillis} 后仍返回 delegate/桩结果（观测"放弃后完成"）。 */
    public static FaultInjectingToolPortExecutor blocking(ToolInvokeService.ToolPortExecutor delegate,
                                                          long blockMillis) {
        return new FaultInjectingToolPortExecutor(delegate, List.of(), blockMillis,
                new Fault[]{Fault.NONE}, Fault.NONE);
    }

    @Override
    public List<?> execute(Map<String, Object> args, ToolCallContext ctx) throws Exception {
        int call = calls.incrementAndGet();
        Fault fault = faultFor(call);
        if (blockMillis > 0) {
            try {
                Thread.sleep(blockMillis);
            } catch (InterruptedException e) {
                interruptReceived.incrementAndGet();
                Thread.currentThread().interrupt();
                throw new IllegalStateException("INJECTED blocking wait interrupted at call #" + call);
            }
            lateCompleted.incrementAndGet(); // 调用方可能早已放弃等待——此计数即"副作用未知"证据
        }
        if (fault != Fault.NONE) {
            injected.incrementAndGet();
            lastInjectedMessage = "INJECTED " + fault.name() + " on tool port call #" + call
                    + " (fault-injection, D53)";
            throw toThrowable(fault, lastInjectedMessage);
        }
        if (delegate != null) {
            return delegate.execute(args, ctx);
        }
        return new ArrayList<>(fallbackPayload);
    }

    @Override
    public List<?> execute(Map<String, Object> args) throws Exception {
        return execute(args, null);
    }

    private Fault faultFor(int call) {
        if (call - 1 < sequence.length) {
            return sequence[call - 1];
        }
        return tailFault;
    }

    private static Exception toThrowable(Fault fault, String message) {
        return switch (fault) {
            case DATA_UNAVAILABLE -> new DataUnavailableException(message);
            case OFFLINE -> new IllegalStateException(message + " | service offline, connection refused");
            case RATE_LIMITED -> new IllegalStateException(message + " | HTTP 429 Too Many Requests"
                    + " (rate limit exceeded, retry-after 1)");
            case DUPLICATE -> new IllegalStateException(message + " | duplicate response for same request");
            case TIMEOUT -> new IllegalStateException(message + " | read timeout while waiting port");
            case UPSTREAM_ERROR -> new IllegalStateException(message + " | unexpected upstream fault");
            case NONE -> new IllegalStateException(message);
        };
    }

    // ==== 观测口（命名对齐 FaultInjectingVectorStore.addCallCount/deleteCallCount，F25）====

    /** 端口被真实调用的次数（重试放大取证核心量：{@code callCount()==maxAttempts}）。 */
    public int callCount() {
        return calls.get();
    }

    /** 实际注入次数。 */
    public int injectedCount() {
        return injected.get();
    }

    /** 调用方放弃后端口仍跑完的次数（I6 取证）。 */
    public int lateCompletedCount() {
        return lateCompleted.get();
    }

    /** 端口线程收到中断的次数（实测 0＝cancel(true) 不中断，§4 裁决一取证）。 */
    public int interruptReceivedCount() {
        return interruptReceived.get();
    }

    /** 最近一次注入文案（仅测试进程内存可读，禁进 HTTP/evidence 明文面）。 */
    public String lastInjectedMessage() {
        return lastInjectedMessage;
    }

    /** 计数复位（同一实例跨用例复用时用）。 */
    public void resetCounters() {
        calls.set(0);
        injected.set(0);
        lateCompleted.set(0);
        interruptReceived.set(0);
    }
}
