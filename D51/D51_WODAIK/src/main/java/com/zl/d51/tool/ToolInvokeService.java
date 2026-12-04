package com.zl.d51.tool;

import com.zl.d51.access.AccessGuard;
import com.zl.d51.access.AccessPolicyService;
import com.zl.d51.access.AuthContext;
import com.zl.d51.access.AuthContextHolder;
import com.zl.d51.knowledge.retrieval.RetrievalException;
import com.zl.d51.tool.ToolInvocationRequest;
import com.zl.d51.tool.ToolReasonCode;
import com.zl.d51.tool.ToolStatus;
import com.zl.d51.tool.audit.ToolCallLedger;
import com.zl.d51.tool.audit.ToolCallLedgerEntry;
import com.zl.d51.tool.config.ToolBudgetDecision;
import com.zl.d51.tool.config.ToolBudgetGuard;
import com.zl.d51.tool.config.ToolProperties;
import com.zl.d51.tool.port.DataUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 工具唯一执行入口（任务书 §6.1/§6.4）：G1 参数 → G2 风险 → G3 权限 → G4 副作用+预算。
 *
 * <p>不变式收口：KP1 身份只读服务端上下文；KP2 Schema 合法≠允许执行；KP3 fail-closed；
 * KP4 跨租户与不存在同型；KP5 三分码；KP6 参数只存摘要；KP7 R3 不可达（目录构造期已拒，
 * 运行期仅剩写动词名启发）；KP8 超时不重试。</p>
 *
 * <p>权限判定全部委托 {@link AccessGuard}/{@link AccessPolicyService}（H5）：
 * 设备轴=非管理员时 {@code scopeFor(auth).deviceIds()} 精确命中（F06 既有集合成员语义，
 * "ALL" 字面量为行侧公共哨兵非设备号，入参命中即拒——评审 Q3 补注）。</p>
 *
 * <p><b>预算闸接线</b>（§7.2-②/③，KP02/KP03）：许可取得点在 G2 之后、G3 之前，
 * 但<b>拒绝判定延后到四门全部通过之后</b>——§5.3-② 硬约束"闸拒绝必须在既有四门之后判定、
 * 禁改权限判定本身"优先于 §7.2-② 的字面次序（二者张力记本代裁决 （前代同名 D-13 另有其义，故加代际前缀）），
 * 这样未登录与越权路径仍返回权限语义、且不在身份轴留下计次记录（②B-4）。
 * 许可释放由 {@link #invoke} 的 {@code finally} 单点兜底，覆盖 G3/G4 拒绝、dry-run、
 * 超时、异步异常、成功全部返回分支，禁在每个 return 前手工归还。</p>
 */
public final class ToolInvokeService {

    private static final Logger LOG = LoggerFactory.getLogger(ToolInvokeService.class);

    /** 端口执行体（args 已过 G1；返回视图列表，可抛 DataUnavailable/其它异常）。 */
    @FunctionalInterface
    public interface ToolPortExecutor {
        List<?> execute(Map<String, Object> args) throws Exception;

        /**
         * R02（D-04 补线）：携带服务端调用上下文的一等执行面。默认委托单参面，
         * 存量 lambda 零破坏；需要 ctx 的端口（equipment）覆写本法。
         */
        default List<?> execute(Map<String, Object> args, ToolCallContext ctx) throws Exception {
            return execute(args);
        }
    }

    /**
     * 台账 {@code target_ref} 的可寻址标识通道（任务书 D51 §7.2 M4c、§5.2 I5）。
     *
     * <p>为什么要这个接口：{@code create_ticket_draft} 的入参里<b>没有</b>任何可寻址资源
     * （草稿标识是<b>输出</b>而非输入），既有 {@link #targetRef(Map)} 的键表
     * {@code deviceId/deviceIdentifier/documentId/partRef/deviceModel} 命不中它，会落
     * {@code "NA"}——那样台账就记不出"这次调用指向哪份草稿"，§5.2 I5「target_ref = draftId」
     * 无从成立。本接口让端口返回的视图自带标识，审计列有真值可记，
     * 同时<b>不新增第 22 列、不改列序</b>（§7.3）。</p>
     *
     * <p>纪律：实现者只许返回<b>系统生成标识或不可逆摘要输入</b>（本代即
     * {@code DR-}+SHA-256 前缀串，单向、不含正文、不含明文 PII），禁返回
     * {@code symptomSummary} 等原文（KP6）。<b>哈希由本类单点施加</b>——端口只交标识，
     * {@code target_ref} 列一律写 {@code sha256Hex(标识)}，与既有五键口径一致，
     * 禁出现「一列两式」（部分行摘要、部分行原文）。</p>
     */
    public interface LedgerTarget {
        /** 待摘要的可寻址标识（本代＝draftId）。 */
        String ledgerTargetRef();
    }

    /** 写语义动词黑名单（T-P09：未注册名命中写语义→SIDE_EFFECT_FORBIDDEN，否则 UNKNOWN）。 */
    private static final List<String> WRITE_VERBS = List.of(
            "create", "update", "delete", "close", "reset", "modify",
            "enable", "disable", "sync", "retry", "insert", "remove", "write");

    private final ToolCatalog catalog;
    private final ToolArgumentValidator validator;
    private final ToolCallLedger ledger;
    private final Map<String, ToolPortExecutor> executors;
    private final ObjectProvider<AccessGuard> guardProvider;
    private final AccessPolicyService policyService;
    private final ExecutorService virtualThreads = java.util.concurrent.Executors
            .newVirtualThreadPerTaskExecutor();

    /**
     * 预算闸。默认实例即按 {@link ToolProperties} 冻结口径生效（未挂载也非"无闸"，
     * fail-safe 方向是"有闸"而非"放行"）；容器路径由
     * {@code ToolRegistrationGuard} 在启动完成期挂载真 Bean 覆盖。
     * <p>原 {@code activeTrace} 字段（声明后全类 0 引用，F23/D-07 死字段）已随
     * 本代清理删除，不留占位、不改语义。</p>
     */
    private volatile ToolBudgetGuard budget = new ToolBudgetGuard(new ToolProperties());

    public ToolInvokeService(ToolCatalog catalog,
                             ToolArgumentValidator validator,
                             ToolCallLedger ledger,
                             Map<String, ToolPortExecutor> executors,
                             ObjectProvider<AccessGuard> guardProvider,
                             AccessPolicyService policyService) {
        this.catalog = catalog;
        this.validator = validator;
        this.ledger = ledger;
        this.executors = Map.copyOf(executors);
        this.guardProvider = guardProvider;
        this.policyService = policyService;
    }

    /** 挂载预算闸（自注册守卫在 afterSingletonsInstantiated 期调用；A4 上限内不改装配文件）。 */
    public void attachBudgetGuard(ToolBudgetGuard guard) {
        if (guard != null) {
            this.budget = guard;
        }
    }

    /** 执行器键集（①B-1 三方对账的接线轴真值，供注册守卫读取）。 */
    public Set<String> executorNames() {
        return executors.keySet();
    }

    public ToolExecutionResult invoke(ToolInvocationRequest request) {
        long started = System.currentTimeMillis();
        String toolName = request.toolName() == null ? "" : request.toolName();
        String traceId = newId();
        String requestId = newId();

        // G0：目录查找（未知名：写语义启发式 → SIDE_EFFECT_FORBIDDEN，T-P09 双分支）
        ToolDefinitionSpec spec = catalog.get(toolName);
        if (spec == null) {
            ToolReasonCode code = isWriteSemantic(toolName)
                    ? ToolReasonCode.TOOL_SIDE_EFFECT_FORBIDDEN
                    : ToolReasonCode.TOOL_UNKNOWN;
            return denied(toolName, code, "目标工具不存在或写语义禁止", started, 0, traceId, requestId,
                    Map.of(), ToolBudgetDecision.NOT_EVALUATED);
        }

        // 契约版本一致性（KP10：声明版本与目录不符=旧口径调用，拒）
        if (request.catalogVersion() != null
                && !request.catalogVersion().isBlank()
                && !catalog.catalogVersion().equals(request.catalogVersion())) {
            return denied(toolName, ToolReasonCode.TOOL_ARGS_INVALID,
                    "catalogVersion 不符当前契约 " + catalog.catalogVersion(), started,
                    spec.timeoutMillis(), traceId, requestId, request.args(),
                    ToolBudgetDecision.NOT_EVALUATED);
        }

        // G1 参数门
        ToolArgumentValidator.ValidationResult vr = validator.validate(toolName, request.args());
        if (!vr.ok()) {
            return denied(toolName, vr.code(), vr.message(), started, spec.timeoutMillis(),
                    traceId, requestId, request.args(), ToolBudgetDecision.NOT_EVALUATED);
        }

        // G2 风险门（结构上 R3 已在目录构造期拒载，此处为运行期双保险）
        // ==== D51 §7.2 M4a：写面运行门的判定权威单点在 ToolCatalog.isWriteAdmitted ====
        // 任务书 §2.1 只指出 isWriteSemantic 在 spec!=null 分支不可达（即改名规避无效），
        // 未指出本行同样拦 DB_WRITE 且对**已注册**工具可达。P0 重扫 §2-D51-R02 实测：
        // 若只改 ToolCatalog 不改此处，catalog 放行后每次调用仍 100% 落 DENIED，
        // 形成"注册绿但调用红"的假通过（§13-5"测试绕过真实入口"的镜像形态）。
        // 放行条件三合一（缺一即拒，与目录装载门同口径，禁在此另立一套白名单）：
        //   allowWrite（配置） ∧ Java 权威白名单命中（catalog 单点） ∧ 风险级为 R4 ∧ 非 prod。
        if (spec.riskLevel() == ToolRiskLevel.R3_WRITE_FORBIDDEN) {
            return denied(toolName, ToolReasonCode.TOOL_SIDE_EFFECT_FORBIDDEN,
                    "写语义工具禁止执行", started, spec.timeoutMillis(), traceId, requestId,
                    request.args(), ToolBudgetDecision.NOT_EVALUATED);
        }
        if (spec.sideEffect() == ToolSideEffect.DB_WRITE && !catalog.isWriteAdmitted(toolName)) {
            return denied(toolName, ToolReasonCode.TOOL_SIDE_EFFECT_FORBIDDEN,
                    "写语义工具禁止执行", started, spec.timeoutMillis(), traceId, requestId,
                    request.args(), ToolBudgetDecision.NOT_EVALUATED);
        }

        // ==== 预算闸：许可取得点在 G2 之后、G3 之前（§7.2-②） ====
        // 拒绝判定延后到四门之后（§5.3-②：权限判定本身不动，②B-4 权限优先于预算）
        final ToolBudgetGuard.Lease lease = budget.acquire();
        try {
            return invokeAfterPermit(request, spec, toolName, traceId, requestId, started, lease);
        } finally {
            // 单点释放覆盖全部返回分支；同时把本次耗时累进链时轴（②B-2/②B-5）
            budget.release(lease);
        }
    }

    /**
     * 许可取得后的执行段（G3 → G4 → 结果裁剪）。从 {@link #invoke} 原样切出，
     * 许可归还与链时累计由调用侧 {@code finally} 兜底，本段内任何 return 无需重复归还。
     */
    private ToolExecutionResult invokeAfterPermit(ToolInvocationRequest request,
                                                  ToolDefinitionSpec spec, String toolName,
                                                  String traceId, String requestId, long started,
                                                  ToolBudgetGuard.Lease lease) {
        ToolBudgetDecision decision = lease.decision();

        // G3 权限门（身份只来自服务端 ThreadLocal，KP1）
        AuthContext auth = AuthContextHolder.get();
        if (auth == null) {
            return denied(toolName, ToolReasonCode.TOOL_DENIED_CONTEXT,
                    "缺少服务端可信身份，拒绝访问", started, spec.timeoutMillis(), traceId,
                    requestId, request.args(), decision);
        }
        AccessGuard guard = guardProvider.getIfAvailable();
        if (guard == null) {
            // access 体系未装配时身份面不可能有效（filter 缺席=ThreadLocal 恒空）；防御分支
            return denied(toolName, ToolReasonCode.TOOL_DENIED_CONTEXT,
                    "权限体系未装配", started, spec.timeoutMillis(), traceId, requestId,
                    request.args(), decision);
        }
        try {
            guard.require();
            if ("query_ticket".equals(toolName)) {
                guard.requireAdmin(); // 非管理员→DENIED_ROLE（T-P04，D2 语义）
            }
            if ("get_device_status".equals(toolName) && !deviceVisible(auth, request.args())) {
                throw new ScopeDeniedException();
            }
        } catch (ScopeDeniedException e) {
            return denied(toolName, ToolReasonCode.TOOL_DENIED_SCOPE,
                    "无权访问该资源", started, spec.timeoutMillis(), traceId, requestId,
                    request.args(), decision);
        } catch (RetrievalException e) {
            return denied(toolName, mapAuthDeniedCode(toolName, e), "无权访问该资源",
                    started, spec.timeoutMillis(), traceId, requestId, request.args(), decision);
        }

        // 四门通过后才是预算判定（②B-4：权限拒绝优先；越权响应面零变化 ④B-2）。
        // 拒绝态取 ToolStatus.DENIED + 既有 TOOL_TIMEOUT（§5.3-②/②B：禁新码），
        // 不走 denied() 的码→态映射表（该表本轮逐字不动，KP01/④B-4 配对零改动）。
        if (!lease.admitted()) {
            // 18（H0-1 真实性）：本分支 G3 已放行，故 permissionDecision 记 **ALLOW**；
            // 预算拒靠 status=DENIED + reasonCode=TOOL_TIMEOUT 表达。写 DENY 会让台账谎报
            // "权限拒绝"，把预算闸事件误归因为越权事件（审计列语义禁混用）。
            return finishSpecless(toolName, spec, ToolStatus.DENIED, ToolReasonCode.TOOL_TIMEOUT,
                    List.of(), 0, started, "ALLOW", traceId, requestId, auth, request.args(),
                    decision);
        }

        // G4 副作用+执行预算
        ToolPortExecutor executor = executors.get(toolName);
        if (executor == null) {
            return denied(toolName, ToolReasonCode.TOOL_DATA_UNAVAILABLE,
                    "端口未装配（能力关闭）", started, spec.timeoutMillis(), traceId, requestId,
                    request.args(), decision);
        }
        if (request.dryRun()) {
            // dry-run 不执行端口，但既已取得许可即照常计数计时（②B-5：dry-run 计入次数轴）
            return finish(toolName, spec, ToolStatus.OK, ToolReasonCode.TOOL_OK,
                    List.of(), 0, started, "ALLOW", traceId, requestId, auth, request.args(),
                    decision);
        }

        final AuthContext snapshot = AuthContextHolder.snapshot();
        // R02：ctx 同步段构造（ThreadLocal 存活），经双参面下传端口——D-04 接线闭合
        final ToolCallContext toolCtx = buildContext(traceId, requestId);
        CompletableFuture<List<?>> future = CompletableFuture.supplyAsync(() -> {
            AuthContextHolder.restore(snapshot); // F08 跨线程身份快照-恢复
            try {
                return executor.execute(request.args(), toolCtx);
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            } finally {
                AuthContextHolder.clear();
            }
        }, virtualThreads);

        List<?> items;
        // ②B-3（任务书 T-B5-2）：链时剩余预算 < 单次声明 timeout 时按剩余量收紧等待，
        // 禁"链已快耗尽仍按 3 s 放行"的超发。响应面 timeoutMillis 仍报声明值
        // （data 键数禁增，16），收紧是否生效以 elapsedMillis 取证。
        int waitMillis = effectiveWaitMillis(spec.timeoutMillis(), decision);
        try {
            items = future.get(waitMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true); // 不重试（KP8，调用计数=1 由 ToolTimeoutTest 断言）
            return finish(toolName, spec, ToolStatus.TIMEOUT, ToolReasonCode.TOOL_TIMEOUT,
                    List.of(), 0, started, "ALLOW", traceId, requestId, auth, request.args(),
                    decision);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof RetrievalException re
                    && String.valueOf(errorCodeOf(re)).startsWith("AUTH_")) {
                // D-15/R03：端口线程抛出的 **AUTH_*** 复用 G3 同一码表映射（判定权威
                // 只在 service，H5）。非 AUTH_ 前缀的 RetrievalException（如语料服务
                // 故障 RETRIEVAL_DOWN）**不是**越权——落 UPSTREAM_ERROR，禁伪装成
                // DENIED（v6 permissionRule"其余异常上抛禁伪装"，PF-08 同型）。
                return denied(toolName, mapAuthDeniedCode(toolName, re), "无权访问该资源",
                        started, spec.timeoutMillis(), traceId, requestId, request.args(), decision);
            }
            if (cause instanceof DataUnavailableException) {
                return finish(toolName, spec, ToolStatus.UNSUPPORTED,
                        ToolReasonCode.TOOL_DATA_UNAVAILABLE,
                        List.of(), 0, started, "ALLOW", traceId, requestId, auth, request.args(),
                        decision);
            }
            return finish(toolName, spec, ToolStatus.ERROR, ToolReasonCode.TOOL_UPSTREAM_ERROR,
                    List.of(), 0, started, "ALLOW", traceId, requestId, auth, request.args(),
                    decision);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return finish(toolName, spec, ToolStatus.ERROR, ToolReasonCode.TOOL_UPSTREAM_ERROR,
                    List.of(), 0, started, "ALLOW", traceId, requestId, auth, request.args(),
                    decision);
        }

        // 结果裁剪（totalCount 保留裁剪前命中数，③B-1/③B-4：裁剪非静默）
        int total = items == null ? 0 : items.size();
        List<?> trimmed = items == null ? List.of()
                : (total > spec.maxResultItems() ? List.copyOf(items.subList(0, spec.maxResultItems()))
                        : List.copyOf(items));
        ToolStatus status = trimmed.isEmpty() ? ToolStatus.EMPTY : ToolStatus.OK;
        ToolReasonCode code = trimmed.isEmpty() ? ToolReasonCode.TOOL_EMPTY : ToolReasonCode.TOOL_OK;
        return finish(toolName, spec, status, code, trimmed, total, started, "ALLOW",
                traceId, requestId, auth, request.args(), decision);
    }

    /** 设备轴（G3 细分）：管理员经租户硬边界后 bypass；非管理员 scope 精确命中（F06）。 */
    private boolean deviceVisible(AuthContext auth, Map<String, Object> args) {
        Object deviceId = args.get("deviceId");
        if (!(deviceId instanceof String id) || id.isBlank()) {
            return true; // deviceModel 路径无设备轴可寻址（SESSION_SCOPED 回显自然过滤）
        }
        if (AccessPolicyService.SENTINEL.equals(id)) {
            return false; // 行侧公共哨兵非设备号，禁用作 scope 绕过（评审 Q3 补注）
        }
        if (auth.isAdmin()) {
            return true;
        }
        return policyService.scopeFor(auth).deviceIds().contains(id);
    }

    /**
     * 链时剩余预算对单次等待的收紧（任务书 T-B5-2）。不参与收紧的三种情形：
     * 链预算未启用（≤0）、无可信身份（链时轴本就没计它，{@code identityScoped=false}）、
     * 剩余量仍不小于声明 timeout（此时与既有行为逐字一致，④A 零变化）。
     * 下限取 1 ms：剩余哪怕 1 ms 也保留"一次真等待"，传 0 会被 {@code Future.get}
     * 解释成"不等待立即超时"，语义过强。
     */
    private static int effectiveWaitMillis(int declaredTimeoutMillis, ToolBudgetDecision decision) {
        if (decision == null || !decision.identityScoped()) {
            return declaredTimeoutMillis;
        }
        long budget = decision.chainBudgetMillis();
        if (budget <= 0) {
            return declaredTimeoutMillis;
        }
        long remaining = budget - decision.chainUsedMillis();
        if (remaining >= declaredTimeoutMillis) {
            return declaredTimeoutMillis;
        }
        return (int) Math.max(1L, remaining);
    }

    private static boolean isWriteSemantic(String toolName) {
        String lower = toolName.toLowerCase();
        for (String verb : WRITE_VERBS) {
            if (lower.contains(verb)) {
                return true;
            }
        }
        return false;
    }

    private static String errorCodeOf(RetrievalException e) {
        return e.getErrorCode() == null ? "" : e.getErrorCode();
    }

    /** G3 设备轴内部拒绝信号（栈帧关闭，纯控制流）。 */
    private static final class ScopeDeniedException extends RuntimeException {
        ScopeDeniedException() {
            super(null, null, false, false);
        }
    }

    private ToolExecutionResult denied(String toolName, ToolReasonCode code, String message,
                                       long started, int timeout, String traceId, String requestId,
                                       Map<String, Object> args, ToolBudgetDecision decision) {
        AuthContext auth = AuthContextHolder.get();
        ToolStatus status = switch (code) {
            case TOOL_ARGS_INVALID, TOOL_ARGS_UNKNOWN_FIELD -> ToolStatus.ARGS_INVALID;
            case TOOL_DENIED_CONTEXT, TOOL_DENIED_SCOPE, TOOL_DENIED_ROLE -> ToolStatus.DENIED;
            case TOOL_UNKNOWN, TOOL_SIDE_EFFECT_FORBIDDEN -> ToolStatus.DENIED;
            case TOOL_DATA_UNAVAILABLE -> ToolStatus.UNSUPPORTED;
            default -> ToolStatus.ERROR;
        };
        ToolDefinitionSpec spec = catalog.get(toolName);
        return finishSpecless(toolName, spec, status, code, List.of(), 0, started, "DENY",
                traceId, requestId, auth, args, decision);
    }

    private ToolExecutionResult finish(String toolName, ToolDefinitionSpec spec, ToolStatus status,
                                       ToolReasonCode code, List<?> items, int total, long started,
                                       String decision, String traceId, String requestId,
                                       AuthContext auth, Map<String, Object> args,
                                       ToolBudgetDecision budget) {
        return finishSpecless(toolName, spec, status, code, items, total, started, decision,
                traceId, requestId, auth, args, budget);
    }

    /**
     * 唯一出口：写台账 + 组装结果。<b>台账仍是 21 列</b>（§5.2-7/KP03），
     * 预算三轴只进返回视图的 {@code budget} 组件，禁改 entry 构造与列序。
     */
    private ToolExecutionResult finishSpecless(String toolName, ToolDefinitionSpec spec,
                                               ToolStatus status, ToolReasonCode code,
                                               List<?> items, int total, long started,
                                               String decision, String traceId, String requestId,
                                               AuthContext auth, Map<String, Object> args,
                                               ToolBudgetDecision budgetDecision) {
        long elapsed = System.currentTimeMillis() - started;
        int timeout = spec == null ? 0 : spec.timeoutMillis();
        ToolCallLedgerEntry entry = new ToolCallLedgerEntry(
                started,
                toolName,
                catalog.catalogVersion(),
                spec == null ? "UNREGISTERED" : spec.riskLevel().name(),
                spec == null ? "NONE" : spec.sideEffect().name(),
                auth == null ? "ANONYMOUS" : auth.userId(),
                auth == null ? "NONE" : auth.tenantId(),
                auth == null ? "NONE" : (auth.isAdmin() ? "ADMIN" : "USER"),
                spec == null ? "invoke.unknown" : spec.auditAction(),
                targetRef(args, items, spec),
                requestId,
                traceId,
                ToolCallLedger.sha256Hex(canonicalArgs(args)),
                args.size(),
                decision,
                status.name(),
                code.code(),
                items.size(),
                elapsed,
                timeout,
                false); // 本轮全部端口零网络（G-5/KP9，台账 remoteCalled 恒 false）
        // FIX-A（整改 §11.1）：审计写失败禁静默——尽力写入 + 失败可见（ERROR 日志），
        // 只读工具主链不因审计失败阻断（失败策略与理由见整改设计文档§7）。
        if (!ledger.write(entry)) {
            LOG.error("tool_audit_write_failed traceId={} tool={} status={} ledgerLineDiscarded=true",
                    traceId, toolName, status.name());
        }
        return new ToolExecutionResult(toolName, status, code, List.copyOf(items), total,
                elapsed, timeout, entry, budgetDecision);
    }

    /** targetRef：可寻址资源参数的 sha256 摘要（KP6 禁原文）。 */
    private static String targetRef(Map<String, Object> args) {
        // D-19（审计面 1 键，非鉴权分支）：增 partRef——备件台账行以
        // TBL-n#m / SPARE-UNKNOWN 派生引用为可寻址资源（档位前缀即入参值前缀，
        // §7.4-③ targetRef 档位可辨）；鉴权逻辑零改动（D-04/H5 边界维持）
        for (String key : List.of("deviceId", "deviceIdentifier", "documentId", "partRef",
                "deviceModel")) {
            Object v = args.get(key);
            if (v instanceof String s && !s.isBlank()) {
                return ToolCallLedger.sha256Hex(s);
            }
        }
        return "NA";
    }

    /**
     * targetRef 的 D51 形态（§7.2 M4c）：<b>读面口径逐字不变，只为写面开一条标识通道</b>。
     *
     * <p>判定序即优先级：</p>
     * <ol>
     * <li>非 {@code DB_WRITE} 工具 → 直接走既有 {@link #targetRef(Map)}（六枚只读工具的
     *     台账行字节级零变化，P7 只读面回归据此成立）；</li>
     * <li>写工具且首个视图项实现 {@link LedgerTarget} → 摘要其标识，
     *     命中 §5.2 I5「target_ref = draftId 的摘要」；</li>
     * <li>写工具但无视图项（参数非法/越权/预算拒等<b>被拒态</b>）→ 回落 args 口径，
     *     即 {@code sha256(deviceIdentifier)}，仍不命中则 {@code "NA"}。
     *     <b>被拒路径禁编造 draftId</b>（D51任务书 §10.4 冲突一条款 (b)：
     *     没有落库就没有标识，台账不得记出一个不存在的草稿）。</li>
     * </ol>
     */
    private static String targetRef(Map<String, Object> args, List<?> items, ToolDefinitionSpec spec) {
        if (spec == null || spec.sideEffect() != ToolSideEffect.DB_WRITE) {
            return targetRef(args);
        }
        String identifier = firstLedgerTarget(items);
        return identifier == null ? targetRef(args) : ToolCallLedger.sha256Hex(identifier);
    }

    /** 视图项携带的写面标识（无则 null）；仅用于审计寻址，不参与权限或状态判定。 */
    private static String firstLedgerTarget(List<?> items) {
        if (items == null || items.isEmpty()) {
            return null;
        }
        return items.get(0) instanceof LedgerTarget target ? target.ledgerTargetRef() : null;
    }

    /** 参数规范化串（key 排序，仅结构面参与摘要——同集同序可复算，ToolAuditLedgerTest 断言）。 */
    private static String canonicalArgs(Map<String, Object> args) {
        return args.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + "=" + e.getValue())
                .reduce((a, b) -> a + "&" + b)
                .orElse("");
    }

    private static String newId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    public ToolCallContext buildContext(String traceId, String requestId) {
        AuthContext auth = AuthContextHolder.get();
        if (auth == null) {
            return null;
        }
        return new ToolCallContext(traceId, auth.userId(), auth.tenantId(),
                auth.isAdmin() ? "ADMIN" : "USER",
                policyService == null ? null : policyService.scopeFor(auth), // R02 null 防御
                requestId, Instant.now());
    }

    /**
     * R02：AUTH_* → 拒绝码表唯一映射点（同步段 G3 与异步段 cause 承接共用，去重）。
     */
    private static ToolReasonCode mapAuthDeniedCode(String toolName, RetrievalException e) {
        String code = errorCodeOf(e);
        if ("AUTH_FORBIDDEN".equals(code) && "query_ticket".equals(toolName)) {
            return ToolReasonCode.TOOL_DENIED_ROLE;   // T-P04 admin 面
        }
        if ("AUTH_CONTEXT_MISSING".equals(code)) {
            return ToolReasonCode.TOOL_DENIED_CONTEXT;
        }
        return ToolReasonCode.TOOL_DENIED_SCOPE;      // 含 equipment 跨 owner 同型异常
    }

    /**
     * 链预算（§7.2-③ 接线）：取值源改为配置驱动的预算闸，禁再返回 {@code TIMEOUT_MAX_MILLIS}
     * 常量（D-06 死配置修复）。消费点在 {@link ToolBudgetGuard} 链时轴（用尽即拒）。
     */
    public Duration chainBudget() {
        return Duration.ofMillis(budget.chainBudgetMillis());
    }

    /** 诊断面：当前在途调用数（并发轴真值，②A/②B 断言源）。 */
    public int activeInvocations() {
        return budget.activeInvocations();
    }

    /** 诊断面：预算闸拒绝累计数（与既有超时数分列，②B 断言源）。 */
    public long budgetRejectedTotal() {
        return budget.rejectedTotal();
    }

    public void shutdown() {
        virtualThreads.shutdownNow();
    }
}
