package com.zl.d48.tool;

import com.zl.d48.access.AccessGuard;
import com.zl.d48.access.AccessPolicyService;
import com.zl.d48.access.AuthContext;
import com.zl.d48.access.AuthContextHolder;
import com.zl.d48.equipment.EquipmentCandidateExtractor;
import com.zl.d48.equipment.EquipmentClarificationPolicy;
import com.zl.d48.equipment.EquipmentInformationExtractor;
import com.zl.d48.equipment.model.EquipmentTicketCandidate;
import com.zl.d48.history.ChatHistoryService;
import com.zl.d48.tool.adapter.SessionDerivedTicketAdapter;
import com.zl.d48.tool.audit.ToolCallLedger;
import com.zl.d48.tool.config.ToolAssemblyConfiguration;
import com.zl.d48.tool.port.DataUnavailableException;
import com.zl.d48.tool.port.SessionEquipmentFactReader;
import com.zl.d48.tool.port.model.EquipmentFactSource;
import org.springframework.beans.factory.ObjectProvider;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * D48 工单工具测试基座（D48 首个测试面，test=0 连坐终结件）。
 *
 * <p>夹具纪律（F17/D47 教训）：派生链三段组件全部 new 真实实例，消息文本按真实
 * extractor 正则构造（生产同型），杜绝"假夹具→假绿"。端口调用计数用装饰器包住
 * <b>真实装配 executor</b>（ToolAssemblyConfiguration 静态面），同时测装配本身。</p>
 *
 * <p>身份面全部真实：{@link AuthContextHolder} ThreadLocal 手装 + 真
 * {@link AccessGuard}（其 require/requireAdmin 即读该 ThreadLocal）+ 匿名
 * {@link AccessPolicyService}（scopeFor 全放行，设备轴非本工具焦点）。</p>
 */
public final class TicketTestKit {

    /** 生产同型语料：命中 IDENTIFIER/MODEL/ONSET/SYMPTOM/FAULT_CODE 全部真实正则。 */
    public static final String MSG_IDENTITY = "数控机床，设备编号是 CNC-A7，型号是 VMC-850。";
    public static final String MSG_SYMPTOM = "今天主轴持续过热，温度到68度，报警码 E-102 反复出现。";
    public static final List<String> DERIVABLE_MESSAGES = List.of(MSG_IDENTITY, MSG_SYMPTOM);

    public record Harness(
            ToolInvokeService service,
            ToolCatalog catalog,
            Path ledgerFile,
            AtomicInteger queryCalls,
            AtomicInteger detailCalls,
            SessionDerivedTicketAdapter adapter) {

        public ToolExecutionResult query(Map<String, Object> args) {
            return service.invoke(new ToolInvocationRequest("query_ticket", "v5", args, false));
        }

        public ToolExecutionResult detail(Map<String, Object> args) {
            return service.invoke(new ToolInvocationRequest("get_ticket_detail", "v5", args, false));
        }

        public List<String> ledgerLines() throws IOException {
            return java.nio.file.Files.readAllLines(ledgerFile);
        }
    }

    private TicketTestKit() {
    }

    // ==================== 身份 ====================

    public static AuthContext auth(String userId, String tenantId, String role) {
        return new AuthContext(userId, tenantId, "DEPT-1", Set.of("ALL"), role);
    }

    /** 登录态手装（D47 惯例）：测试内 signInAs 后必须 @AfterEach signOut。 */
    public static void signInAs(String userId, String role) {
        AuthContextHolder.restore(auth(userId, "T-D48", role));
    }

    public static void signOut() {
        AuthContextHolder.clear();
    }

    // ==================== 桩件 ====================

