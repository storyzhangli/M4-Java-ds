package com.zl.d54.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d54.access.AccessGuard;
import com.zl.d54.access.AccessPolicyService;
import com.zl.d54.access.AuthContext;
import com.zl.d54.access.AuthContextHolder;
import com.zl.d54.tool.audit.ToolCallLedger;
import com.zl.d54.tool.audit.ToolExecutionRecord;
import com.zl.d54.tool.audit.ToolExecutionRecordLedger;
import com.zl.d54.tool.config.ToolBudgetGuard;
import com.zl.d54.tool.config.ToolProperties;
import com.zl.d54.tool.config.ToolRetryPolicy;
import com.zl.d54.tool.adapter.CreateTicketDraftToolAdapter;
import com.zl.d54.tool.draft.MybatisTicketDraftRepository;
import com.zl.d54.tool.draft.TicketDraftRepository;
import com.zl.d54.tool.draft.mapper.TwoTicketDraftMapper;
import com.mysql.cj.jdbc.MysqlDataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.beans.factory.ObjectProvider;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * D53 测试基座（纯 Java 构造，<b>不启 Spring 容器</b>）。
 *
 * <p>手法来源与偏离说明：</p>
 * <ul>
 * <li>{@link #providerOf(Object)} 的 {@code Proxy} 实现照抄 D52
 * {@code ApprovalTestKit#providerOf}（{@code ObjectProvider} 是 Spring 接口，
 * 用动态代理只实现 {@code getIfAvailable}，避免引入 mockito 造假绿——
 * 项目规则「禁以不匹配 Stub 制造假绿」）；</li>
 * <li>catalog / validator / ledger / 执行器表全部<b>生产真件</b>，唯一替身是被测的
 * <b>端口层</b>（{@code FaultInjectingToolPortExecutor} 装饰真实端口），
 * 因此断言落在 {@code ToolInvokeService} 的真实重试环上，不是替身行为（§13-5）。</li>
 * <li>写面臂需 {@code allowWrite=true}：由 {@link #writeProps(int)} 构造
 * {@code new ToolCatalog(loaded, props, false)}（{@code prodProfile=false} 即非生产），
 * 这是装配点同口径的三闸形态，<b>不为测试另开放行通道</b>。</li>
 * </ul>
 *
 * <p>真库口令纪律（§0.3 + 用户长期口径）：只从环境变量 {@code MYSQL_PASSWORD} 取；
 * 缺失时回落 <b>{@code src/main/resources/application.yml} 冒号后的本机开发默认值</b>
 * （该文件 L13 已成文说明）。<b>本类与任何测试件都不得出现口令字面量</b>
 * （D51 因把占位默认口令写进证据件返工过一次）。</p>
 */
public final class D54TestKit {

    public static final String TENANT = "two-fixture-d54";
    public static final String OTHER_TENANT = "two-fixture-d54-other";
    public static final String DEPT = "two-fixture-dept";
    public static final String DEVICE = "two-fixture-DV54";
    public static final String ADMIN_A = "two-fixture-admin-a";
    public static final String USER_U = "two-fixture-user-u";

    /** 只读面最常用的合法入参（G1 必过）。 */
    public static final String MANUAL = "search_fault_manual";
    public static final String DEVICE_STATUS = "get_device_status";
    public static final String TICKET = "query_ticket";
    public static final String DRAFT = "create_ticket_draft";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static volatile SqlSessionFactory dbFactory;
    private static volatile MysqlDataSource dbSource;
    private static volatile String probeError;

    private D54TestKit() {
    }

    // ==================== 身份 ====================

    public static AuthContext admin(String userId) {
        return new AuthContext(userId, TENANT, DEPT, Set.of(DEVICE), AuthContext.ROLE_ADMIN);
    }

    public static AuthContext user(String userId) {
        return new AuthContext(userId, TENANT, DEPT, Set.of(DEVICE), AuthContext.ROLE_USER);
    }

    public static AuthContext foreignAdmin(String userId) {
        return new AuthContext(userId, OTHER_TENANT, OTHER_TENANT, Set.of("other-device"),
                AuthContext.ROLE_ADMIN);
    }

    public static void signIn(AuthContext context) {
        AuthContextHolder.restore(context);
    }

    public static void signOut() {
        AuthContextHolder.clear();
    }

    // ==================== Spring 接口替身 ====================

    @SuppressWarnings("unchecked")
    public static <T> ObjectProvider<T> providerOf(T instance) {
        return (ObjectProvider<T>) java.lang.reflect.Proxy.newProxyInstance(
                D54TestKit.class.getClassLoader(), new Class<?>[]{ObjectProvider.class},
                (proxy, method, args) -> "getIfAvailable".equals(method.getName())
                        ? instance : null);
    }

    public static <T> ObjectProvider<T> emptyProvider() {
        return providerOf(null);
    }

    public static AccessGuard realGuard() {
        return new AccessGuard(new AccessPolicyService());
    }

    // ==================== 配置面 ====================

    /** 只读部署配置（写面关；{@code app.tool.enabled=true} 语义等价）。 */
    public static ToolProperties readOnlyProps() {
        ToolProperties p = new ToolProperties();
        p.setEnabled(true);
        return p;
    }

    /** 写面放行配置（三闸之①②；③由 {@code prodProfile=false} 承担）。 */
    public static ToolProperties writeProps(int maxAttempts) {
        ToolProperties p = readOnlyProps();
        p.setAllowWrite(true);
        p.setWriteAllowedTools(List.of(DRAFT));
        p.setMaxAttempts(maxAttempts);
        return p;
    }

    /** 全量显式配置（不等式与越界臂共用一把尺）。 */
    public static ToolProperties props(int maxAttempts, long initialBackoff, long maxBackoff,
                                       int timeoutMillis, int chainBudgetMillis,
                                       int maxConcurrent, int maxInvocations,
                                       long windowMillis, long acquireWaitMillis) {
        ToolProperties p = readOnlyProps();
        p.setMaxAttempts(maxAttempts);
        p.setRetryInitialBackoffMillis(initialBackoff);
        p.setRetryMaxBackoffMillis(maxBackoff);
        p.setTimeoutMillis(timeoutMillis);
        p.setChainBudgetMillis(chainBudgetMillis);
        p.setMaxConcurrentInvocations(maxConcurrent);
        p.setMaxInvocationsPerWindow(maxInvocations);
        p.setInvocationWindowMillis(windowMillis);
        p.setInvocationAcquireWaitMillis(acquireWaitMillis);
        return p;
    }

    public static ToolCatalog catalog(ToolProperties properties, boolean prodProfile) {
        return new ToolCatalog(new ToolCatalogLoader().load(), properties, prodProfile);
    }

    public static ToolCatalog readOnlyCatalog() {
        return new ToolCatalog(new ToolCatalogLoader().load());
    }

    // ==================== service 基座 ====================

    /** 一次测试的完整夹具（台账与记录账各落独立临时文件，互不污染在册台账）。 */
    public record Harness(ToolInvokeService service, ToolCatalog catalog, ToolProperties properties,
                          Path ledgerFile, Path recordFile, ToolExecutionRecordLedger records)
            implements AutoCloseable {

        public List<Map<String, Object>> ledgerLines() throws IOException {
            return readJsonl(ledgerFile);
        }

        public List<Map<String, Object>> recordLines() throws IOException {
            return readJsonl(recordFile);
        }

        public Map<String, Object> lastRecord() throws IOException {
            List<Map<String, Object>> all = recordLines();
            return all.isEmpty() ? Map.of() : all.get(all.size() - 1);
        }

        /** 关闭虚拟线程执行器（try-with-resources 用；<b>禁</b>删临时目录外的任何文件）。 */
        @Override
        public void close() {
            service.shutdown();
        }
    }

    /**
     * 构造 service：真 catalog + 真 validator + 真台账（临时路径）+ 指定执行器表 +
     * 指定重试策略与预算闸（时钟可注入）。
     */
    public static Harness harness(ToolProperties properties,
                                  Map<String, ToolInvokeService.ToolPortExecutor> executors,
                                  ToolRetryPolicy retry, LongSupplier clock) {
        try {
            Path dir = Files.createTempDirectory("d54-harness");
            Path ledgerFile = dir.resolve("tool-ledger.jsonl");
            Path recordFile = dir.resolve("tool-exec-record.jsonl");
            ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load(), properties, false);
            AccessPolicyService policy = new AccessPolicyService();
            ToolInvokeService service = new ToolInvokeService(catalog,
                    new ToolArgumentValidator(catalog),
                    new ToolCallLedger(ledgerFile),
                    executors, providerOf(new AccessGuard(policy)), policy);
            service.attachBudgetGuard(clock == null
                    ? new ToolBudgetGuard(properties) : new ToolBudgetGuard(properties, clock));
            service.attachRetryPolicy(retry);
            ToolExecutionRecordLedger records = new ToolExecutionRecordLedger(recordFile);
            service.attachExecutionRecordLedger(records);
            return new Harness(service, catalog, properties, ledgerFile, recordFile, records);
        } catch (IOException e) {
            throw new IllegalStateException("D53 基座临时目录创建失败", e);
        }
    }

    /** 便捷臂：单工具执行器 + 指定重试策略。 */
    public static Harness harnessFor(String toolName, ToolInvokeService.ToolPortExecutor executor,
                                     ToolProperties properties, ToolRetryPolicy retry) {
        return harness(properties, Map.of(toolName, executor), retry, null);
    }

    /** 默认策略臂（{@code maxAttempts=1}＝不重试，用于"行为与改造前逐字一致"对照）。 */
    public static Harness harnessDefault(String toolName, ToolInvokeService.ToolPortExecutor executor,
                                         ToolProperties properties) {
        return harnessFor(toolName, executor, properties, ToolRetryPolicy.DEFAULT);
    }

    // ==================== 请求与载荷 ====================

    public static ToolInvocationRequest request(String toolName, Map<String, Object> args) {
        return new ToolInvocationRequest(toolName, null, args, false);
    }

    public static ToolInvocationRequest request(String toolName, Map<String, Object> args,
                                                boolean dryRun) {
        return new ToolInvocationRequest(toolName, null, args, dryRun);
    }

    public static Map<String, Object> manualArgs(String query) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("query", query);
        return m;
    }

    public static Map<String, Object> draftArgs(String deviceIdentifier, String faultCode,
                                                String occurredAt) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deviceIdentifier", deviceIdentifier);
        m.put("faultCode", faultCode);
        m.put("faultOccurredAt", occurredAt);
        m.put("symptomSummary", "D53 故障注入臂现场描述-" + faultCode);
        return m;
    }

    /** 生成 n 条视图行（{@code seq} 递增，便于断言裁剪与计数）。 */
    public static List<Map<String, Object>> rows(int n) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("seq", i);
            row.put("title", "row-" + i);
            out.add(row);
        }
        return out;
    }

    // ==================== 时钟（移植 D50 ToolBudgetGateTest 手法）====================

    /** 冻结时钟：窗口永不滚动。 */
    public static LongSupplier frozenClock(long millis) {
        return () -> millis;
    }

    /** 步进时钟：每次读取推进 {@code stepMillis}（确定性窗口滚动，禁 sleep 等真实 60 s）。 */
    public static LongSupplier steppingClock(long stepMillis) {
        AtomicLong now = new AtomicLong(0L);
        // 注：AtomicLong.get() 是 final 方法，不能用匿名子类覆写 → 用 lambda 闭包自持计数
        return () -> now.getAndAdd(stepMillis);
    }

    // ==================== JSONL 读回 ====================

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> readJsonl(Path file) throws IOException {
        List<Map<String, Object>> out = new ArrayList<>();
        if (!Files.exists(file)) {
            return out;
        }
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                out.add(MAPPER.readValue(line, LinkedHashMap.class));
            }
        }
        return out;
    }

    public static ObjectMapper json() {
        return MAPPER;
    }

    /** 记录账行的强类型读回（跨账对账臂用）。 */
    public static List<ToolExecutionRecord> readRecords(Path file) throws IOException {
        List<ToolExecutionRecord> out = new ArrayList<>();
        for (Map<String, Object> line : readJsonl(file)) {
            out.add(new ToolExecutionRecord(
                    str(line, "traceId"), str(line, "requestId"), str(line, "toolName"),
                    str(line, "sideEffect"), intOf(line, "attemptCount"),
                    str(line, "firstAttemptAt"), str(line, "lastAttemptEndAt"),
                    longOf(line, "elapsedMillis"), str(line, "budgetGate"),
                    Boolean.TRUE.equals(line.get("admitted")), intOf(line, "perTurn"),
                    longOf(line, "chainUsedMillis"), str(line, "faultKind"),
                    str(line, "finalStatus"), str(line, "finalReasonCode")));
        }
        return out;
    }

    public static String str(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v == null ? null : String.valueOf(v);
    }

    public static int intOf(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v instanceof Number n ? n.intValue() : 0;
    }

    public static long longOf(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v instanceof Number n ? n.longValue() : 0L;
    }

    // ==================== 证据件 ====================

    /** 证据目录（相对 surefire 工作目录＝模块根，与 D52 同式）。 */
    public static Path evidenceDir(String leaf) {
        return Path.of("..", "..", "docs", "evidence", "D54", leaf).toAbsolutePath().normalize();
    }

    /** 写证据件（UTF-8 无 BOM + 显式 LF；<b>只追加，不覆盖</b>同名已有内容）。 */
    public static void appendEvidence(String leaf, String fileName, String text) {
        try {
            Path dir = evidenceDir(leaf);
            Files.createDirectories(dir);
            Path file = dir.resolve(fileName);
            Files.writeString(file, text, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException("证据件写入失败: " + fileName, e);
        }
    }

    // ==================== 真库基座（A10 取证）====================

    /**
     * 连接参数：url/username 取 {@code src/test/resources/application-tool.yml}；
     * 口令优先环境变量，其次回落 {@code src/main/resources/application.yml} 占位符冒号后
     * 默认值（唯一数据源取证口径，禁找 application-local.yml，禁把值写进任何文件）。
     */
    static String[] dbConfig() {
        try {
            String track = Files.readString(Path.of("src", "test", "resources",
                    "application-tool.yml"));
            String url = first(track, "url:\\s*(jdbc:mysql:\\S+)");
            String user = first(track, "username:\\s*(\\S+)");
            String pw = System.getenv("MYSQL_PASSWORD");
            if (pw == null || pw.isBlank()) {
                String main = Files.readString(Path.of("src", "main", "resources",
                        "application.yml"));
                // 必须 (?m)：主 yml 里该行不在文件末尾，缺 MULTILINE 时 $ 只锚定整串结尾
                // → 匹配恒失败、口令静默取空（D53 自查修正，原实现属笔误而非设计）。
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("(?m)^\\s*password:\\s*\\$\\{MYSQL_PASSWORD:([^}]*)}").matcher(main);
                pw = m.find() ? m.group(1) : "";
            }
            return new String[]{url, user, pw};
        } catch (IOException | RuntimeException e) {
            return new String[]{null, null, null};
        }
    }

    private static String first(String text, String regex) {
        var m = java.util.regex.Pattern.compile(regex).matcher(text);
        return m.find() ? m.group(1) : null;
    }

    /** 真库可达性——<b>必须真连一次</b>才允许判 NOT RUN（用户长期口径）。 */
    public static synchronized boolean dbAvailable() {
        if (dbFactory != null) {
            return true;
        }
        String[] cfg = dbConfig();
        if (cfg[0] == null || cfg[1] == null || cfg[2] == null) {
            probeError = "连接参数不全（url/username/口令任一缺失）";
            return false;
        }
        MysqlDataSource ds = new MysqlDataSource();
        ds.setUrl(cfg[0]);
        ds.setUser(cfg[1]);
        ds.setPassword(cfg[2]);
        try (Connection c = ds.getConnection(); Statement st = c.createStatement()) {
            st.execute("SELECT 1 FROM `two_ticket_draft` LIMIT 1");
        } catch (Exception e) {
            probeError = e.getClass().getSimpleName() + ": "
                    + String.valueOf(e.getMessage()).replaceAll("password[^\\s]*", "password=***");
            return false;
        }
        // 必须用 MyBatis-Plus 的 Configuration/Builder：仓储走 BaseMapper
        // （selectList/insert/selectCount/update），原生 MybatisConfiguration 不注入
        // CRUD 语句，实测炸为
        // BindingException: Invalid bound statement (not found):
        //   com.zl.d54.tool.draft.mapper.TwoTicketDraftMapper.selectList
        com.baomidou.mybatisplus.core.MybatisConfiguration configuration =
                new com.baomidou.mybatisplus.core.MybatisConfiguration();
        configuration.setEnvironment(new org.apache.ibatis.mapping.Environment(
                "d54-fault-test", new org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory(), ds));
        configuration.setMapUnderscoreToCamelCase(true);
        com.baomidou.mybatisplus.core.config.GlobalConfig global =
                com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils.defaults();
        global.setBanner(false);
        global.setDbConfig(new com.baomidou.mybatisplus.core.config.GlobalConfig.DbConfig());
        com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils.setGlobalConfig(configuration, global);
        configuration.addMapper(TwoTicketDraftMapper.class);
        // D54 追加：审批表 Mapper 必须在建厂时注册，否则 S18 真库臂实测炸为
        // BindingException: Type ...TwoTicketApprovalMapper is not known to the
        // MybatisPlusMapperRegistry（首跑即栽在此，见 docs/temp_docs/D54/db-accept-run5.log）。
        configuration.addMapper(com.zl.d54.tool.draft.mapper.TwoTicketApprovalMapper.class);
        dbFactory = new com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder()
                .build(configuration);
        dbSource = ds;
        return true;
    }

    public static String probeError() {
        return probeError == null ? "n/a" : probeError;
    }

    /** 草稿仓储真件（走真库）。 */
    public static TicketDraftRepository draftRepository() {
        return new MybatisTicketDraftRepository(dbFactory
                .openSession(true).getMapper(TwoTicketDraftMapper.class));
    }

    /**
     * 审批仓储真件（走真库）。
     *
     * <p>为什么在 D54 追加：§5「审批拒绝」是六场景之一，须真库双载体取证；
     * 而本类的 {@code dbFactory} 是私有的，测试侧无第二条连接路径
     * （禁另建一份 DataSource——那会出现两个连接池口径，取证不可比）。</p>
     */
    public static com.zl.d54.tool.draft.TicketApprovalRepository approvalRepository() {
        // 兜底注册：本 JVM 内若工厂先于 D54 追加行建立（dbAvailable 早于本访问器），
        // 配置里就没有审批 Mapper；此处幂等补齐，禁让"注册时序"决定测试结论。
        org.apache.ibatis.session.Configuration cfg = dbFactory.getConfiguration();
        if (!cfg.hasMapper(com.zl.d54.tool.draft.mapper.TwoTicketApprovalMapper.class)) {
            cfg.addMapper(com.zl.d54.tool.draft.mapper.TwoTicketApprovalMapper.class);
        }
        // 会话必须存活（MyBatis Mapper 是 session 代理，关掉即不可用），故此处不用
        // try-with-resources；同 draftRepository() 既有口径，测试结束由 JVM 回收。
        return new com.zl.d54.tool.draft.MybatisTicketApprovalRepository(dbFactory
                .openSession(true).getMapper(com.zl.d54.tool.draft.mapper
                        .TwoTicketApprovalMapper.class));
    }

    /** 审批台账真件（第二载体，JSONL 落临时目录，禁写在册台账路径上）。 */
    public static com.zl.d54.tool.audit.TicketApprovalLedger approvalLedger(Path file) {
        return new com.zl.d54.tool.audit.TicketApprovalLedger(file);
    }

    /** 审批写段真件（草稿仓储 + 审批仓储 + 台账三轴，与生产装配同构造）。 */
    public static com.zl.d54.tool.approval.TicketApprovalWriter approvalWriter(
            com.zl.d54.tool.audit.TicketApprovalLedger ledger) {
        return new com.zl.d54.tool.approval.TicketApprovalWriter(draftRepository(),
                approvalRepository(), ledger);
    }

    /**
     * 单连接审批装配（D54 追加）：草稿仓储、审批仓储、写段、服务共用同一个
     * SqlSession（同一物理连接），用于对齐生产侧 {@code @Transactional} 的
     * 「一次请求一连接一事务」语义。
     *
     * <p><b>为什么需要它（实测依据，见 docs/temp_docs/D54/full-run1.log）</b>：
     * 既有 {@link #approvalService} 手工 new 装配让 persist 的 {@code @Transactional}
     * 完全失效（无 Spring 代理），且 draft/approval/writer 各占一条独立连接。
     * 真库臂实测：首裁写入后，重放臂在自己那条连接上按幂等键回读为空、
     * 按 draftId 回读草稿仍为 PENDING_APPROVAL，于是再走一次 INSERT，
     * 撞 uk_two_ticket_approval_id（Duplicate entry AP-fa979c10...）。
     * 这不是重放判定逻辑错，而是跨连接可见性缺失——生产事务语义不会这样跑。
     * 故本代保留两条装配口径：{@link #approvalService}（多连接，暴露边界）与
     * 本方法（单连接，用于按 §5 断言重放与改判语义）。</p>
     */
    public static com.zl.d54.tool.approval.TicketApprovalService approvalServiceShared(
            com.zl.d54.tool.audit.TicketApprovalLedger ledger) {
        org.apache.ibatis.session.Configuration cfg = dbFactory.getConfiguration();
        if (!cfg.hasMapper(com.zl.d54.tool.draft.mapper.TwoTicketApprovalMapper.class)) {
            cfg.addMapper(com.zl.d54.tool.draft.mapper.TwoTicketApprovalMapper.class);
        }
        // 单会话不关：Mapper 是 session 代理，关闭即不可用（同既有口径，JVM 退出回收）。
        org.apache.ibatis.session.SqlSession session = dbFactory.openSession(true);
        TicketDraftRepository drafts = new MybatisTicketDraftRepository(session
                .getMapper(TwoTicketDraftMapper.class));
        com.zl.d54.tool.draft.TicketApprovalRepository approvals =
                new com.zl.d54.tool.draft.MybatisTicketApprovalRepository(session
                        .getMapper(com.zl.d54.tool.draft.mapper.TwoTicketApprovalMapper.class));
        var writer = new com.zl.d54.tool.approval.TicketApprovalWriter(drafts, approvals, ledger);
        return new com.zl.d54.tool.approval.TicketApprovalService(drafts, approvals, writer,
                com.zl.d54.tool.draft.TicketDraftExpiryPolicy.TTL_DEFAULT_MILLIS,
                java.time.Clock.systemUTC());
    }

    /** 审批服务真件（TTL 取在册默认、时钟 UTC，禁为测试改 TTL 语义）。 */
    public static com.zl.d54.tool.approval.TicketApprovalService approvalService(
            com.zl.d54.tool.audit.TicketApprovalLedger ledger) {
        return new com.zl.d54.tool.approval.TicketApprovalService(draftRepository(),
                approvalRepository(), approvalWriter(ledger),
                com.zl.d54.tool.draft.TicketDraftExpiryPolicy.TTL_DEFAULT_MILLIS,
                java.time.Clock.systemUTC());
    }

    public static CreateTicketDraftToolAdapter draftPort(ToolProperties properties) {
        return new CreateTicketDraftToolAdapter(draftRepository(), properties);
    }

    /** 按幂等键查库面行数（副作用取证核心量；键即 draftId）。 */
    public static long draftRowCount(String idempotencyKey) {
        try (Connection c = dbSource.getConnection(); Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM two_ticket_draft"
                    + " WHERE idempotency_key='" + escape(idempotencyKey) + "'")) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        } catch (Exception e) {
            throw new IllegalStateException("草稿行数查询失败: " + e.getClass().getSimpleName()
                    + " / " + String.valueOf(e.getMessage()).replaceAll("password[^\\s]*", "password=***"), e);
        }
    }

    /** 按故障码查库面行数（§15-5「双向结论」用：被拒路径必须量出 0 行）。 */
    public static long draftRowCountByFaultCode(String faultCode) {
        try (Connection c = dbSource.getConnection(); Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM two_ticket_draft"
                    + " WHERE fault_code='" + escape(faultCode) + "'")) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        } catch (Exception e) {
            throw new IllegalStateException("按故障码计数失败: " + e.getClass().getSimpleName(), e);
        }
    }

    /**
     * 定向清理<b>单条</b>夹具行（仅供"必须为 0 行"的反向断言做前置清场）。
     *
     * <p>存在理由：本代 A10 的反向臂断言"库面零行"，而上一轮<b>失败</b>运行可能已留下同
     * {@code fault_code} 的行（实测踩过一次：{@code D54-TCSA-A10-6} 残 1 行使反向臂误红）。
     * 夹具按 {@code fault_code} 精确删除，<b>禁</b>按表全清、禁跨故障码模糊删。</p>
     */
    public static int purgeFixtureRow(String faultCode) {
        try (Connection c = dbSource.getConnection(); Statement st = c.createStatement()) {
            return st.executeUpdate("DELETE FROM two_ticket_draft WHERE fault_code='"
                    + escape(faultCode) + "'");
        } catch (Exception e) {
            return -1;
        }
    }

    /** 清理本轮夹具行（仅删 {@code fault_code LIKE 'D54-TCSA-%'} 的可寻址夹具，禁全表 DELETE）。 */
    public static int cleanupFixtureDrafts() {
        try (Connection c = dbSource.getConnection(); Statement st = c.createStatement()) {
            int n = st.executeUpdate("DELETE FROM two_ticket_draft"
                    + " WHERE fault_code LIKE 'D54-TCSA-%'");
            return n;
        } catch (Exception e) {
            return -1;
        }
    }

    private static String escape(String raw) {
        return raw == null ? "" : raw.replace("'", "''").replace("\\", "\\\\");
    }
}
