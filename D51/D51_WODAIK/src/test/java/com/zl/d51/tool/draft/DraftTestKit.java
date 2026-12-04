package com.zl.d51.tool.draft;

import com.zl.d51.access.AccessGuard;
import com.zl.d51.access.AccessPolicyService;
import com.zl.d51.access.AuthContext;
import com.zl.d51.access.AuthContextHolder;
import com.zl.d51.tool.ToolArgumentValidator;
import com.zl.d51.tool.ToolCatalog;
import com.zl.d51.tool.ToolCatalogLoader;
import com.zl.d51.tool.ToolExecutionResult;
import com.zl.d51.tool.ToolInvocationRequest;
import com.zl.d51.tool.ToolInvokeService;
import com.zl.d51.tool.audit.ToolCallLedger;
import com.zl.d51.tool.config.ToolProperties;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * D51 工单草稿测试基座（范式来源：D50 {@code ToolTestKit}，数值与键一律本代自取）。
 *
 * <p><b>装载臂铁律沿用</b>（D49-E1 制度化教训）：用<b>真</b> {@link ToolCatalog}
 * + <b>真</b> {@link ToolArgumentValidator} + <b>真</b> {@link ToolInvokeService} 构造，
 * 禁 mock 契约装载链——否则「catalog v7 是否真能装载 7 枚」这件事就退化成文本比对。</p>
 *
 * <p><b>与 D50 基座的唯一差异</b>：目录改用<b>写面感知</b>构造重载
 * （{@code new ToolCatalog(loaded, properties, prodProfile)}），使「三闸」在测试里可控、
 * 可组合、可反证。D50 的六枚只读工具走单参版，判定路径逐字不变。</p>
 *
 * <p><b>夹具命名</b>：租户/用户一律 {@code two-fixture-} 前缀（§9.4-3 清理判据），
 * 设备/故障码用合法字符集形态（禁臆造型式导致 G1 先拒，那会让「写面被闸拒」的断言假绿）。</p>
 */
public final class DraftTestKit {

    public static final String TENANT = "two-fixture-tenant-d51";
    public static final String ACTOR = "two-fixture-user-d51";
    public static final String DEPT = "two-fixture-dept-d51";
    public static final String DEVICE = "two-fixture-DV51-1";
    public static final String FAULT = "E0501";
    public static final String SUMMARY = "主轴温升异常，冷却回路压力偏低，已现场确认无泄漏。";
    public static final String TOOL = "create_ticket_draft";
    public static final String CATALOG_VERSION = "v7";
    public static final long WINDOW_MILLIS = 3_600_000L;
    /** 窗口内基准时点（2026-12-04T09:00Z，桶边界无关值，避开整点）。 */
    public static final Instant BASE_INSTANT = Instant.parse("2026-12-04T09:00:30Z");

    private DraftTestKit() {
    }

    // ==================== 身份 ====================

    public static AuthContext user(String userId) {
        return new AuthContext(userId, TENANT, DEPT, Set.of(DEVICE), AuthContext.ROLE_USER);
    }

    /**
     * 管理员身份。
     *
     * <p>存在的必要：{@code query_ticket} 的权限规则实测为「requireAdmin 先于数据门，
     * 非管理员 → {@code TOOL_DENIED_ROLE}」（schema 原文 {@code x-permission-rule}）。
     * 隔离族要证明「建草稿后 query_ticket 的结果集里没有草稿」，必须先让该调用真的通过
     * 角色门，否则测的是角色拒绝而非结果集隔离。</p>
     */
    public static AuthContext admin(String userId) {
        return new AuthContext(userId, TENANT, DEPT, Set.of(DEVICE), AuthContext.ROLE_ADMIN);
    }

    public static void signIn(AuthContext auth) {
        AuthContextHolder.restore(auth);
    }

    public static void signOut() {
        AuthContextHolder.clear();
    }

    // ==================== 合法入参（取自 schema 原文 pattern） ====================

    public static Map<String, Object> validArgs() {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("deviceIdentifier", DEVICE);
        args.put("faultCode", FAULT);
        args.put("faultOccurredAt", java.time.LocalDateTime.ofInstant(BASE_INSTANT,
                java.time.ZoneOffset.UTC).withNano(0).toString());
        args.put("symptomSummary", SUMMARY);
        return args;
    }

    /** 覆盖必填四键＋可选来源键的完整入参。 */
    public static Map<String, Object> fullArgs(String sourceCandidateRef) {
        Map<String, Object> args = validArgs();
        args.put("sourceCandidateRef", sourceCandidateRef);
        return args;
    }

    // ==================== 配置 ====================

    /** 写面配置工厂（三闸中的两闸可独立开关）。 */
    public static ToolProperties writeProperties(boolean allowWrite, List<String> whitelist) {
        ToolProperties properties = new ToolProperties();
        properties.setEnabled(true);
        properties.setAllowWrite(allowWrite);
        properties.setWriteAllowedTools(whitelist);
        properties.setTicketDraftWindowMillis(WINDOW_MILLIS);
        return properties;
    }

    /** 标准放行配置（白名单命中 Java 权威集）。 */
    public static ToolProperties admittedProperties() {
        return writeProperties(true, List.of(TOOL));
    }

    // ==================== Harness ====================

