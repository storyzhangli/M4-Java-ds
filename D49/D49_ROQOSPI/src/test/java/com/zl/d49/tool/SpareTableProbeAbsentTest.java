package com.zl.d49.tool;

import com.zl.d49.knowledge.table.TableRecordRepository;
import com.zl.d49.knowledge.table.TableRecordService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * P0-2 回归锁（任务书 §7.0：表格档入口必须存在性探测，禁把"表不存在"洗成"无库存"）。
 *
 * <p>本机实测基线（执行轮留痕 db-table-probe.md）：d49_table_extract / d49_table_row
 * 在 ai_db <b>不存在</b>，而主 yml KNOWLEDGE_TABLE_ENABLED:true 默认开——历史
 * {@code TableRecordService} 一触库即 SQLSyntaxError。修复闸件 =
 * {@code com.zl.d49.tool.spare.TwoSparePartStockRepository#tableExists()}（只读
 * information_schema 探测，进入表格档前的第一道门）。</p>
 *
 * <p>臂 2/3 用反射断言（类不存在 = 断言级 RED，非编译失败）；适配器落档语义
 * （probe=false → TOOL_DATA_UNAVAILABLE 且出栈无库存 token）在 Phase 1 接线后由
 * {@code SpareEmptyVsUnavailableTest}/{@code SpareErrorNotInStockTest} 承接（§8.1）。</p>
 */
class SpareTableProbeAbsentTest {

    /** 臂 1（现状即绿，防回归被"修"成吞异常）：表不存在的 SQL 异常必须原样上抛，不得变成空结果。 */
    @Test
    @DisplayName("P0-2a：d49_table_* 缺失态 SQL 异常原样传播，禁被吞成空集（异常≠无库存）")
    void absentTableSqlErrorMustPropagateNotBecomeEmpty() {
        TableRecordService service = new TableRecordService(
                new TableRecordRepository(new AbsentTableJdbc()), null, null);

        assertThatThrownBy(() -> service.queryByColumnValue("DOC-A", "备件编号", "SP-01"))
                .isInstanceOf(BadSqlGrammarException.class)
                .hasMessageContaining("bad SQL grammar")
                // 真库同型："Table ... doesn't exist" 在 SQLException cause 层（NestedRuntimeException
                // 的 getMessage 不拼 cause 文本），断言穿透 cause 锁语义
                .hasCauseInstanceOf(SQLException.class)
                .satisfies(t -> assertThat(t.getCause()).hasMessageContaining("doesn't exist"));
        // 语义钉桩：调用方拿不到任何 TableQueryHit——档位映射（false→DATA_UNAVAILABLE）断言
        // 在 Phase 1 适配器接线后由 SpareEmptyVsUnavailableTest 双写（§8.1 三分矩阵）。
    }

    /** 生产同型替身边界：一切触库即抛"表不存在"（复现主 yml 开关开 + 库表缺的运行态）。 */
    private static final class AbsentTableJdbc extends JdbcTemplate {
        @Override
        public List<Map<String, Object>> queryForList(String sql, Object... args) {
            throw new BadSqlGrammarException("queryByColumnValue", sql,
                    new SQLException("Table 'ai_db.d49_table_extract' doesn't exist"));
        }
    }

    /** 臂 2（改前 RED——闸件类不存在）：存在性探测闸件必须存在且表名合规集中定义。 */
    @Test
    @DisplayName("P0-2b：TwoSparePartStockRepository 闸件存在，STOCK_TABLE 常量定名 two_spare_part_stock")
    void probeGateComponentMustExistWithCentralizedTableName() {
        Class<?> repo = loadGateComponent();
        try {
            Field table = repo.getField("STOCK_TABLE");
            assertThat(table.get(null))
                    .as("F20 范式：表名以 static final 常量集中定义，禁散写字符串")
                    .isEqualTo("two_spare_part_stock");
            Method probe = repo.getMethod("tableExists");
            assertThat(probe.getReturnType()).isEqualTo(boolean.class);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError("P0-2 闸件缺 STOCK_TABLE/tableExists 成员：" + ex, ex);
        }
    }

    /** 臂 3（改前 RED）：探测 SQL 必须只读（information_schema-only），且表缺失映射 false。 */
    @Test
    @DisplayName("P0-2c：探测只读 information_schema；表不存在时 tableExists()=false（落档②③的入口信号）")
    void probeIsReadOnlyAndMapsAbsentTableToFalse() throws Exception {
        Class<?> repo = loadGateComponent();
        RecordingJdbcTemplate jdbc = new RecordingJdbcTemplate();
        Constructor<?> ctor = repo.getConstructor(JdbcTemplate.class);
        Object instance = ctor.newInstance(jdbc);
        boolean exists = (boolean) repo.getMethod("tableExists").invoke(instance);

        assertThat(exists).as("count=0 → 不存在").isFalse();
        assertThat(jdbc.lastSql.get()).as("探测唯一合法数据源 = information_schema")
                .containsIgnoringCase("information_schema");
        for (String forbidden : new String[]{"INSERT", "UPDATE", "DELETE", "DROP", "CREATE", "ALTER", "TRUNCATE"}) {
            assertThat(jdbc.lastSql.get().toUpperCase())
                    .as("探测 SQL 只读断言（P0-2/H6/KP6）：" + forbidden)
                    .doesNotContain(forbidden + " ");
        }
    }

    /** 生产同型记录型 JDBC：queryForObject 恒返 0（表缺失基线）并捕获 SQL 原文。 */
    private static final class RecordingJdbcTemplate extends JdbcTemplate {
        final AtomicReference<String> lastSql = new AtomicReference<>();

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            lastSql.set(sql);
            return requiredType.cast(Integer.valueOf(0));
        }
    }

    private Class<?> loadGateComponent() {
        try {
            return Class.forName("com.zl.d49.tool.spare.TwoSparePartStockRepository");
        } catch (ClassNotFoundException ex) {
            throw new AssertionError(
                    "P0-2 修复闸件未建立（改前预期 RED）：com.zl.d49.tool.spare.TwoSparePartStockRepository", ex);
        }
    }
}
