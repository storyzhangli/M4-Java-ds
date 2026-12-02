package com.zl.d49.tool;

import com.zl.d49.access.AccessGuard;
import com.zl.d49.access.AccessPolicyService;
import com.zl.d49.access.AuthContext;
import com.zl.d49.access.AuthContextHolder;
import com.zl.d49.knowledge.KnowledgeChunk;
import com.zl.d49.knowledge.KnowledgeRetrievalService;
import com.zl.d49.tool.adapter.DisabledSparePartQueryAdapter;
import com.zl.d49.tool.adapter.TableOrDocSourcedSparePartAdapter;
import com.zl.d49.tool.audit.ToolCallLedger;
import com.zl.d49.tool.config.ToolAssemblyConfiguration;
import com.zl.d49.tool.port.DocumentAttributionPort;
import com.zl.d49.tool.port.model.AttributionStatus;
import com.zl.d49.tool.port.model.DocumentAttribution;
import com.zl.d49.tool.spare.TwoSparePartStockRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * D49 备件测试基座（Phase 2；复用 Phase 0 已验证范式）。
 *
 * <p>铁律（Phase 0 教训制度化）：JdbcTemplate 用<b>子类覆写</b>内存 fake，
 * 禁 Mockito stub varargs（matcher 不命中→静默空集合假绿）；行投影按
 * {@code STOCK_COLUMNS} 现场裁剪——"仓储没 SELECT 的列拿不到"忠实模拟真库
 * （updated_at/created_at 注入夹具也无法泄漏，D-15 结构防呆）。</p>
 *
 * <p>身份/权限全真实：真 {@link AccessPolicyService}（三键代数）+ 真
 * {@link AccessGuard} + {@link AuthContextHolder} 手装（D47/D48 惯例）。
 * 装配 executor 走 {@link ToolAssemblyConfiguration} 静态面（装配本身在测）。</p>
 */
public final class SpareTestKit {

    public static final String TENANT = "T-49";
    public static final String DEPT = "DEPT-A";
    public static final String DEPT_DENIED = "DEPT-B";
    public static final String DEVICE = "DV-OK-1";
    public static final String DEVICE_DENIED = "DV-X-9";
    public static final String DOC_DENIED = "DOC-ATTR-DENIED";
    public static final String DOC_PUBLIC = "DOC-PUB-1";
    public static final String DOC_UNKNOWN = "DOC-NOREG-1";

    /** §7.3 检索面白名单（9 字段，双向等集断言源）。 */
    public static final List<String> QUERY_WHITELIST = List.of(
            "partCode", "deviceModel", "partName", "sectionRef", "stockNote",
            "stockQuantity", "stockAvailability", "stockUnit", "stockUpdatedAt");

    /** §7.3 详情面白名单（8 字段）。 */
    public static final List<String> STOCK_WHITELIST = List.of(
            "partRef", "stockAvailability", "stockQuantity", "stockUnit",
            "stockUpdatedAt", "dataFreshness", "observedFrom", "stockNote");

    private SpareTestKit() {
    }

    // ==================== 身份 ====================

    public static AuthContext user(String userId) {
        return new AuthContext(userId, TENANT, DEPT, Set.of(DEVICE), AuthContext.ROLE_USER);
    }