    public record Harness(ToolInvokeService service, ToolCatalog catalog, ToolProperties properties,
                          Path ledgerFile) {

        public ToolExecutionResult call(String toolName, Map<String, Object> args) {
            return service.invoke(new ToolInvocationRequest(toolName, CATALOG_VERSION, args, false));
        }

        public ToolExecutionResult callDraft(Map<String, Object> args) {
            return call(TOOL, args);
        }

        public int ledgerLineCount() throws IOException {
            return Files.exists(ledgerFile) ? Files.readAllLines(ledgerFile).size() : 0;
        }

        public List<String> ledgerLines() throws IOException {
            return Files.exists(ledgerFile) ? Files.readAllLines(ledgerFile) : List.of();
        }

        /** 台账中属于本工具的行数（幂等族「每调用一行不合并」判据）。 */
        public long ledgerLinesOf(String toolName) throws IOException {
            return ledgerLines().stream().filter(l -> l.contains("\"toolName\":\"" + toolName + "\"")).count();
        }
    }

    /**
     * 装配基座。
     *
     * @param prodProfile 三闸之③（true＝写面必拒，且不靠改配置文件验证）
     */
    public static Harness harness(Path tmp, ToolProperties properties, boolean prodProfile,
                                  Map<String, ToolInvokeService.ToolPortExecutor> executors) {
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load(), properties, prodProfile);
        AccessPolicyService policy = new AccessPolicyService();
        AccessGuard guard = new AccessGuard(policy);
        Path ledgerFile = tmp.resolve("d51-draft-ledger.jsonl");
        ToolInvokeService service = new ToolInvokeService(catalog,
                new ToolArgumentValidator(catalog), new ToolCallLedger(ledgerFile),
                executors, providerOf(guard), policy);
        return new Harness(service, catalog, properties, ledgerFile);
    }

    /** 只装配桩执行器的最小基座（写面闸臂不需要真仓储）。 */
    public static Harness harnessWithStub(Path tmp, ToolProperties properties, boolean prodProfile,
                                          Supplier<List<Object>> draftSource) {
        Map<String, ToolInvokeService.ToolPortExecutor> executors = new LinkedHashMap<>();
        CountingExecutor stub = new CountingExecutor(draftSource, null);
        executors.put(TOOL, stub);
        LAST_STUB = stub;
        return harness(tmp, properties, prodProfile, executors);
    }

    private static CountingExecutor LAST_STUB;

    /** 最近一次装配的桩（断言「被闸拒时端口调用计数必须为 0」）。 */
    public static CountingExecutor lastStub() {
        return LAST_STUB;
    }

    // ==================== 桩执行器 ====================

    /** 带调用计数与可注入异常的执行器（禁 Mockito 打桩 varargs，同 D50 纪律）。 */
    public static final class CountingExecutor implements ToolInvokeService.ToolPortExecutor {
        private final Supplier<List<Object>> source;
        private final RuntimeException boom;
        private final AtomicInteger calls = new AtomicInteger();

        public CountingExecutor(Supplier<List<Object>> source, RuntimeException boom) {
            this.source = source;
            this.boom = boom;
        }

        @Override
        public List<?> execute(Map<String, Object> args) throws Exception {
            return execute(args, null);
        }

        @Override
        public List<?> execute(Map<String, Object> args, com.zl.d51.tool.ToolCallContext ctx)
                throws Exception {
            calls.incrementAndGet();
            if (boom != null) {
                throw boom;
            }
            return source == null ? List.of() : source.get();
        }

        public int calls() {
            return calls.get();
        }
    }

    /** 视图条目（实现 {@link ToolInvokeService.LedgerTarget}，验证 target_ref 通道）。 */
    public record TaggedDraft(String draftId, String status) implements ToolInvokeService.LedgerTarget {
        @Override
        public String ledgerTargetRef() {
            return draftId;
        }
    }

    public static Supplier<List<Object>> draftItems(String draftId) {
        return () -> {
            List<Object> out = new ArrayList<>();
            out.add(new TaggedDraft(draftId, TicketDraftStatus.PENDING_APPROVAL.name()));
            return out;
        };
    }

    @SuppressWarnings("unchecked")
    public static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = Mockito.mock(ObjectProvider.class);
        Mockito.when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }

    /** 台账 21 列逐字校验（§7.3：写面接入禁加第 22 列）。 */
    public static void assertLedgerStillTwentyOneKeys(String jsonLine) {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        try {
            Map<String, Object> parsed = mapper.convertValue(mapper.readTree(jsonLine),
                    mapper.getTypeFactory().constructMapType(LinkedHashMap.class, String.class, Object.class));
            assertThat(parsed.keySet()).hasSize(21);
            assertThat(parsed).doesNotContainKeys("idempotencyKey", "draftId", "reused", "symptomSummary");
            assertThat(parsed).containsKeys("ts", "toolName", "catalogVersion", "argsSha256",
                    "targetRef", "status", "reasonCode", "resultCount", "elapsedMillis",
                    "timeoutMillis", "remoteCalled");
        } catch (IOException e) {
            throw new IllegalStateException("台账行非合法 JSON（禁尾逗号/禁裸换行）: " + jsonLine, e);
        }
    }

    /** 集合等值（禁依赖顺序，Map.of 迭代序不保证）。 */
    public static void assertSameSet(Set<String> actual, Set<String> expected, String label) {
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(expected).containsExactlyInAnyOrderElementsOf(actual);
        org.junit.jupiter.api.Assertions.assertEquals(expected.size(), actual.size(), label + " 元素数不等");
    }
}
