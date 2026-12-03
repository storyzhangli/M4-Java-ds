package com.zl.d50.tool;

import com.zl.d50.access.AccessGuard;
import com.zl.d50.access.AccessPolicyService;
import com.zl.d50.access.AuthContext;
import com.zl.d50.access.AuthContextHolder;
import com.zl.d50.tool.audit.ToolCallLedger;
import com.zl.d50.tool.config.ToolBudgetGuard;
import com.zl.d50.tool.config.ToolProperties;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * D50 工具面测试基座（首基线；0 个 {@code @Test}，纯构造面）。
 *
 * <p><b>装载臂铁律</b>（D49-E1 教训制度化）：一律用<b>真</b> {@link ToolCatalog}
 * （从 classpath 读 v6 契约 + 六 schema）+ <b>真</b> {@link ToolArgumentValidator}
 * + <b>真</b> {@link ToolInvokeService} 构造，禁 mock 契约装载链——D49 曾因
 * "只做磁盘文本比对、无装载臂"让 202 字超限缺陷潜伏到冒烟才炸。</p>
 *
 * <p><b>计数三层分列</b>（§3-3）：桩执行器同时记「调用次数」与「并发峰值」，
 * 前者证不重试 / 不静默丢弃，后者证并发闸真有在途概念（禁把 perTurn 与 in-flight 混用）。</p>
 *
 * <p>身份走真 {@link AuthContextHolder}（KP1 同源）；时钟可注入，使窗口滚动与链时
 * 累计可确定性断言（禁 sleep 等真实 60 s 窗口）。</p>
 */
public final class ToolTestKit {

    public static final String TENANT = "T-50";
    public static final String DEPT = "DEPT-A";
    public static final String DEVICE = "DV-50-1";
    public static final String CATALOG_VERSION = "v6";

    /** 六枚契约名（F10 实测；禁增删，增删即改契约须熔断）。 */
    public static final List<String> TOOLS = List.of(
            "get_device_status", "get_spare_part_stock", "get_ticket_detail",
            "query_spare_part", "query_ticket", "search_fault_manual");

    /** 逐工具最小合法入参（取自 schema 原文 pattern，禁臆造型式）。 */
    public static final Map<String, Map<String, Object>> VALID_ARGS = Map.of(
            "search_fault_manual", Map.of("query", "主轴过热报警怎么处理", "topK", 3),
            "get_device_status", Map.of("deviceId", "DV-50-1"),
            "query_ticket", Map.of("deviceIdentifier", "DV-50-1"),
            "get_ticket_detail", Map.of("ticketRef", "CAND-0123456789ab"),
            "query_spare_part", Map.of("deviceModel", "CNC-850"),
            "get_spare_part_stock", Map.of("partRef", "SPARE-UNKNOWN"));

    private ToolTestKit() {
    }

    // ==================== 身份 ====================

    public static AuthContext user(String userId) {
        return new AuthContext(userId, TENANT, DEPT, Set.of(DEVICE), AuthContext.ROLE_USER);
    }

    public static AuthContext admin(String userId) {
        return new AuthContext(userId, TENANT, DEPT, Set.of(DEVICE), AuthContext.ROLE_ADMIN);
    }

    public static void signIn(AuthContext auth) {
        AuthContextHolder.restore(auth);
    }

    public static void signOut() {
        AuthContextHolder.clear();
    }

    // ==================== 桩执行器 ====================

    /** 可控执行器：调用计数 + 在途峰值 + 注入延迟/异常/条目数（禁 Mockito 打桩 varargs）。 */
    public static final class StubExecutor implements ToolInvokeService.ToolPortExecutor {
        private final Supplier<List<Object>> source;
        private final long holdMillis;
        private final RuntimeException boom;
        private final AtomicInteger calls = new AtomicInteger();
        private final AtomicInteger inFlight = new AtomicInteger();
        private final AtomicInteger peakInFlight = new AtomicInteger();

        public StubExecutor(Supplier<List<Object>> source) {
            this(source, 0L, null);
        }

        public StubExecutor(Supplier<List<Object>> source, long holdMillis, RuntimeException boom) {
            this.source = source;
            this.holdMillis = holdMillis;
            this.boom = boom;
        }

        @Override
        public List<?> execute(Map<String, Object> args) throws Exception {
            int now = inFlight.incrementAndGet();
            peakInFlight.accumulateAndGet(now, Math::max);
            calls.incrementAndGet();
            try {
                if (holdMillis > 0) {
                    Thread.sleep(holdMillis);
                }
                if (boom != null) {
                    throw boom;
                }
                return source.get();
            } finally {
                inFlight.decrementAndGet();
            }
        }

        public int calls() {
            return calls.get();
        }

        public int peakInFlight() {
            return peakInFlight.get();
        }
    }

    /** 生成 n 条目的假视图（结构不参与断言，只为结果规模闸提供条数）。 */
    public static Supplier<List<Object>> items(int n) {
        return () -> {
            List<Object> out = new ArrayList<>();
            for (int i = 1; i <= n; i++) {
                out.add(Map.of("row", i));
            }
            return out;
        };
    }

    // ==================== Harness ====================

