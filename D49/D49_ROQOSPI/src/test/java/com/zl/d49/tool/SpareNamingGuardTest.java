package com.zl.d49.tool;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R2.2 命名守卫（任务书 §7.6/H13/H14/F25-F27）。
 *
 * <p><b>作用域＝本轮新增件</b>，禁扫全仓——既有代际件（6 张代际表 / 64 处引用 /
 * {@code D49SpringAiApplication.java}）按用户指令保持原样，全仓扫描会上线即 60+ 红
 * （D48 D-17"守卫自身带病"教训）。两级强度与用户原话一致：</p>
 * <ul>
 *   <li><b>硬（必须）</b>：新建表名 `^two_[a-z0-9_]+$` 且不含代际号、DDL COLLATE=utf8mb4_0900_ai_ci
 *       （F22：与 knowledge_document 同校，否则归因 join 必 1267）→ 违反即红；</li>
 *   <li><b>软（不推荐）</b>：本轮新增源码/配置文件名带代际号 → 仅警告 + 留痕（H14），不判红。</li>
 * </ul>
 */
class SpareNamingGuardTest {

    private static final Pattern TABLE_STRICT = Pattern.compile("^two_[a-z0-9_]+$");
    private static final Pattern GENERATION = Pattern.compile("(?i)(?:^|[^a-z0-9])[dD]4\\d(?:[_-]|$)");
    private static final Pattern CREATE_TABLE =
            Pattern.compile("(?i)CREATE\\s+TABLE(?:\\s+IF\\s+NOT\\s+EXISTS)?\\s+`?([A-Za-z0-9_]+)`?");
    private static final Pattern COLLATE = Pattern.compile("(?i)COLLATE\\s*=\\s*([A-Za-z0-9_]+)");

    /** 本轮新增件白名单（§7.1；软断言用，文件未出现时跳过——Phase 1 落地后自动纳入）。 */
    private static final List<String> NEW_ARTIFACT_NAMES = List.of(
            "TwoSparePartStockRepository", "SparePartStockPort", "SpareStockArgs",
            "SparePartStockView", "StockAvailability", "TableOrDocSourcedSparePartAdapter",
            "schema-two-spare-part-stock", "get_spare_part_stock.schema",
            "SpareTableProbeAbsent", "SpareNamingGuard", "TableDocumentIdRegression",
            "SpareEmptyVsUnavailable", "SpareStaleData", "SpareUnitTyping",
            "SparePermissionDenial", "SpareErrorNotInStock", "SpareNoHallucination",
            "SpareFieldWhitelist", "SpareToolContractV6");

    // ---- 纯判定函数（拒臂的输入是本函数本身，双臂验证不依赖真实文件篡改） ----

    static boolean tableNamingCompliant(String tableName) {
        return TABLE_STRICT.matcher(tableName).matches() && !GENERATION.matcher("_" + tableName).find();
    }

    static boolean collationCompliant(String collation) {
        return "utf8mb4_0900_ai_ci".equals(collation);
    }

    @Test
    @DisplayName("H13 拒臂：代际名/缺前缀名/general_ci 必须被判定拒绝（守卫自身不带病）")
    void rejectArmTamperedValuesMustBeRefused() {
        assertThat(tableNamingCompliant("d49_spare_part")).isFalse();
        assertThat(tableNamingCompliant("spare_stock")).isFalse();
        assertThat(tableNamingCompliant("two_d49_spare_stock")).isFalse();
        assertThat(tableNamingCompliant("TWO_SPARE_PART_STOCK")).isFalse();   // 大小写不符 ^two_
        assertThat(tableNamingCompliant("two_spare_part_stock")).isTrue();
        assertThat(tableNamingCompliant("two_vector_index_task")).isTrue();   // 既有范式同型
        assertThat(collationCompliant("utf8mb4_general_ci")).isFalse();
        assertThat(collationCompliant("utf8mb4_0900_ai_ci")).isTrue();
    }

    @Test
    @DisplayName("H13 硬臂：闸件 STOCK_TABLE 常量必须 two_ 前缀且无代际（闸件不存在=RED）")
    void hardArmStockTableConstantMustComply() {
        String stockTable;
        try {
            Class<?> repo = Class.forName("com.zl.d49.tool.spare.TwoSparePartStockRepository");
            Field f = repo.getField("STOCK_TABLE");
            stockTable = String.valueOf(f.get(null));
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError("命名守卫目标（本轮新建闸件）不存在，P0-2 修复未落地：" + ex, ex);
        }
        assertThat(tableNamingCompliant(stockTable))
                .as("新建表名必须匹配 ^two_[a-z0-9_]+$ 且不含代际号（§7.6 硬级）")
                .isTrue();
    }

    @Test
    @DisplayName("H13 硬臂：DDL 规格件+入库版所有 CREATE TABLE 名合规且 COLLATE=0900_ai_ci（F22/P0-3 对账）")
    void hardArmDdlSpecMustComply() throws Exception {
        Path base = Path.of(System.getProperty("user.dir")).normalize();
        List<Path> ddls = List.of(
                base.resolve("../../docs/temp_docs/D49/ddl/two_spare_part_stock.sql"),
                base.resolve("src/main/resources/db/schema-two-spare-part-stock.sql"));
        int seen = 0;
        for (Path ddl : ddls) {
            if (Files.exists(ddl)) {
                seen++;
                assertThat(Files.exists(ddl)).as("DDL 件必须存在：" + ddl).isTrue();
                // 先剥 -- 行注释再匹配：注释里的说明性 "CREATE TABLE IF NOT EXISTS" 不是建表语句（防误报）
                String text = Files.readString(ddl).replaceAll("(?m)^\\s*--.*$", "");

                Matcher create = CREATE_TABLE.matcher(text);
                int count = 0;
                while (create.find()) {
                    count++;
                    assertThat(tableNamingCompliant(create.group(1)))
                            .as("DDL 建表名 %s 必须 two_ 前缀无代际", create.group(1))
                            .isTrue();
                }
                assertThat(count).as("该 DDL 件恰好 1 张新建表（D-13：禁第二张）").isEqualTo(1);

                Matcher collation = COLLATE.matcher(text);
                boolean hasCollate = false;
                while (collation.find()) {
                    hasCollate = true;
                    assertThat(collationCompliant(collation.group(1)))
                            .as("新表 COLLATE 必须与 knowledge_document 同校，否则归因 join 1267（F22）")
                            .isTrue();
                }
                assertThat(hasCollate).as("DDL 必须显式声明 COLLATE（禁依赖库默认）").isTrue();
                assertThat(text).doesNotContainIgnoringCase("DROP TABLE");
                assertThat(text).doesNotContainIgnoringCase("DELETE FROM");
            }
        }
        assertThat(seen).as("规格件必在；入库版未落=档①未完成（Phase 1 计件）")
                .isBetween(1, 2);
    }

    @Test
    @DisplayName("H14 软臂：本轮新增件名带代际号→警告留痕不判红；证据/文档目录豁免")
    void softArmNewArtifactNamesWarnOnly() {
        List<String> warnings = NEW_ARTIFACT_NAMES.stream()
                .filter(name -> GENERATION.matcher("_" + name).find())
                .toList();
        for (String w : warnings) {
            // 留痕行为：surefire 输出捕获进证据（G-0 登记），按用户原话强度="不推荐"→不 fail
            System.err.println("[SPARE-NAMING-SOFT-WARN] 新增件名含代际号（不推荐级）：" + w);
        }
        assertThat(warnings)
                .as("本轮清单按 R2.2 命名（TwoSparePartStockRepository 等），预期零警告；出现即登记")
                .isEmpty();
    }
}
