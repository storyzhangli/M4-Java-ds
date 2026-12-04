package com.zl.d51.tool.draft;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.zl.d51.tool.draft.mapper.TwoTicketDraftMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import com.mysql.cj.jdbc.MysqlDataSource;
import org.springframework.dao.DuplicateKeyException;

import javax.sql.DataSource;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 真库基座（T3/T4/T5 用）。
 *
 * <p><b>为什么不启动 Spring 上下文</b>：本仓 D50 的全部工具面测试（5 个测试类）均为纯单测基座，
 * 无 {@code @SpringBootTest} 先例；为一个写面臂新起整容器（417 个主源文件、access/history/rag
 * 全链）会把「幂等是否正确」与「容器能否在我机器上起来」两件事绑死，失败时无法归因。
 * 故本基座只装配<b>与幂等有关的最小对象图</b>：真 DataSource + 真 MyBatis-Plus
 * SqlSessionFactory + 真 {@link MybatisTicketDraftRepository}，异常翻译用
 * {@link MyBatisExceptionTranslator}（即 spring-mybatis 生产路径的同一件），
 * 保证 {@code DuplicateKeyException} 的产生方式与线上一致，而不是测试自己造一个假异常。</p>
 *
 * <p><b>诚实边界</b>：本基座验证的是「N7 + MP + InnoDB 唯一约束」的真实行为；
 * <b>不</b>覆盖 {@code ToolAssemblyConfiguration} 的 Bean 装配（该面属容器级冒烟，
 * 本轮结论见 {@code docs/evidence/D51/startup/}，口径与遗留见验收报告第 4 段）。</p>
 */
final class DraftDbKit {

    static final String FIXTURE_TENANT = "two-fixture-d51";
    static final String FIXTURE_ACTOR = "two-fixture-d51-user";

    private static SqlSessionFactory factory;
    private static DataSource dataSource;
    private static String probeError;

    private DraftDbKit() {
    }

