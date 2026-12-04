package com.zl.d51.tool.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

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
    private String ledgerPath = "docs/temp_docs/D51/tool-ledger.jsonl";

    /**
     * 写面开关（D51 §7.2 M2 改语义）。
     *
     * <p>前代口径为「恒 false，置 true 也不解锁任何写路径——无写装配存在」（KP7/H3）。
     * D51 起本键成为<b>写面总闸</b>：{@code true} 仍<b>不单独</b>解锁，必须同时满足
     * ① {@link #writeAllowedTools} 非空且全部 ∈ {@code ToolCatalog.WRITE_ALLOWED_TOOLS}
     * ② 该工具在 catalog 中风险级为 {@code R4_WRITE_SCOPED}、副作用为 {@code DB_WRITE}
     * ③ 当前非 prod profile（判定在装配点，{@link #requireValid()} 无 Environment 可见）。
     * 三条件缺一即运行期落 {@code TOOL_SIDE_EFFECT_FORBIDDEN}——本键不是单点授权面。</p>
     */
    private boolean allowWrite = false;

    /**
     * 写面白名单（app.tool.write-allowed-tools）。默认空＝即使 {@code allow-write=true}
     * 也无任何工具被放行（fail-closed）。取值必须命中
     * {@code ToolCatalog.WRITE_ALLOWED_TOOLS} 的 Java 权威集，否则启动失败——
     * 配置面不得比 Java 面更宽（D51任务书 §6.4-5、§13-11）。
     */
    private List<String> writeAllowedTools = List.of();

    /**
     * 工单草稿故障窗口毫秒（app.tool.ticket-draft-window-millis），默认 1 h。
     * 合法区间 {@code 60000..86400000}，越界即启动失败（禁静默回落默认值，
     * 与 {@code ToolBudgetPolicy.validate} 同纪律；D51任务书 §14 D-04）。
     */
    private long ticketDraftWindowMillis =
            com.zl.d51.tool.draft.TicketDraftIdempotencyPolicy.WINDOW_MILLIS_DEFAULT;

    // ==== 新增四键（任务书 §7.2-⑤；默认值与合法区间唯一源＝ToolBudgetPolicy）====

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
        // ==== D51 §7.2 M2：allow-write 由「恒 false 常量锁」改为「写面总闸（非单点授权）」 ====
        // 前代文案「本迭代写面结构性禁止（KP7），allow-write 不可为 true」已不适用；
        // 但 fail-closed 方向不变：空白名单/越权白名单/窗口越界一律启动失败，
        // 禁「配置读不到就按默认放行」。prod profile 判定不在本件（properties 看不到
        // Environment），落在装配点 ToolAssemblyConfiguration.isProdProfile（M4b）。
        if (allowWrite) {
            if (writeAllowedTools == null || writeAllowedTools.isEmpty()) {
                throw new IllegalStateException("TOOL_CONFIG_INVALID: allow-write=true 必须显式给出"
                        + " write-allowed-tools（空值不得靠默认放行）");
            }
            for (String name : writeAllowedTools) {
                if (!com.zl.d51.tool.ToolCatalog.WRITE_ALLOWED_TOOLS.contains(name)) {
                    throw new IllegalStateException("TOOL_CONFIG_INVALID: write-allowed-tools 越出"
                            + " Java 权威白名单: " + name);
                }
            }
            if (ticketDraftWindowMillis < com.zl.d51.tool.draft.TicketDraftIdempotencyPolicy.WINDOW_MILLIS_MIN
                    || ticketDraftWindowMillis > com.zl.d51.tool.draft.TicketDraftIdempotencyPolicy.WINDOW_MILLIS_MAX) {
                throw new IllegalStateException("TOOL_CONFIG_INVALID: 工单草稿故障窗口越界（实测="
                        + ticketDraftWindowMillis + "，合法 60000..86400000 ms）");
            }
        }
        //（§5.3-②/②A）：预算三轴区间校验，界外即启动失败，禁静默回落默认值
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

    /** 写面白名单（D51 新增，可空＝不放行任何工具）。 */
    public List<String> getWriteAllowedTools() { return writeAllowedTools; }
    public void setWriteAllowedTools(List<String> writeAllowedTools) {
        this.writeAllowedTools = writeAllowedTools == null ? List.of() : List.copyOf(writeAllowedTools);
    }

    /** 工单草稿故障窗口毫秒（D51 新增）。 */
    public long getTicketDraftWindowMillis() { return ticketDraftWindowMillis; }
    public void setTicketDraftWindowMillis(long ticketDraftWindowMillis) {
        this.ticketDraftWindowMillis = ticketDraftWindowMillis;
    }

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
