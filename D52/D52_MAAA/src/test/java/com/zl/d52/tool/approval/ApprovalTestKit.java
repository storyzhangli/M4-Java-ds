package com.zl.d52.tool.approval;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d52.access.AccessGuard;
import com.zl.d52.access.AccessPolicyService;
import com.zl.d52.access.AuthContext;
import com.zl.d52.access.AuthContextHolder;
import com.zl.d52.tool.audit.TicketApprovalLedger;
import com.zl.d52.tool.draft.MybatisTicketApprovalRepository;
import com.zl.d52.tool.draft.MybatisTicketDraftRepository;
import com.zl.d52.tool.draft.TicketApprovalIdempotencyPolicy;
import com.zl.d52.tool.draft.TicketDraftExpiryPolicy;
import com.zl.d52.tool.draft.TicketDraftIdempotencyPolicy;
import com.zl.d52.tool.draft.TicketDraftStatus;
import com.zl.d52.tool.draft.TwoTicketApprovalPO;
import com.zl.d52.tool.draft.TwoTicketDraftPO;
import com.zl.d52.tool.draft.mapper.TwoTicketApprovalMapper;
import com.zl.d52.tool.draft.mapper.TwoTicketDraftMapper;
import com.mysql.cj.jdbc.MysqlDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.beans.factory.ObjectProvider;

import javax.sql.DataSource;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * D52 审批测试基座（范式来源：D51 {@code DraftTestKit}/{@code DraftDbKit}，数值本代自取）。
 *
 * <p>两条铁律沿用：①装载臂用真对象（D49-E1 教训）——真仓储真 Mapper 代理，禁 Mockito
 * 打桩 varargs（D49 证伪）；②夹具一律 {@code two-fixture-d52} 前缀，用后显式 SQL 清理并留痕。
 * 真库不可达时走 {@code Assumptions} → SKIPPED 如实记，禁伪装 PASS（但 T4/T5/T7/T9b
 * 库面臂在可连环境必须出真结果——本仓 F22 实证可连）。</p>
 */
public final class ApprovalTestKit {

    public static final String FIXTURE_TENANT = "two-fixture-d52";
    public static final String OTHER_TENANT = "two-fixture-d52-other";
    public static final String ADMIN_A = "two-fixture-admin-a";
    public static final String ADMIN_B = "two-fixture-admin-b";
    public static final String USER_U = "two-fixture-user-u";
    public static final long TTL = TicketDraftExpiryPolicy.TTL_DEFAULT_MILLIS;

    /** 固定基准时点（避开整点防桶边界巧合；T8 边界臂在此 ±ttl 构造）。 */
    public static final Instant BASE = Instant.parse("2026-12-05T09:17:42Z");

    private static SqlSessionFactory factory;
    private static DataSource dataSource;
    private static String probeError;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ApprovalTestKit() {
    }

    // ==================== 身份 ====================

    public static AuthContext admin(String userId) {
        return new AuthContext(userId, FIXTURE_TENANT, "two-fixture-dept",
                Set.of("two-fixture-DV52"), AuthContext.ROLE_ADMIN);
    }

    public static AuthContext user(String userId) {
        return new AuthContext(userId, FIXTURE_TENANT, "two-fixture-dept",
                Set.of("two-fixture-DV52"), AuthContext.ROLE_USER);
    }

    public static void signIn(AuthContext context) {
        AuthContextHolder.restore(context);
    }

    public static void signOut() {
        AuthContextHolder.clear();
    }

    @SuppressWarnings("unchecked")
    public static <T> ObjectProvider<T> providerOf(T instance) {
        return (ObjectProvider<T>) Proxy.newProxyInstance(
                ApprovalTestKit.class.getClassLoader(), new Class<?>[]{ObjectProvider.class},
                (proxy, method, args) -> "getIfAvailable".equals(method.getName())
                        ? instance : null);
    }

    public static <T> ObjectProvider<T> emptyProvider() {
        return providerOf(null);
    }

    /** AccessGuard 真件（策略默认放行 ADMIN，与生产同源——不自造判定）。 */
    public static AccessGuard realGuard() {
        return new AccessGuard(new AccessPolicyService());
    }

    // ==================== 真库基座 ====================

    /** 连接参数来源：application-tool.yml url/user + 环境变量口令（禁落盘，同 D51）。 */
    private static String[] config() {
        try {
            String yml = Files.readString(Path.of("src/test/resources/application-tool.yml"));
            String url = first(yml, "url:\\s*(jdbc:mysql:\\S+)");
            String user = first(yml, "username:\\s*(\\S+)");
            String pw = System.getenv("MYSQL_PASSWORD");
            if (pw == null || pw.isBlank()) {
                pw = System.getProperty("d52.test.mysql.password", "123456");
            }
            return new String[]{url, user, pw};
        } catch (IOException e) {
            return new String[]{null, null, null};
        }
    }