    public static void signInAs(String userId) {
        AuthContextHolder.restore(user(userId));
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

    /**
     * 库存表内存 fake（路由按仓储真 SQL 常量匹配；未预期 SQL=AssertionError
     * 防走错路径假绿）。
     */
    public static final class SpareJdbc extends JdbcTemplate {

        public final List<Map<String, Object>> rows = new ArrayList<>();
        public final Set<String> presentTables = new HashSet<>();
        public final AtomicInteger selects = new AtomicInteger();
        /** 钩子：故障/慢源注入（异常上抛=service 分码，禁吞）。 */
        public Supplier<RuntimeException> failBefore = null;
        public long slowMillis = 0;

        public SpareJdbc() {
            presentTables.add(TwoSparePartStockRepository.STOCK_TABLE);
        }

        @Override
        public List<Map<String, Object>> queryForList(String sql, Object... args) {
            hook();
            selects.incrementAndGet();
            if (sql.contains("FROM " + TwoSparePartStockRepository.STOCK_TABLE + " WHERE id = ?")) {
                long id = ((Number) args[0]).longValue();
                return rows.stream().filter(r -> num(r.get("id")) == id)
                        .map(SpareJdbc::project).toList();
            }
            if (sql.contains("device_model = ?")) {
                String model = String.valueOf(args[0]);
                String like = String.valueOf(args[1]).replace("%", "");
                int limit = ((Number) args[3]).intValue();
                return rows.stream()
                        .filter(r -> model.equals(str(r.get("device_model")))
                                || (str(r.get("part_code")) != null
                                        && str(r.get("part_code")).contains(like))
                                || (str(r.get("part_name")) != null
                                        && str(r.get("part_name")).contains(like)))
                        .sorted((a, b) -> Long.compare(num(a.get("id")), num(b.get("id"))))
                        .limit(limit)
                        .map(SpareJdbc::project).toList();
            }
            throw new AssertionError("未预期的 SELECT（路由缺失即失败，防假绿）: " + sql);
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            hook();
            selects.incrementAndGet();
            if (sql.contains("information_schema.tables")) {
                return requiredType.cast(Integer.valueOf(
                        presentTables.contains(String.valueOf(args[0])) ? 1 : 0));
            }
            if (sql.contains("COUNT(*) FROM " + TwoSparePartStockRepository.STOCK_TABLE)) {
                return requiredType.cast(Long.valueOf(rows.size()));
            }
            throw new AssertionError("未预期的 queryForObject: " + sql);
        }

        @Override
        public int update(String sql, Object... args) {
            throw new AssertionError("单测禁达写面（生产链路 SELECT only，§7.4-④）: " + sql);
        }

        private void hook() {
            if (failBefore != null) {
                throw failBefore.get();
            }
            if (slowMillis > 0) {
                try {
                    Thread.sleep(slowMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        /** D-15 结构防呆：投影只回仓储 SELECT 列（夹具多带的键=真库"没选就拿不到"）。 */
        private static Map<String, Object> project(Map<String, Object> row) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (String col : List.of("id", "part_code", "part_name", "device_model",
                    "stock_quantity", "stock_unit", "data_as_of", "source_ref",
                    "tenant_id", "dept_id", "device_id", "record_hash")) {
                if (row.containsKey(col)) {
                    out.put(col, row.get(col));
                }
            }
            return out;
        }

        private static long num(Object v) {
            return v instanceof Number n ? n.longValue() : 0;
        }

        private static String str(Object v) {
            return v == null ? null : String.valueOf(v);
        }
    }

    /** 归因 stub（resolve 计数=G-1 memo 断言源；未登记文档→UNKNOWN 真实语义）。 */
    public static final class StubAttribution implements DocumentAttributionPort {
        public final Map<String, DocumentAttribution> byDoc = new HashMap<>();
        public final AtomicInteger resolves = new AtomicInteger();
        /** 非越权故障注入（上抛→UPSTREAM_ERROR，禁伪装成 DENIED/EMPTY，PF-08 同型）。 */
        public RuntimeException boom = null;

        @Override
        public DocumentAttribution resolve(String documentId) {
            resolves.incrementAndGet();
            if (boom != null) {
                throw boom;
            }
            if (documentId == null || documentId.isBlank()) {
                return DocumentAttribution.unknown(documentId);
            }
            return byDoc.getOrDefault(documentId, DocumentAttribution.unknown(documentId));
        }
    }

    public static DocumentAttribution attributed(String docId, String dept, String device) {
        return DocumentAttribution.attributed(docId, TENANT, dept, device, "1");
    }

    public static DocumentAttribution publicDoc(String docId) {
        return DocumentAttribution.publicOf(docId, "1");
    }

    /** 档②语料 fake（谓词消费面真实执行：filter 由 adapter 传入，前移语义可测）。 */
    public static KnowledgeRetrievalService retrievalReturning(List<KnowledgeChunk> chunks,
                                                              AtomicInteger calls,
                                                              Supplier<RuntimeException> fail) {
        return new KnowledgeRetrievalService(null, null) {
            @Override
            public List<KnowledgeChunk> search(String query,
                                               java.util.function.Predicate<KnowledgeChunk> f) {
                calls.incrementAndGet();
                if (fail != null) {
                    throw fail.get();
                }
                return chunks.stream().filter(f).toList();
            }

            @Override
            public List<KnowledgeChunk> search(String query) {
                return search(query, c -> true);
            }
        };
    }

    public static KnowledgeChunk corpusChunk(String docId, String chunkId, String section) {
        return new KnowledgeChunk(docId, chunkId, "备件相关章节 " + chunkId, "manual",
                section, 1, "更换备件按规范登记备件号后关单。", null);
    }

    // ==================== 夹具行 ====================

    /** 库存表夹具行（键名=库列名 snake_case；多带的 updated_at 键由投影剥离）。 */
    public static Map<String, Object> stockRow(long id, String partCode, String partName,
                                               String deviceModel, Long qty, String unit,
                                               LocalDateTime dataAsOf, String sourceRef,
                                               String tenant, String dept, String device) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("part_code", partCode);
        row.put("part_name", partName);
        row.put("device_model", deviceModel);
        row.put("stock_quantity", qty);
        row.put("stock_unit", unit);
        row.put("availability", qty == null ? "UNKNOWN" : (qty == 0 ? "OUT_OF_STOCK" : "IN_STOCK"));
        row.put("data_as_of", dataAsOf == null ? null : Timestamp.valueOf(dataAsOf));
        row.put("source_ref", sourceRef);
        row.put("tenant_id", tenant);
        row.put("dept_id", dept);
        row.put("device_id", device);
        // 伪造诱饵（D-15 反例必杀）：行写入时间≠观测时点，若仓储误投本列立即显形
        row.put("updated_at", Timestamp.valueOf(LocalDateTime.of(2099, 1, 1, 0, 0)));
        return row;
    }

    /** 公共无主行（三键 NULL，与 knowledge_document 无主登记行同口径）。 */
    public static Map<String, Object> publicRow(long id, String partCode, Long qty) {
        return publicRow(id, partCode, "主轴轴承", qty);
    }

    /** 公共无主行（name 可控，用于谓词 LIKE 命中面）。 */
    public static Map<String, Object> publicRow(long id, String partCode, String name, Long qty) {
        return stockRow(id, partCode, name, "CNC-850", qty, "个",
                LocalDateTime.now().minusDays(1), partCode, null, null, null);
    }

    // ==================== Harness ====================

    public record Harness(
            ToolInvokeService service,
            ToolCatalog catalog,
            TwoSparePartStockRepository repository,
            SpareJdbc jdbc,
            StubAttribution attribution,
            AtomicInteger queryCalls,
            AtomicInteger stockCalls,
            Path ledgerFile) {

        public ToolExecutionResult query(Map<String, Object> args) {
            return service.invoke(new ToolInvocationRequest("query_spare_part", "v6", args, false));
        }

        public ToolExecutionResult stock(String partRef) {
            return service.invoke(new ToolInvocationRequest("get_spare_part_stock", "v6",
                    Map.of("partRef", partRef), false));
        }

        public List<String> ledgerLines() throws IOException {
            return Files.readAllLines(ledgerFile);
        }
    }

    public static Harness harness(Path tmp, SpareJdbc jdbc, StubAttribution attribution,
                                  KnowledgeRetrievalService retrieval) {
        return harness(tmp, jdbc, attribution, retrieval, 30);
    }

    /** 全真实链（catalog classpath v6 + 真 validator/guard/policy + TempDir 台账）。 */
    public static Harness harness(Path tmp, SpareJdbc jdbc, StubAttribution attribution,
                                  KnowledgeRetrievalService retrieval, int staleAfterDays) {
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
        AccessPolicyService policy = new AccessPolicyService();
        AccessGuard guard = new AccessGuard(policy);
        TwoSparePartStockRepository repository = new TwoSparePartStockRepository(jdbc);
        TableOrDocSourcedSparePartAdapter adapter = new TableOrDocSourcedSparePartAdapter(
                repository, providerOf(guard), attribution, providerOf(retrieval),
                providerOf(null), new DisabledSparePartQueryAdapter(), staleAfterDays);
        AtomicInteger queryCalls = new AtomicInteger();
        AtomicInteger stockCalls = new AtomicInteger();
        Map<String, ToolInvokeService.ToolPortExecutor> executors = Map.of(
                "query_spare_part", counting(
                        ToolAssemblyConfiguration.spareQueryExecutor(adapter), queryCalls),
                "get_spare_part_stock", counting(
                        ToolAssemblyConfiguration.spareStockExecutor(adapter), stockCalls));
        Path ledgerFile = tmp.resolve("d49-spare-test-ledger.jsonl");
        ToolInvokeService service = new ToolInvokeService(catalog,
                new ToolArgumentValidator(catalog), new ToolCallLedger(ledgerFile),
                executors, providerOf(guard), policy);
        return new Harness(service, catalog, repository, jdbc, attribution, queryCalls,
                stockCalls, ledgerFile);
    }

    /** 默认空态基座（表在场、0 行、语料空、无归因登记）。 */
    public static Harness emptyHarness(Path tmp) {
        return harness(tmp, new SpareJdbc(), new StubAttribution(),
                retrievalReturning(List.of(), new AtomicInteger(), null));
    }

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

    /** 连接故障注入源（T-P23 四源之一）。 */
    public static Supplier<RuntimeException> connectionFailure() {
        return () -> new DataAccessResourceFailureException("HikariPool-1 down（fixture）");
    }
}