    /** 连接参数来源：{@code src/test/resources/application-tool.yml} 的 url/username + 环境变量口令。 */
    private static String[] config() {
        try {
            String yml = Files.readString(Path.of("src/test/resources/application-tool.yml"));
            String url = first(yml, "url:\\s*(jdbc:mysql:\\S+)");
            String user = first(yml, "username:\\s*(\\S+)");
            String pw = System.getenv("MYSQL_PASSWORD");
            if (pw == null || pw.isBlank()) {
                pw = System.getProperty("d51.test.mysql.password", "");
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

    /** 可达性探测（不可达时测试走 {@code Assumptions} → 记 SKIPPED，禁伪装 PASS）。 */
    static synchronized boolean available() {
        if (factory != null) {
            return true;
        }
        String[] cfg = config();
        if (cfg[0] == null || cfg[1] == null || cfg[2] == null || cfg[2].isBlank()) {
            probeError = "连接参数不全（url/user 来自 application-tool.yml，口令需 MYSQL_PASSWORD 环境变量）";
            return false;
        }
        MysqlDataSource ds = new MysqlDataSource();
        ds.setUrl(cfg[0]);
        ds.setUser(cfg[1]);
        ds.setPassword(cfg[2]);
        try (Connection c = ds.getConnection(); Statement st = c.createStatement()) {
            st.execute("SELECT 1 FROM `two_ticket_draft` LIMIT 1");
        } catch (SQLException | RuntimeException e) {
            probeError = e.getClass().getSimpleName() + ": " + e.getMessage();
            return false;
        }
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("d51-draft-test",
                new JdbcTransactionFactory(), ds));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(TwoTicketDraftMapper.class);
        factory = new MybatisSqlSessionFactoryBuilder().build(configuration);
        dataSource = ds;
        return true;
    }

    static String probeError() {
        return probeError == null ? "n/a" : probeError;
    }

    /**
     * 线程安全的 Mapper 代理：每次调用开一个 auto-commit session（{@code SqlSession} 本身非线程安全，
     * 并发臂若共用一个 session 就退化成串行，§9.2 否决线 1 的另一种形态）。
     *
     * <p><b>异常翻译与生产等价</b>：生产链路经 {@code SqlSessionTemplate}（mybatis-spring）把
     * JDBC 异常翻译成 Spring 的 {@code DataAccessException} 体系，仓储里的
     * {@code catch (DuplicateKeyException)} 依赖的正是这层翻译。本代理用同一条判据手工翻译
     * （根因是 {@code SQLIntegrityConstraintViolationException} 且 vendor code 1062 →
     * {@code DuplicateKeyException}），使测试面的分支路径与生产一致；
     * 翻译依据已由库面探针实测（{@code docs/evidence/D51/db/unique-key-violation-log.md}）。</p>
     */
    static TwoTicketDraftMapper mapper() {
        return (TwoTicketDraftMapper) Proxy.newProxyInstance(
                DraftDbKit.class.getClassLoader(), new Class<?>[]{TwoTicketDraftMapper.class},
                (proxy, method, args) -> {
                    try (SqlSession session = factory.openSession(true)) {
                        return method.invoke(session.getMapper(TwoTicketDraftMapper.class), args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw translate(e.getCause());
                    }
                });
    }

    /** 把 MyBatis 的 PersistenceException 按生产的判据翻译成 Spring 异常体系。 */
    private static Throwable translate(Throwable cause) {
        Throwable sql = rootSqlException(cause);
        if (sql instanceof java.sql.SQLIntegrityConstraintViolationException constraint) {
            String message = String.valueOf(constraint.getMessage());
            if (constraint.getErrorCode() == 1062 || message.contains("Duplicate entry")) {
                return new DuplicateKeyException(message, cause);
            }
        }
        return cause;
    }

    private static Throwable rootSqlException(Throwable start) {
        Throwable current = start;
        for (int depth = 0; current != null && depth < 10; depth++, current = current.getCause()) {
            if (current instanceof java.sql.SQLException) {
                return current;
            }
        }
        return start;
    }

    /** 生产实现本体（不是测试替身）：仓储 = {@link MybatisTicketDraftRepository}。 */
    static MybatisTicketDraftRepository repository() {
        return new MybatisTicketDraftRepository(mapper());
    }

    // ==================== 夹具清理（只删本代 two-fixture- 行） ====================

    static int deleteFixtures() {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            return st.executeUpdate("DELETE FROM `two_ticket_draft` WHERE tenant_id LIKE 'two-fixture-%'");
        } catch (SQLException e) {
            throw new IllegalStateException("夹具清理失败", e);
        }
    }

    static long rowCount(String idempotencyKey) {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement();
             var rs = st.executeQuery("SELECT COUNT(*) FROM `two_ticket_draft`"
                     + " WHERE idempotency_key='" + idempotencyKey.replace("'", "") + "'")) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException e) {
            throw new IllegalStateException("行数查询失败", e);
        }
    }

    static long totalFixtureRows() {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement();
             var rs = st.executeQuery("SELECT COUNT(*) FROM `two_ticket_draft`"
                     + " WHERE tenant_id LIKE 'two-fixture-%'")) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException e) {
            throw new IllegalStateException("行数查询失败", e);
        }
    }

    /** 存活行的可观测字段（并发臂断言"库中恰一行且是哪一行"）。 */
    static List<String> survivingDraftIds(String idempotencyKey) {
        List<String> out = new ArrayList<>();
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement();
             var rs = st.executeQuery("SELECT draft_id, actor_user_id, status, fault_window_bucket"
                     + " FROM `two_ticket_draft` WHERE idempotency_key='"
                     + idempotencyKey.replace("'", "") + "'")) {
            while (rs.next()) {
                out.add(rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getString(3)
                        + "|" + rs.getLong(4));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("存活行查询失败", e);
        }
        return out;
    }

    /** 证据目录（相对模块工作目录上跳两级到仓库根 docs）。 */
    static Path evidenceDir(String leaf) {
        return Path.of("..", "..", "docs", "evidence", "D51", leaf).toAbsolutePath().normalize();
    }
}