    private static String first(String text, String regex) {
        var m = java.util.regex.Pattern.compile(regex).matcher(text);
        return m.find() ? m.group(1) : null;
    }

    public static synchronized boolean dbAvailable() {
        if (factory != null) {
            return true;
        }
        String[] cfg = config();
        if (cfg[0] == null || cfg[1] == null) {
            probeError = "连接参数不全";
            return false;
        }
        MysqlDataSource ds = new MysqlDataSource();
        ds.setUrl(cfg[0]);
        ds.setUser(cfg[1]);
        ds.setPassword(cfg[2]);
        try (Connection c = ds.getConnection(); Statement st = c.createStatement()) {
            st.execute("SELECT 1 FROM `two_ticket_approval` LIMIT 1");
            st.execute("SELECT 1 FROM `two_ticket_draft` LIMIT 1");
        } catch (SQLException | RuntimeException e) {
            probeError = e.getClass().getSimpleName() + ": " + e.getMessage();
            return false;
        }
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("d52-approval-test",
                new JdbcTransactionFactory(), ds));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(TwoTicketDraftMapper.class);
        configuration.addMapper(TwoTicketApprovalMapper.class);
        factory = new MybatisSqlSessionFactoryBuilder().build(configuration);
        dataSource = ds;
        return true;
    }

    public static String probeError() {
        return probeError == null ? "n/a" : probeError;
    }

    /** 自动提交 mapper（单语句臂：CAS、INSERT、SELECT）。 */
    public static TwoTicketDraftMapper draftMapperAuto() {
        return proxyMapper(TwoTicketDraftMapper.class, true);
    }

    public static TwoTicketApprovalMapper approvalMapperAuto() {
        return proxyMapper(TwoTicketApprovalMapper.class, true);
    }

    /** 同连接同事务组：draft 与 approval 两个 mapper 共享一条 autoCommit=false 的会话。 */
    public static TxGroup txGroup() {
        SqlSession session = factory.openSession(false);
        return new TxGroup(session,
                () -> session.getMapper(TwoTicketDraftMapper.class),
                () -> session.getMapper(TwoTicketApprovalMapper.class));
    }

    /** 事务组（关闭即回滚未提交——测试显式 commit）。 */
    public record TxGroup(SqlSession session,
                          java.util.function.Supplier<TwoTicketDraftMapper> draft,
                          java.util.function.Supplier<TwoTicketApprovalMapper> approval) {
        public void commit() {
            session.commit();
        }

        public void rollback() {
            session.rollback();
        }

        public void close() {
            session.close();
        }
    }

    @SuppressWarnings({"unchecked", "unused"})
    private static <M> M proxyMapper(Class<M> type, boolean autoCommit) {
        return (M) Proxy.newProxyInstance(ApprovalTestKit.class.getClassLoader(),
                new Class<?>[]{type},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "toString" -> "proxy:" + type.getSimpleName();
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == (args == null || args.length == 0
                                    ? null : args[0]);
                            default -> null;
                        };
                    }
                    try (SqlSession s = factory.openSession(autoCommit)) {
                        return method.invoke(s.getMapper(type), args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw translate(e.getCause());
                    }
                });
    }

    /** 生产等价异常翻译（1062 → DuplicateKeyException，同 D51 DraftDbKit 判据）。 */
    private static Throwable translate(Throwable cause) {
        Throwable sql = rootSql(cause);
        if (sql instanceof java.sql.SQLIntegrityConstraintViolationException constraint) {
            String message = String.valueOf(constraint.getMessage());
            if (constraint.getErrorCode() == 1062 || message.contains("Duplicate entry")) {
                return new DuplicateKeyException(message, cause);
            }
        }
        return cause;
    }

    private static Throwable rootSql(Throwable start) {
        Throwable cursor = start;
        for (int depth = 0; cursor != null && depth < 10; depth++, cursor = cursor.getCause()) {
            if (cursor instanceof SQLException) {
                return cursor;
            }
        }
        return start;
    }

    // ==================== 夹具（真库造草稿行，用后即清） ====================

    /**
     * 生成一个形态合法的夹具草稿（真库 INSERT，created_at 显式写入控制轴）。
     *
     * <p>键形态自造（{@code DR- + sha256(纳秒盐).hex[0..32)}）：夹具只需「pattern 合法 +
     * 全库唯一 + 可清理」，不必借道生产建键轴——借道会把本代键族测试与夹具构造耦合，
     * 键语义错误时会连坐全部库面臂（D51 基座同纪律）。draftId 与 idempotency_key
     * 同值（D51 §7.4 注 2 生产口径，回读面按 findByKey(draftId) 命中）。</p>
     *
     * @return 夹具 draftId（==幂等键）
     */
    public static String insertFixtureDraft(String tenant, String actor, Instant createdAt) {
        String salt = tenant + "|" + actor + "|" + System.nanoTime() + "|"
                + Thread.currentThread().threadId();
        String key = TicketDraftIdempotencyPolicy.KEY_PREFIX
                + com.zl.d52.tool.audit.ToolCallLedger.sha256Hex(salt)
                        .substring(0, TicketDraftIdempotencyPolicy.KEY_BODY_LENGTH);
        LocalDateTime utc = LocalDateTime.ofInstant(createdAt, ZoneOffset.UTC).withNano(0);
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.executeUpdate("INSERT INTO `two_ticket_draft` (draft_id, idempotency_key, tenant_id,"
                    + " actor_user_id, device_identifier, fault_code, fault_window_bucket, status,"
                    + " symptom_summary, fault_occurred_at, created_at, updated_at) VALUES ('" + key
                    + "', '" + key + "', '" + tenant + "', '" + actor + "', 'two-fixture-DV52',"
                    + " 'E5201', 52, 'PENDING_APPROVAL', '夹具：审批测试专用草稿行', '" + utc
                    + "', '" + utc + "', '" + utc + "')");
        } catch (SQLException e) {
            throw new IllegalStateException("夹具草稿插入失败: " + e.getMessage(), e);
        }
        return key;
    }

    public static int cleanupFixtures() {
        int deleted = 0;
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            deleted += st.executeUpdate("DELETE FROM `two_ticket_approval` WHERE tenant_id"
                    + " LIKE 'two-fixture-%'");
            deleted += st.executeUpdate("DELETE FROM `two_ticket_draft` WHERE tenant_id"
                    + " LIKE 'two-fixture-%'");
        } catch (SQLException e) {
            throw new IllegalStateException("夹具清理失败", e);
        }
        return deleted;
    }

    public static long approvalRowCount(String tenant, String draftId) {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement();
             var rs = st.executeQuery("SELECT COUNT(*) FROM `two_ticket_approval` WHERE tenant_id='"
                     + tenant + "' AND draft_id='" + draftId + "'")) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException e) {
            throw new IllegalStateException("审批行数查询失败", e);
        }
    }

    public static String draftStatusInDb(String draftId) {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement();
             var rs = st.executeQuery("SELECT status FROM `two_ticket_draft` WHERE draft_id='"
                     + draftId + "'")) {
            return rs.next() ? rs.getString(1) : null;
        } catch (SQLException e) {
            throw new IllegalStateException("草稿态查询失败", e);
        }
    }

    /** 夹具审批行直插（T5/T7 构造前置态用；只走 INSERT——本基座不造假 UPDATE）。 */
    public static void insertApprovalRow(TwoTicketApprovalPO po) {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.executeUpdate("INSERT INTO `two_ticket_approval` (approval_id, idempotency_key,"
                    + " draft_id, tenant_id, approver_user_id, approver_role, decision, comment,"
                    + " status_before, status_after, effective, expired_at_apply, ttl_millis,"
                    + " draft_created_at, decided_at, trace_id, request_id) VALUES ('"
                    + po.getApprovalId() + "', '" + po.getIdempotencyKey() + "', '" + po.getDraftId()
                    + "', '" + po.getTenantId() + "', '" + po.getApproverUserId() + "', '"
                    + po.getApproverRole() + "', '" + po.getDecision() + "', '"
                    + po.getComment().replace("'", "''") + "', '" + po.getStatusBefore() + "', '"
                    + po.getStatusAfter() + "', " + (Boolean.TRUE.equals(po.getEffective()) ? 1 : 0)
                    + ", " + (Boolean.TRUE.equals(po.getExpiredAtApply()) ? 1 : 0) + ", "
                    + po.getTtlMillis() + ", '" + po.getDraftCreatedAt() + "', '" + po.getDecidedAt()
                    + "', '" + po.getTraceId() + "', '" + po.getRequestId() + "')");
        } catch (SQLException e) {
            throw new IllegalStateException("审批行直插失败: " + e.getMessage(), e);
        }
    }

    // ==================== 服务装配（生产实现类，非替身） ====================

    public static MybatisTicketDraftRepository draftRepo() {
        return new MybatisTicketDraftRepository(draftMapperAuto());
    }

    public static MybatisTicketApprovalRepository approvalRepo() {
        return new MybatisTicketApprovalRepository(approvalMapperAuto());
    }

    /** 服务工厂：仓储/时钟/TTL 全注入（@Value 参数在测试里直接给值，无需 Spring）。 */
    public static TicketApprovalService service(MybatisTicketDraftRepository drafts,
                                                MybatisTicketApprovalRepository approvals,
                                                TicketApprovalLedger ledger,
                                                Clock clock, long ttlMillis) {
        TicketApprovalWriter writer = new TicketApprovalWriter(drafts, approvals, ledger);
        return new TicketApprovalService(drafts, approvals, writer, ttlMillis, clock);
    }

    public static TicketApprovalLedger ledgerAt(Path file) {
        return new TicketApprovalLedger(file);
    }

    public static ObjectMapper json() {
        return MAPPER;
    }

    public static Path evidenceDir(String leaf) {
        return Path.of("..", "..", "docs", "evidence", "D52", leaf).toAbsolutePath().normalize();
    }

    /** 审批链读回（库面，按键）。 */
    public static TwoTicketApprovalPO approvalByKey(String key) {
        return approvalRepo().findByKey(key);
    }

    /**
     * 运行面 invoke 基座（真 catalog + 真 validator + 空执行器表 + tmp 台账）——
     * T1 P-3 发越界名用。执行器表为空的语义正是「模型侧没有审批执行体」的结构体现。
     */
    public static com.zl.d52.tool.ToolInvokeService invokeService() {
        com.zl.d52.tool.ToolCatalog catalog =
                new com.zl.d52.tool.ToolCatalog(new com.zl.d52.tool.ToolCatalogLoader().load());
        AccessPolicyService policy = new AccessPolicyService();
        try {
            java.nio.file.Path ledgerFile = java.nio.file.Files.createTempDirectory("d52-t1")
                    .resolve("invoke-ledger.jsonl");
            return new com.zl.d52.tool.ToolInvokeService(catalog,
                    new com.zl.d52.tool.ToolArgumentValidator(catalog),
                    new com.zl.d52.tool.audit.ToolCallLedger(ledgerFile),
                    Map.of(), providerOf(new AccessGuard(policy)), policy);
        } catch (IOException e) {
            throw new IllegalStateException("T1 基座台账目录创建失败", e);
        }
    }

    public static TicketDraftStatus statusOf(String name) {
        return TicketDraftStatus.valueOf(name);
    }

    /** 合法 draftId 样本（32 位小写 hex 形态，从真实键派生保证 pattern 命中）。 */
    public static String sampleDraftId() {
        String key = insertFixtureDraft(FIXTURE_TENANT, ADMIN_A, BASE);
        return TicketApprovalIdempotencyPolicy.isValidDraftId(key) ? key : key; // 同值键即 DR- 形态
    }

    // ==================== 库面查询族（T5–T9 共用，均为只读 SELECT/夹具域 DELETE） ====================

    /** 指定草稿的全部审批行（键派生同 DB，读取走 Mapper 代理）。 */
    public static java.util.List<TwoTicketApprovalPO> approvalRows(String tenant, String draftId) {
        return approvalRepo().findByDraftId(tenant, draftId);
    }

    /** 夹具租户域内剩余 PENDING 草稿数（CAS 族「无残留」对账）。 */
    public static long countPendingFixtures() {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement();
             var rs = st.executeQuery("SELECT COUNT(*) FROM `two_ticket_draft` WHERE tenant_id"
                     + " LIKE 'two-fixture-%' AND status='PENDING_APPROVAL'")) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException e) {
            throw new IllegalStateException("PENDING 计数失败", e);
        }
    }

    /** 夹具租户域内剩余审批行数（清理对账）。 */
    public static long fixtureApprovalsLeft() {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement();
             var rs = st.executeQuery("SELECT COUNT(*) FROM `two_ticket_approval` WHERE tenant_id"
                     + " LIKE 'two-fixture-%'")) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException e) {
            throw new IllegalStateException("夹具审批计数失败", e);
        }
    }

    /** 指定草稿审批行清理（T7-5 对账后归零；DELETE 限 tenant+draft 双条件）。 */
    public static int cleanupApprovalsFor(String tenant, String draftId) {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            return st.executeUpdate("DELETE FROM `two_ticket_approval` WHERE tenant_id='" + tenant
                    + "' AND draft_id='" + draftId + "'");
        } catch (SQLException e) {
            throw new IllegalStateException("审批清理失败", e);
        }
    }

    /** 从任意轴值派生一个 DR- 形态的确定性 draftId（幽灵草稿臂用，不入库）。 */
    public static String draftIdOf(String axis) {
        return "DR-" + com.zl.d52.tool.ToolCatalogLoader.sha256Hex(axis).substring(0, 32);
    }

    /** 证据落件（UTF-8 纯 LF 由内容侧保证；自动建目录，防 D49 writeUtf8 假目录死路）。 */
    public static void evidenceBytes(String relPath, byte[] bytes) {
        Path target = evidenceDir("").resolve(relPath);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, bytes);
        } catch (IOException e) {
            throw new IllegalStateException("证据落件失败: " + target, e);
        }
    }
}
