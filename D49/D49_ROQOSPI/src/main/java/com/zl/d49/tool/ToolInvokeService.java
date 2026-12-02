package com.zl.d49.tool;

import com.zl.d49.access.AccessGuard;
import com.zl.d49.access.AccessPolicyService;
import com.zl.d49.access.AuthContext;
import com.zl.d49.access.AuthContextHolder;
import com.zl.d49.knowledge.retrieval.RetrievalException;
import com.zl.d49.tool.audit.ToolCallLedger;
import com.zl.d49.tool.audit.ToolCallLedgerEntry;
import com.zl.d49.tool.port.DataUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 工具唯一执行入口（任务书 §6.1/§6.4）：G1 参数 → G2 风险 → G3 权限 → G4 副作用+超时。
 *
 * <p>不变式收口：KP1 身份只读服务端上下文；KP2 Schema 合法≠允许执行；KP3 fail-closed；
 * KP4 跨租户与不存在同型；KP5 三分码；KP6 参数只存摘要；KP7 R3 不可达（目录构造期已拒，
 * 运行期仅剩写动词名启发）；KP8 超时不重试。</p>
 *
 * <p>权限判定全部委托 {@link AccessGuard}/{@link AccessPolicyService}（H5）：
 * 设备轴=非管理员时 {@code scopeFor(auth).deviceIds()} 精确命中（F06 既有集合成员语义，
 * "ALL" 字面量为行侧公共哨兵非设备号，入参命中即拒——评审 Q3 补注）。</p>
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
    private final Map<String, String> activeTrace = new ConcurrentHashMap<>();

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
                    Map.of());
        }

        // 契约版本一致性（KP10：声明版本与目录不符=旧口径调用，拒）
        if (request.catalogVersion() != null
                && !request.catalogVersion().isBlank()
                && !catalog.catalogVersion().equals(request.catalogVersion())) {
            return denied(toolName, ToolReasonCode.TOOL_ARGS_INVALID,
                    "catalogVersion 不符当前契约 " + catalog.catalogVersion(), started,
                    spec.timeoutMillis(), traceId, requestId, request.args());
        }

        // G1 参数门
        ToolArgumentValidator.ValidationResult vr = validator.validate(toolName, request.args());
        if (!vr.ok()) {
            return denied(toolName, vr.code(), vr.message(), started, spec.timeoutMillis(),
                    traceId, requestId, request.args());
        }

        // G2 风险门（结构上 R3 已在目录构造期拒载，此处为运行期双保险）
        if (spec.riskLevel() == ToolRiskLevel.R3_WRITE_FORBIDDEN
                || spec.sideEffect() == ToolSideEffect.DB_WRITE) {
            return denied(toolName, ToolReasonCode.TOOL_SIDE_EFFECT_FORBIDDEN,
                    "写语义工具禁止执行", started, spec.timeoutMillis(), traceId, requestId,
                    request.args());
        }

        // G3 权限门（身份只来自服务端 ThreadLocal，KP1）
        AuthContext auth = AuthContextHolder.get();
        if (auth == null) {
            return denied(toolName, ToolReasonCode.TOOL_DENIED_CONTEXT,
                    "缺少服务端可信身份，拒绝访问", started, spec.timeoutMillis(), traceId,
                    requestId, request.args());
        }
        AccessGuard guard = guardProvider.getIfAvailable();
        if (guard == null) {
            // access 体系未装配时身份面不可能有效（filter 缺席=ThreadLocal 恒空）；防御分支
            return denied(toolName, ToolReasonCode.TOOL_DENIED_CONTEXT,
                    "权限体系未装配", started, spec.timeoutMillis(), traceId, requestId,
                    request.args());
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
                    request.args());
        } catch (RetrievalException e) {
            return denied(toolName, mapAuthDeniedCode(toolName, e), "无权访问该资源",
                    started, spec.timeoutMillis(), traceId, requestId, request.args());
        }

        // G4 副作用+执行预算
        ToolPortExecutor executor = executors.get(toolName);
        if (executor == null) {
            return denied(toolName, ToolReasonCode.TOOL_DATA_UNAVAILABLE,
                    "端口未装配（能力关闭）", started, spec.timeoutMillis(), traceId, requestId,
                    request.args());
        }
        if (request.dryRun()) {
            return finish(toolName, spec, ToolStatus.OK, ToolReasonCode.TOOL_OK,
                    List.of(), 0, started, "ALLOW", traceId, requestId, auth, request.args());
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
        try {
            items = future.get(spec.timeoutMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true); // 不重试（KP8，调用计数=1 由 ToolTimeoutTest 断言）
            return finish(toolName, spec, ToolStatus.TIMEOUT, ToolReasonCode.TOOL_TIMEOUT,
                    List.of(), 0, started, "ALLOW", traceId, requestId, auth, request.args());
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof RetrievalException re
                    && String.valueOf(errorCodeOf(re)).startsWith("AUTH_")) {
                // D-15/R03：端口线程抛出的 **AUTH_*** 复用 G3 同一码表映射（判定权威
                // 只在 service，H5）。非 AUTH_ 前缀的 RetrievalException（如语料服务
                // 故障 RETRIEVAL_DOWN）**不是**越权——落 UPSTREAM_ERROR，禁伪装成
                // DENIED（v6 permissionRule"其余异常上抛禁伪装"，PF-08 同型）。
                return denied(toolName, mapAuthDeniedCode(toolName, re), "无权访问该资源",
                        started, spec.timeoutMillis(), traceId, requestId, request.args());
            }
            if (cause instanceof DataUnavailableException) {
                return finish(toolName, spec, ToolStatus.UNSUPPORTED,
                        ToolReasonCode.TOOL_DATA_UNAVAILABLE,
                        List.of(), 0, started, "ALLOW", traceId, requestId, auth, request.args());
            }
            return finish(toolName, spec, ToolStatus.ERROR, ToolReasonCode.TOOL_UPSTREAM_ERROR,
                    List.of(), 0, started, "ALLOW", traceId, requestId, auth, request.args());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return finish(toolName, spec, ToolStatus.ERROR, ToolReasonCode.TOOL_UPSTREAM_ERROR,
                    List.of(), 0, started, "ALLOW", traceId, requestId, auth, request.args());
        }

        // 结果裁剪（totalCount 保留裁剪前命中数）
        int total = items == null ? 0 : items.size();
        List<?> trimmed = items == null ? List.of()
                : (total > spec.maxResultItems() ? List.copyOf(items.subList(0, spec.maxResultItems()))
                        : List.copyOf(items));
        ToolStatus status = trimmed.isEmpty() ? ToolStatus.EMPTY : ToolStatus.OK;
        ToolReasonCode code = trimmed.isEmpty() ? ToolReasonCode.TOOL_EMPTY : ToolReasonCode.TOOL_OK;
        return finish(toolName, spec, status, code, trimmed, total, started, "ALLOW",
                traceId, requestId, auth, request.args());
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
                                       Map<String, Object> args) {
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
                traceId, requestId, auth, args);
    }

    private ToolExecutionResult finish(String toolName, ToolDefinitionSpec spec, ToolStatus status,
                                       ToolReasonCode code, List<?> items, int total, long started,
                                       String decision, String traceId, String requestId,
                                       AuthContext auth, Map<String, Object> args) {
        return finishSpecless(toolName, spec, status, code, items, total, started, decision,
                traceId, requestId, auth, args);
    }

    private ToolExecutionResult finishSpecless(String toolName, ToolDefinitionSpec spec,
                                               ToolStatus status, ToolReasonCode code,
                                               List<?> items, int total, long started,
                                               String decision, String traceId, String requestId,
                                               AuthContext auth, Map<String, Object> args) {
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
                targetRef(args),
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
                elapsed, timeout, entry);
    }

    /** targetRef：可寻址资源参数的 sha256 摘要（KP6 禁原文）。 */
    private static String targetRef(Map<String, Object> args) {
        // D49/D-19（审计面 1 键，非鉴权分支）：增 partRef——备件台账行以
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

    /** 链预算声明（多工具编排消费；本轮单调用=单工具，预算=超时同值）。 */
    public Duration chainBudget() {
        return Duration.ofMillis(ToolCatalog.TIMEOUT_MAX_MILLIS);
    }

    public void shutdown() {
        virtualThreads.shutdownNow();
    }
}
