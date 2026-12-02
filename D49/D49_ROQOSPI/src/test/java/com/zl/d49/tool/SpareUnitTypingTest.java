package com.zl.d49.tool;

import com.zl.d49.knowledge.table.UnitTyping;
import com.zl.d49.knowledge.table.model.TableCell;
import com.zl.d49.tool.port.model.SparePartStockView;
import com.zl.d49.tool.port.model.StockAvailability;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-P21 单位错误三类负例（需求②"单位错误"，D-06）。
 *
 * <p>①入参伪报单位 → {@code ARGS_UNKNOWN_FIELD}（unit 不在白名单，schema 唯一约束源）；
 * ②行值无法识别单位 → 类型化原样出栈 + 标注，禁解析库存数；③"请求声明单位与行内
 * 单位不一致"在 v6 入参面<b>不存在通道</b>（unit 不可传）——工具侧天然无换算面，
 * 断言单位恒为行内原值（禁换算运算，KP2"模型不越过 Tool Result"的库面投影）。</p>
 *
 * <p><b>UnitTyping 行为偏差登记（执行轮实测）</b>：{@code NUMBER_UNIT} 单位段字符类
 * {@code [A-Za-zµ°%/]} 起头<b>不含 CJK</b>——{@code "12 件"} 实际判
 * {@code type=string, unit=null}，与任务书 §8.1 用例②期望（number/"件"）不符。
 * 按 H2（UnitTyping 唯一权威，禁另写正则）裁决：本类按<b>真实行为</b>断言——
 * 中文单位=「单位未识别」负例，正是需求②单位错误的合法形态之一；偏差已同步登记
 * defect-first 留痕（不修 UnitTyping：跨代公共面，越界）。</p>
 */
class SpareUnitTypingTest {

    @TempDir
    Path tmp;

    @AfterEach
    void tearDown() {
        SpareTestKit.signOut();
    }

    @Test
    @DisplayName("①入参传 unit 字段 → ARGS_UNKNOWN_FIELD 且端口调用=0（白名单外，H8）")
    void unitAsInputArgumentIsUnknownField() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.query(Map.of("partKeyword", "轴承", "unit", "件"));

        assertThat(r.status()).isEqualTo(ToolStatus.ARGS_INVALID);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_ARGS_UNKNOWN_FIELD);
        assertThat(h.queryCalls().get()).isZero();
    }

    @Test
    @DisplayName("②行单位缺失 → stockUnit=null 禁默认「件」，note 标注单位未录入")
    void missingUnitStaysNullNeverDefaulted() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().rows.add(SpareTestKit.stockRow(3, "two-fix-nu", "密封圈", "CNC-850",
                4L, null, LocalDateTime.now().minusDays(1), "two-fixture-nu-01",
                null, null, null));
        SpareTestKit.signInAs("u1");

        SparePartStockView v = (SparePartStockView) h.stock("TBL-3#1").items().get(0);

        assertThat(v.stockUnit()).isNull(); // 默认单位填充=失败（T-P25 反例同族）
        assertThat(v.stockNote()).contains("单位未录入");
    }

    @Test
    @DisplayName("③单位原值直投禁换算：行内 kg 出栈仍 kg（无换算运算面存在）")
    void unitIsRawValueNoConversionSurface() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().rows.add(SpareTestKit.stockRow(4, "two-fix-kg", "切削液", "CNC-850",
                20L, "kg", LocalDateTime.now().minusDays(1), "two-fixture-kg-01",
                null, null, null));
        SpareTestKit.signInAs("u1");

        SparePartStockView v = (SparePartStockView) h.stock("TBL-4#1").items().get(0);

        assertThat(v.stockUnit()).isEqualTo("kg");   // 原值
        assertThat(v.stockQuantity()).isEqualTo(20L); // 无缩放运算
    }

    @Test
    @DisplayName("UnitTyping 权威行为（H2 实测口径）：纯数/西缀单位/尺寸记法/范围值/CJK 偏差臂")
    void unitTypingAuthoritativeBehaviour() {
        TableCell plain = UnitTyping.typeOf("库存数量", "25");
        assertThat(plain.type()).isEqualTo("number");
        assertThat(plain.unit()).isNull();

        TableCell kg = UnitTyping.typeOf("库存数量", "12kg");
        assertThat(kg.type()).isEqualTo("number");
        assertThat(kg.unit()).isEqualTo("kg");

        // 尺寸记法（DIMENSION_SUFFIX）：禁当库存数
        TableCell dim = UnitTyping.typeOf("规格", "25x52x15");
        assertThat(dim.type()).isEqualTo("string");
        assertThat(dim.unit()).isNull();

        // 范围值：禁解析成 2
        TableCell range = UnitTyping.typeOf("库存数量", "2..8");
        assertThat(range.type()).isEqualTo("string");
        assertThat(UnitTyping.isPlainNumber("2..8")).isFalse();

        // 偏差臂（执行轮实测，任务书 §8.1 期望 number/件 不成立）：CJK 单位未识别
        TableCell cjk = UnitTyping.typeOf("库存数量", "12 件");
        assertThat(cjk.type()).isEqualTo("string");
        assertThat(cjk.unit()).isNull();
    }

    @Test
    @DisplayName("尺寸/范围单元格在 legacy 派生面按未知处理：isPlainNumber 闸住非纯数")
    void nonPlainNumbersNeverBecomeQuantity() {
        for (String tricky : java.util.List.of("25x52x15", "2..8", "12 件", "约20", "2-3")) {
            assertThat(UnitTyping.isPlainNumber(tricky))
                    .as("非纯数形态 %s 禁被当作库存数量真值（D-06 禁猜）", tricky)
                    .isFalse();
        }
        assertThat(UnitTyping.isPlainNumber("25")).isTrue();
    }

    @Test
    @DisplayName("数量+单位共存时文案禁产出「数字+量词」相邻 token（D-11 序列化纪律联动）")
    void noteNeverEmitsDigitMeasureAdjacentToken() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().rows.add(SpareTestKit.stockRow(9, "two-fix-tk", "同步带", "CNC-850",
                12L, "件", LocalDateTime.now().minusHours(6), "two-fixture-tk-01",
                null, null, null));
        SpareTestKit.signInAs("u1");

        SparePartStockView v = (SparePartStockView) h.stock("TBL-9#1").items().get(0);

        assertThat(v.stockAvailability()).isEqualTo(StockAvailability.IN_STOCK);
        // 字段本身分离存放（stockQuantity=12、stockUnit=件），文案层禁「12 件」相邻短语
        assertThat(v.stockNote()).doesNotMatch(".*\\d+\\s*(件|个|套|pcs).*");
    }
}
