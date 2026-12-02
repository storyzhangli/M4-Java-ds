package com.zl.d49.tool;

import com.zl.d49.tool.spare.TwoSparePartStockRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-P19/20/21 真库对账件（唯一达真表 two_spare_part_stock 的用例；档①三链路
 * 存在性实证——单测 fake 只锁语义，本件锁"列名/类型/谓词在 MySQL 8 真库可执行"）。
 *
 * <p>纪律（D-13④）：全部行 part_code 以 {@code two-fixture-} 前缀；@AfterAll 按
 * 前缀清理并断言 count 回到基线（表本轮新建，基线=0）；连接参数与 docs/temp_docs
 * 探测件同源（MYSQL_PASSWORD 环境变量，fallback 本地默认）。除夹具行外零写入、
 * 零 DDL（表已由 A2 建毕，禁再建）。</p>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SpareStockFixtureTest {

    private static final String URL = "jdbc:mysql://127.0.0.1:3306/ai_db"
            + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai"
            + "&characterEncoding=utf8";

    private JdbcTemplate jdbc;
    private TwoSparePartStockRepository repository;
    private long baseline;

    private static String password() {
        String env = System.getenv("MYSQL_PASSWORD");
        return env == null || env.isBlank() ? "123456" : env;
    }

    @BeforeAll
    void connect() {
        DriverManagerDataSource ds = new DriverManagerDataSource(URL, "root", password());
        jdbc = new JdbcTemplate(ds);
        repository = new TwoSparePartStockRepository(jdbc);
        assertThat(repository.tableExists())
                .as("A2 建表在场（G-0 前提；缺失=库面漂移，本件红即环境缺陷）").isTrue();
        assertThat(repository.deleteFixtures()).isGreaterThanOrEqualTo(0); // 前轮残留防御
        baseline = repository.countAll();
    }

    @AfterAll
    void cleanup() {
        if (repository != null) {
            repository.deleteFixtures();
            assertThat(repository.countAll())
                    .as("夹具用后归零对账（D-13④）").isEqualTo(baseline);
        }
    }

    private Map<String, Object> fixtureRow(String partCode, String name, String model,
                                           Long qty, String unit, LocalDateTime asOf) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("part_code", partCode);
        row.put("part_name", name);
        row.put("device_model", model);
        row.put("stock_quantity", qty);
        row.put("stock_unit", unit);
        row.put("availability", qty == null ? "UNKNOWN" : (qty == 0 ? "OUT_OF_STOCK" : "IN_STOCK"));
        row.put("data_as_of", asOf == null ? null : Timestamp.valueOf(asOf));
        row.put("source_ref", "two-fixture-ref-" + partCode);
        row.put("record_hash", "f".repeat(64));
        // A2 DDL 现场事实：updated_at DATETIME(6) NOT NULL 且无默认值（§7.3 未列）——
        // 夹具插入必须显式给值，登记进缺陷文档（真库写面另立建模时须一并治理）
        row.put("updated_at", Timestamp.valueOf(LocalDateTime.now()));
        return row;
    }

    @Test
    @DisplayName("真库三链路：探测→插入→queryById/queryByModelOrKeyword→字段回读一致")
    void realDatabaseThreeReadPaths() {
        LocalDateTime asOf = LocalDateTime.of(2026, 11, 20, 9, 30);
        assertThat(repository.insertFixture(fixtureRow("two-fixture-db1", "深沟球轴承",
                "CNC-850", 12L, "套", asOf))).isEqualTo(1);
        assertThat(repository.insertFixture(fixtureRow("two-fixture-db2", "同步齿形带",
                "CNC-850", 0L, null, null))).isEqualTo(1);

        List<Map<String, Object>> byModel = repository.queryByModelOrKeyword(
                "CNC-850", null, 10);
        assertThat(byModel).hasSizeGreaterThanOrEqualTo(2);
        Map<String, Object> r1 = byModel.stream()
                .filter(r -> "two-fixture-db1".equals(String.valueOf(r.get("part_code"))))
                .findFirst().orElseThrow();
        assertThat(((Number) r1.get("stock_quantity")).longValue()).isEqualTo(12L);
        assertThat(String.valueOf(r1.get("stock_unit"))).isEqualTo("套");
        // MySQL 8 驱动 4.2 行为：DATETIME 列回读为 LocalDateTime（非旧 Timestamp）——
        // 适配器 toLocalDateTime 双分支兼容（本行即该行为的存在性实证）
        assertThat(r1.get("data_as_of")).isInstanceOf(LocalDateTime.class);
        assertThat(r1.get("data_as_of")).isEqualTo(asOf);
        // D-15 结构防呆真库臂：投影无 updated_at/created_at 键
        assertThat(r1).doesNotContainKey("updated_at").doesNotContainKey("created_at");

        long id2 = ((Number) byModel.stream()
                .filter(r -> "two-fixture-db2".equals(String.valueOf(r.get("part_code"))))
                .findFirst().orElseThrow().get("id")).longValue();
        List<Map<String, Object>> byId = repository.queryById(id2);
        assertThat(byId).hasSize(1);
        assertThat(((Number) byId.get(0).get("stock_quantity")).longValue()).isZero(); // 真值 0≠NULL
        assertThat(byId.get(0).get("data_as_of")).isNull(); // NULL 语义过库回读保真

        assertThat(repository.queryByModelOrKeyword("CNC-850", "齿形带", 10))
                .anySatisfy(r -> assertThat(String.valueOf(r.get("part_name")))
                        .isEqualTo("同步齿形带")); // LIKE 中文谓词真库可执行

        // 清理后本夹具不可见（前缀清理链路实证，非全表删除）
        repository.deleteFixtures();
        assertThat(repository.queryByModelOrKeyword("CNC-850", null, 10)).isEmpty();
        assertThat(repository.countAll()).isEqualTo(baseline);
    }
}
