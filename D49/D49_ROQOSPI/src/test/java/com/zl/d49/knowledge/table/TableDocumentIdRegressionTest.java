package com.zl.d49.knowledge.table;

import com.zl.d49.knowledge.table.dto.TableQueryHit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * P0-1 回归锁（任务书 §7.0/F09/C10，D49 缺陷前置轮）。
 *
 * <p>缺陷：{@code TableRecordRepository.queryByColumnValue} 的 SELECT 列清单不含
 * {@code te.document_id}，而 {@code TableRecordService} 用 camelCase 键
 * {@code getOrDefault("documentId","")} 读取 → {@code TableQueryHit.documentId} 恒空串
 * （列缺失 + 键名错配双重原因）。</p>
 *
 * <p><b>夹具生产同型纪律</b>：只替 JDBC 边界（子类覆写 queryForList，真 Repository/Service
 * 走真 SQL 构造路径）；返回行的投影由 <b>SQL 列清单现场推导</b>——模拟真库"没 SELECT
 * 的列拿不到"。因此修复前 P0-1a/b 必须 RED；若改前即绿说明用例没测到真路径（G-0 判据）。</p>
 *
 * <p>fixture：2 表（101/102）× 2 行 = 4 行，同属 two-fixture-doc-A。</p>
 */
class TableDocumentIdRegressionTest {

    private static final String DOC_A = "two-fixture-doc-A";

    /** KP4 冻结 cellSchema {"h","v","t","u"}；备注列 null 占位（缺失单元格 type="null"）。 */
    private static final String CELLS =
            "[{\"h\":\"备件编号\",\"v\":\"two-fixture-SP-01\",\"t\":\"string\",\"u\":null},"
                    + "{\"h\":\"数量\",\"v\":\"12\",\"t\":\"number\",\"u\":null},"
                    + "{\"h\":\"单位\",\"v\":\"件\",\"t\":\"string\",\"u\":null},"
                    + "{\"h\":\"备注\",\"v\":null,\"t\":\"null\",\"u\":null}]";

    private static final String HEADER = "[\"备件编号\",\"数量\",\"单位\",\"备注\"]";

    private final AtomicReference<String> lastJoinSql = new AtomicReference<>();
    private TableRecordService service;

    @BeforeEach
    void setUp() {
        service = new TableRecordService(new TableRecordRepository(new FixtureJdbc()), null, null);
    }

    /** 生产同型内存 JDBC：仅覆写读方法；未预期 SQL 直接失败（防测试走错路径假绿）。 */
    private final class FixtureJdbc extends JdbcTemplate {

        @Override
        public List<Map<String, Object>> queryForList(String sql, Object... args) {
            if (sql.contains("JSON_TABLE")) {
                lastJoinSql.set(sql);
                if (!Objects.equals(args.length > 0 ? args[0] : null, DOC_A)) {
                    return List.of();
                }
                List<Map<String, Object>> out = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("table_id", i < 2 ? 101L : 102L);
                    row.put("page_number", 3);
                    row.put("table_index", i < 2 ? 0 : 1);
                    row.put("version", 3);
                    row.put("row_index", i % 2);
                    row.put("cells_json", CELLS);
                    if (sql.contains("te.document_id")) {
                        row.put("document_id", DOC_A);   // 忠实投影：SELECT 了才给
                    }
                    out.add(row);
                }
                return out;
            }
            if (sql.contains("FROM d49_table_extract WHERE id = ?")) {
                long id = ((Number) args[0]).longValue();
                Map<String, Object> table = new LinkedHashMap<>();
                table.put("id", id);
                table.put("document_id", DOC_A);
                table.put("version", 3);
                table.put("page_number", 3);
                table.put("table_index", id == 101 ? 0 : 1);
                table.put("header_snapshot_json", HEADER);
                table.put("row_count", 2);
                table.put("col_count", 4);
                table.put("source_line_start", null);
                table.put("source_line_end", null);
                table.put("detect_flags", "");
                table.put("confidence", "HIGH");
                table.put("continuation_of_table_id", null);
                table.put("status", "ACTIVE");
                return List.of(table);
            }
            throw new AssertionError("夹具边界外的意外 SQL：" + sql);
        }
    }

    private List<TableQueryHit> hits() {
        return service.queryByColumnValue(DOC_A, "备件编号", "two-fixture-SP-01");
    }

    @Test
    @DisplayName("P0-1a：join SQL 列清单必须投出 te.document_id（修前 RED——锁 Repository 侧修复）")
    void joinSqlMustProjectDocumentIdColumn() {
        hits();
        assertThat(lastJoinSql.get())
                .as("F09：SELECT 无 te.document_id 则 hit.documentId 恒空，归因/鉴权拿空串")
                .isNotNull()
                .contains("te.document_id");
    }

    @Test
    @DisplayName("P0-1b：每条 hit 的 documentId 非空且等值入参（修前 RED——锁 Service 键名修复）")
    void everyHitDocumentIdNonBlankAndEqualsInput() {
        List<TableQueryHit> found = hits();
        assertThat(found).hasSize(4);
        for (TableQueryHit hit : found) {
            assertThat(hit.documentId())
                    .as("hit#" + hit.tableId() + "#" + hit.rowIndex() + " 的 documentId")
                    .isNotBlank()
                    .isNotEqualTo("null")
                    .isEqualTo(DOC_A);
        }
    }

    @Test
    @DisplayName("P0-1c：4 行覆盖 2 表且 cells 经生产反序列化路径（readCells/fillHeaders）等值回读")
    void hitsCoverBothTablesAndCellsDeserialized() {
        List<TableQueryHit> found = hits();
        Set<Long> tableIds = found.stream().map(TableQueryHit::tableId).collect(Collectors.toSet());
        assertThat(tableIds).containsExactlyInAnyOrder(101L, 102L);
        TableQueryHit first = found.get(0);
        assertThat(first.cells()).hasSize(4);
        assertThat(first.cells().get(1).type()).isEqualTo("number");
        assertThat(first.cells().get(3).value()).isNull();   // 缺失单元格 null 占位不串列
        assertThat(first.version()).isEqualTo("3");
    }

    @Test
    @DisplayName("P0-1d：跨文档不误命中（锁夹具 WHERE 过滤真实性，防「恒 4 行」假绿）")
    void crossDocumentQueryReturnsNoRows() {
        assertThat(service.queryByColumnValue("two-fixture-doc-OTHER", "备件编号", "two-fixture-SP-01"))
                .isEmpty();
    }
}
