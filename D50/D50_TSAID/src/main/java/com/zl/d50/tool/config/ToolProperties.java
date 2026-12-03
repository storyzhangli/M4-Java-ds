package com.zl.d50.tool.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * app.tool.* 配置（默认全关：enabled=false 时容器零新 Bean、主链路零行为差异，
 * 对齐 app.rerank 装配范式）。校验失败=启动失败（禁带病运行）。
 *
 * <p>注：本迭代 yml 不新增 app.tool 段——默认值即冻结口径；开启走显式配置。</p>
 */
@ConfigurationProperties(prefix = "app.tool")
public class ToolProperties {

    /** 装配总开关（默认关）。 */
    private boolean enabled = false;

    /** 单工具超时毫秒（契约级默认；目录 spec.timeoutMillis 为准，此类为覆盖上界）。 */
    private int timeoutMillis = 3000;

    /** 超时硬上界（KP8）。 */
    private int timeoutMaxMillis = 10000;

    /** 工具链总预算毫秒（KP8/G-6，本轮单工具=同值声明）。 */
    private int chainBudgetMillis = 10000;

    /** 结果条数上限（契约级默认，目录 spec 为准）。 */
    private int maxItems = 5;

    /** 台账文件（temp_docs/ 沿用 rerank ledger 同约定，F15）。 */
    private String ledgerPath = "docs/temp_docs/D50/tool-ledger.jsonl";

    /** 写面常量锁（KP7/H3：本迭代恒 false，置 true 也不解锁任何写路径——无写装配存在）。 */
    private boolean allowWrite = false;

    // ==== D50 新增四键（任务书 §7.2-⑤；默认值与合法区间唯一源＝ToolBudgetPolicy）====

    /** 轴一：同时在途调用数上限（app.tool.max-concurrent-invocations）。 */
    private int maxConcurrentInvocations = ToolBudgetPolicy.MAX_CONCURRENT_DEFAULT;

    /** 轴二：同一身份窗口内累计调用次数上限（app.tool.max-invocations-per-window）。 */
    private int maxInvocationsPerWindow = ToolBudgetPolicy.MAX_INVOCATIONS_DEFAULT;

    /** 轴二的时间载体：滚动窗口毫秒，"一轮"的服务端近似（app.tool.invocation-window-millis）。 */
    private long invocationWindowMillis = ToolBudgetPolicy.WINDOW_MILLIS_DEFAULT;

    /** 并发许可等待上限毫秒，必须 < timeoutMillis（app.tool.invocation-acquire-wait-millis）。 */
    private long invocationAcquireWaitMillis = ToolBudgetPolicy.ACQUIRE_WAIT_MILLIS_DEFAULT;

    /** 启动校验（对齐 RerankProperties.requireValid 范式）。 */
    public void requireValid() {
        if (timeoutMillis <= 0 || timeoutMillis > timeoutMaxMillis || timeoutMaxMillis > 10000) {
            throw new IllegalStateException("TOOL_CONFIG_INVALID: 超时配置越界（默认3000/上界10000）");
        }
        if (chainBudgetMillis <= 0 || chainBudgetMillis > 10000) {
            throw new IllegalStateException("TOOL_CONFIG_INVALID: 链预算越界（≤10000，response-timeout 1/3）");
        }
        if (maxItems <= 0 || maxItems > 20) {
            throw new IllegalStateException("TOOL_CONFIG_INVALID: maxItems 越界（1..20）");
        }
        if (allowWrite) {
            throw new IllegalStateException("TOOL_CONFIG_INVALID: 本迭代写面结构性禁止（KP7），allow-write 不可为 true");
        }
        // D50（§5.3-②/②A）：预算三轴区间校验，界外即启动失败，禁静默回落默认值
        ToolBudgetPolicy.validate(maxConcurrentInvocations, maxInvocationsPerWindow,
                invocationWindowMillis, invocationAcquireWaitMillis, timeoutMillis);
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public int getTimeoutMillis() { return timeoutMillis; }
    public void setTimeoutMillis(int timeoutMillis) { this.timeoutMillis = timeoutMillis; }
    public int getTimeoutMaxMillis() { return timeoutMaxMillis; }
    public void setTimeoutMaxMillis(int timeoutMaxMillis) { this.timeoutMaxMillis = timeoutMaxMillis; }
    public int getChainBudgetMillis() { return chainBudgetMillis; }
    public void setChainBudgetMillis(int chainBudgetMillis) { this.chainBudgetMillis = chainBudgetMillis; }
    public int getMaxItems() { return maxItems; }
    public void setMaxItems(int maxItems) { this.maxItems = maxItems; }
    public String getLedgerPath() { return ledgerPath; }
    public void setLedgerPath(String ledgerPath) { this.ledgerPath = ledgerPath; }
    public boolean isAllowWrite() { return allowWrite; }
    public void setAllowWrite(boolean allowWrite) { this.allowWrite = allowWrite; }

    public int getMaxConcurrentInvocations() { return maxConcurrentInvocations; }
    public void setMaxConcurrentInvocations(int maxConcurrentInvocations) {
        this.maxConcurrentInvocations = maxConcurrentInvocations;
    }

    public int getMaxInvocationsPerWindow() { return maxInvocationsPerWindow; }
    public void setMaxInvocationsPerWindow(int maxInvocationsPerWindow) {
        this.maxInvocationsPerWindow = maxInvocationsPerWindow;
    }

    public long getInvocationWindowMillis() { return invocationWindowMillis; }
    public void setInvocationWindowMillis(long invocationWindowMillis) {
        this.invocationWindowMillis = invocationWindowMillis;
    }

    public long getInvocationAcquireWaitMillis() { return invocationAcquireWaitMillis; }
    public void setInvocationAcquireWaitMillis(long invocationAcquireWaitMillis) {
        this.invocationAcquireWaitMillis = invocationAcquireWaitMillis;
    }
}