    public record Harness(ToolInvokeService service, ToolCatalog catalog, ToolProperties properties,
                          Map<String, StubExecutor> stubs, Path ledgerFile) {

        public ToolExecutionResult call(String toolName, Map<String, Object> args) {
            return call(toolName, args, false);
        }

        public ToolExecutionResult call(String toolName, Map<String, Object> args, boolean dryRun) {
            return service.invoke(new ToolInvocationRequest(toolName, CATALOG_VERSION, args, dryRun));
        }

        /** 绕过契约版本一致性检查（专测"版本不符"臂）。 */
        public ToolExecutionResult callWithVersion(String toolName, Map<String, Object> args, String version) {
            return service.invoke(new ToolInvocationRequest(toolName, version, args, false));
        }

        public int ledgerLineCount() throws IOException {
            return Files.exists(ledgerFile) ? Files.readAllLines(ledgerFile).size() : 0;
        }

        public List<String> ledgerLines() throws IOException {
            return Files.exists(ledgerFile) ? Files.readAllLines(ledgerFile) : List.of();
        }

        public StubExecutor stub(String toolName) {
            return stubs.get(toolName);
        }
    }

    /** 默认基座：6 工具全装配、空结果、阈值取冻结默认值。 */
    public static Harness harness(Path tmp) throws Exception {
        return harness(tmp, new ToolProperties(), name -> java.util.Collections::emptyList, (LongSupplier) null);
    }

    /**
     * 全参基座。
     *
     * @param properties 预算阈值载体（含 D50 新增四键）
     * @param source     每工具假数据源（null→空列表）
     * @param clock      预算时钟（null→系统时钟；窗口滚动断言必注入）
     */
    public static Harness harness(Path tmp, ToolProperties properties,
                                  java.util.function.Function<String, Supplier<List<Object>>> source,
                                  LongSupplier clock) throws Exception {
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
        AccessPolicyService policy = new AccessPolicyService();
        AccessGuard guard = new AccessGuard(policy);

        Map<String, StubExecutor> stubs = new java.util.LinkedHashMap<>();
        Map<String, ToolInvokeService.ToolPortExecutor> executors = new java.util.LinkedHashMap<>();
        for (String name : catalog.names()) {
            Supplier<List<Object>> supplier = source == null ? List::of : source.apply(name);
            StubExecutor stub = new StubExecutor(supplier);
            stubs.put(name, stub);
            executors.put(name, stub);
        }
        Path ledgerFile = tmp.resolve("d50-test-ledger.jsonl");
        ToolInvokeService service = new ToolInvokeService(catalog,
                new ToolArgumentValidator(catalog), new ToolCallLedger(ledgerFile),
                executors, providerOf(guard), policy);
        service.attachBudgetGuard(clock == null
                ? new ToolBudgetGuard(properties) : new ToolBudgetGuard(properties, clock));
        return new Harness(service, catalog, properties, Collections.unmodifiableMap(stubs), ledgerFile);
    }

    /** 带执行器自定义的基座（并发/超时臂需要慢执行器或抛异常执行器）。 */
    public static Harness harness(Path tmp, ToolProperties properties,
                                  Map<String, ToolInvokeService.ToolPortExecutor> executors,
                                  LongSupplier clock) throws Exception {
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
        AccessPolicyService policy = new AccessPolicyService();
        AccessGuard guard = new AccessGuard(policy);
        Path ledgerFile = tmp.resolve("d50-test-ledger.jsonl");
        ToolInvokeService service = new ToolInvokeService(catalog,
                new ToolArgumentValidator(catalog), new ToolCallLedger(ledgerFile),
                executors, providerOf(guard), policy);
        service.attachBudgetGuard(clock == null
                ? new ToolBudgetGuard(properties) : new ToolBudgetGuard(properties, clock));
        Map<String, StubExecutor> stubs = new java.util.LinkedHashMap<>();
        executors.forEach((k, v) -> stubs.put(k, v instanceof StubExecutor s ? s : null));
        return new Harness(service, catalog, properties, stubs, ledgerFile);
    }

    /** 慢执行器（并发轴/超时臂用；holdMillis 必小于 timeoutMillis 否则落 TIMEOUT 语义）。 */
    public static StubExecutor slow(Supplier<List<Object>> source, long holdMillis) {
        return new StubExecutor(source, holdMillis, null);
    }

    public static StubExecutor throwing(RuntimeException boom) {
        return new StubExecutor(List::of, 0L, boom);
    }

    @SuppressWarnings("unchecked")
    public static <T> org.springframework.beans.factory.ObjectProvider<T> providerOf(T instance) {
        org.springframework.beans.factory.ObjectProvider<T> provider =
                org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class);
        org.mockito.Mockito.when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }

    /** 台账 21 列逐字校验（§5.2-7/KP03：预算三轴禁进台账）。 */
    public static void assertLedgerStillTwentyOneKeys(String jsonLine) {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        Map<String, Object> parsed = mapper.convertValue(readTree(jsonLine),
                mapper.getTypeFactory().constructMapType(java.util.LinkedHashMap.class,
                        String.class, Object.class));
        assertThat(parsed.keySet()).hasSize(21);
        assertThat(parsed).doesNotContainKeys("budgetUsed", "budgetLimit", "perTurn", "budgetGate");
        assertThat(parsed).containsKeys("ts", "toolName", "catalogVersion", "argsSha256",
                "targetRef", "status", "reasonCode", "resultCount", "elapsedMillis",
                "timeoutMillis", "remoteCalled");
    }

    static com.fasterxml.jackson.databind.JsonNode readTree(String json) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
        } catch (IOException e) {
            throw new IllegalStateException("台账行非合法 JSON（禁尾逗号/禁裸换行）: " + json, e);
        }
    }
}