    @SuppressWarnings("unchecked")
    public static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }

    /** 全放行 scope（租户/设备轴哨兵 ALL；admin 标志跟随 role）。 */
    public static AccessPolicyService policyAllowAll() {
        return new AccessPolicyService() {
            @Override
            public AccessPolicyService.PermissionScope scopeFor(AuthContext context) {
                return new AccessPolicyService.PermissionScope(
                        context.tenantId(), Set.of("ALL"), Set.of("ALL"), context.isAdmin());
            }
        };
    }

    /** 会话含可派生消息（生产同型三段链真实执行）。 */
    public static SessionEquipmentFactReader readerReturning(List<String> messages) {
        return (actor, sessionId) -> new EquipmentFactSource("sess-" + actor, actor, messages);
    }

    /** KP4 通道：历史层不可达 → TOOL_DATA_UNAVAILABLE（禁 EMPTY）。 */
    public static SessionEquipmentFactReader readerUnavailable() {
        return (actor, sessionId) -> {
            throw new DataUnavailableException("历史层不可达（fixture）");
        };
    }

    /** D-04 同型归属异常 → AUTH_FORBIDDEN 桥 → DENIED_SCOPE。 */
    public static SessionEquipmentFactReader readerForbidden() {
        return (actor, sessionId) -> {
            throw new IllegalArgumentException("会话不存在或无权访问");
        };
    }

    /** IO 故障 → UPSTREAM_ERROR（禁降级 OK/EMPTY）。 */
    public static SessionEquipmentFactReader readerIo() {
        return (actor, sessionId) -> {
            throw new IOException("redis down（fixture）");
        };
    }

    /** 慢源（超时断言用，T-P18）：读一次计一次，验证不重试。 */
    public static SessionEquipmentFactReader readerSlow(long sleepMillis, AtomicInteger reads) {
        return (actor, sessionId) -> {
            reads.incrementAndGet();
            try {
                Thread.sleep(sleepMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new EquipmentFactSource("sess-" + actor, actor, DERIVABLE_MESSAGES);
        };
    }

    // ==================== 合成候选（D-06 裁剪证伪面） ====================

    /** 造第 i 个合成候选（内容哈希互异，deviceIdentifier 随 i 变）。 */
    public static EquipmentTicketCandidate syntheticCandidate(int index) {
        return new EquipmentTicketCandidate(
                "合成症状摘要 " + index,
                com.zl.d48.equipment.model.TicketCategory.MECHANICAL,
                "MODEL-" + index,
                "E-" + (200 + index),
                "DEV-SYNTH-" + index,
                List.of("合成现象A-" + index, "合成现象B-" + index),
                List.of("请补充设备型号等身份信息", "请补充安全状态"),
                "不确定性说明 " + index,
                com.zl.d48.equipment.model.CandidateStatus.CANDIDATE,
                com.zl.d48.equipment.model.CandidateSourceType.CONVERSATION_SUMMARY,
                true);
    }

    /** 症状超长/超量反例夹具（T-P17 白名单截断面）。 */
    public static EquipmentTicketCandidate oversizedCandidate() {
        List<String> manySymptoms = java.util.stream.IntStream.rangeClosed(1, 8)
                .mapToObj(i -> "S".repeat(260) + "-现象" + i)
                .toList();
        return new EquipmentTicketCandidate(
                "T".repeat(400),
                com.zl.d48.equipment.model.TicketCategory.SAFETY_RISK,
                "MODEL-X",
                "E-999",
                "DEV-OVER",
                manySymptoms,
                List.of("请补充设备型号等身份信息", "请补充观察到的具体现象", "请补充安全状态",
                        "请提供故障码", "其它待补充项"),
                "U".repeat(400),
                com.zl.d48.equipment.model.CandidateStatus.NEEDS_CLARIFICATION,
                com.zl.d48.equipment.model.CandidateSourceType.CONVERSATION_SUMMARY,
                true);
    }

    // ==================== 装配 harness ====================

    public static Harness harness(Path tmp, SessionEquipmentFactReader reader) {
        return harness(tmp, reader, providerOf(null), null);
    }

    public static Harness harness(Path tmp, SessionEquipmentFactReader reader,
                                  ObjectProvider<ChatHistoryService> history) {
        return harness(tmp, reader, history, null);
    }

    /**
     * 组装全真实链：catalog classpath v5 + 真 validator + TempDir ledger +
     * 真装配 executor（计数装饰）+ 真 guard。
     *
     * @param overrideCandidates 非 null 时以测试子类覆写派生 seam（合成多候选，D-06）
     */
    public static Harness harness(Path tmp, SessionEquipmentFactReader reader,
                                  ObjectProvider<ChatHistoryService> history,
                                  List<EquipmentTicketCandidate> overrideCandidates) {
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
        AtomicInteger queryCalls = new AtomicInteger();
        AtomicInteger detailCalls = new AtomicInteger();
        SessionDerivedTicketAdapter adapter = new SessionDerivedTicketAdapter(
                reader, history,
                new EquipmentInformationExtractor(), new EquipmentClarificationPolicy(),
                new EquipmentCandidateExtractor()) {
            @Override
            protected List<EquipmentTicketCandidate> deriveCandidates(String actorUserId) {
                return overrideCandidates != null
                        ? overrideCandidates
                        : super.deriveCandidates(actorUserId);
            }
        };
        Path ledgerFile = tmp.resolve("d48-test-ledger.jsonl");
        Map<String, ToolInvokeService.ToolPortExecutor> executors = Map.of(
                "query_ticket", counting(
                        ToolAssemblyConfiguration.ticketQueryExecutor(adapter), queryCalls),
                "get_ticket_detail", counting(
                        ToolAssemblyConfiguration.ticketDetailExecutor(adapter), detailCalls));
        AccessPolicyService policy = policyAllowAll();
        ToolInvokeService service = new ToolInvokeService(catalog,
                new ToolArgumentValidator(catalog),
                new ToolCallLedger(ledgerFile),
                executors, providerOf(new AccessGuard(policy)), policy);
        return new Harness(service, catalog, ledgerFile, queryCalls, detailCalls, adapter);
    }

    /** 端口调用计数装饰器（G-3"角色先于数据/零执行"断言面）。 */
    public static ToolInvokeService.ToolPortExecutor counting(
            ToolInvokeService.ToolPortExecutor delegate, AtomicInteger calls) {
        return new ToolInvokeService.ToolPortExecutor() {
            @Override
            public List<?> execute(Map<String, Object> args) throws Exception {
                calls.incrementAndGet();
                return delegate.execute(args);
            }

            @Override
            public List<?> execute(Map<String, Object> args, ToolCallContext ctx) throws Exception {
                calls.incrementAndGet();
                return delegate.execute(args, ctx);
            }
        };
    }

    /** 本人视角的合法 CAND- ref（与 adapter 派生算法一致，静态面复用）。 */
    public static String refFor(String actorUserId, EquipmentTicketCandidate candidate) {
        return SessionDerivedTicketAdapter.refOf(actorUserId, candidate);
    }

    /** 异主 namespace 的合法形态 ref（ownerTag 属 otherActor；current 用户调用必 DENIED_SCOPE）。 */
    public static String foreignRefLike(String otherActorUserId) {
        return "CAND-" + ToolCallLedger.sha256Hex(otherActorUserId).substring(0, 4) + "01234567";
    }
}

