package com.zl.d49.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d49.tool.port.model.SparePartStockView;
import com.zl.d49.tool.port.model.SparePartView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-P24 字段白名单与越权字段（矩阵 forbiddenFields 轴，H8 白名单唯一约束源）。
 *
 * <p>双臂：<b>入参臂</b>——白名单外字段（含矩阵禁字段 unit/stockQuantity/documentId
 * 打到 stock 面）→ ARGS_UNKNOWN_FIELD 且端口零调用；<b>出参臂</b>——两个视图的
 * record 组件集与 §7.3 白名单<b>双向等集</b>（多一字段=泄漏面，少一字段=契约违约），
 * 序列化文本零禁词（price/supplier/purchaseOrder 等仓外概念禁被视图间接携带）。</p>
 */
class SpareFieldWhitelistTest {

    @TempDir
    Path tmp;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @AfterEach
    void tearDown() {
        SpareTestKit.signOut();
    }

    private static List<String> componentsOf(Class<?> recordType) {
        return Arrays.stream(recordType.getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName).toList();
    }

    @Test
    @DisplayName("出参臂：检索面 SparePartView 组件集 = QUERY_WHITELIST（9 字段双向等集，禁增减）")
    void queryViewComponentsEqualWhitelist() {
        assertThat(componentsOf(SparePartView.class))
                .containsExactlyElementsOf(SpareTestKit.QUERY_WHITELIST);
    }

    @Test
    @DisplayName("出参臂：详情面 SparePartStockView 组件集 = STOCK_WHITELIST（8 字段双向等集）")
    void stockViewComponentsEqualWhitelist() {
        assertThat(componentsOf(SparePartStockView.class))
                .containsExactlyElementsOf(SpareTestKit.STOCK_WHITELIST);
    }

    @Test
    @DisplayName("入参臂：stock 面打 documentId/deviceModel/unit（矩阵禁字段）→ ARGS_UNKNOWN_FIELD")
    void matrixForbiddenFieldsRejectedOnStockPort() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        SpareTestKit.signInAs("u1");

        for (String forbidden : List.of("documentId", "deviceModel", "partKeyword", "unit",
                "stockQuantity")) {
            ToolExecutionResult r = h.service().invoke(new ToolInvocationRequest(
                    "get_spare_part_stock", "v6",
                    Map.of("partRef", "TBL-1#1", forbidden, "x"), false));
            assertThat(r.reasonCode())
                    .as("stock 面禁字段 %s（matrix v5 row6 forbiddenFields）", forbidden)
                    .isEqualTo(ToolReasonCode.TOOL_ARGS_UNKNOWN_FIELD);
            assertThat(r.status()).isEqualTo(ToolStatus.ARGS_INVALID);
        }
        assertThat(h.stockCalls().get()).isZero(); // 校验先于端口（H8）
    }

    @Test
    @DisplayName("schema properties ≡ catalog allowedFields（双向等集，query/stock 双面）")
    void schemaPropertiesEqualCatalogAllowedFields() throws Exception {
        JsonNode catalog = readCatalog();
        assertTwoWay(catalog, "query_spare_part",
                "/tool-catalog/schema/query_spare_part.schema.json");
        assertTwoWay(catalog, "get_spare_part_stock",
                "/tool-catalog/schema/get_spare_part_stock.schema.json");
    }

    private static void assertTwoWay(JsonNode catalog, String tool, String schemaPath)
            throws Exception {
        JsonNode entry = null;
        for (JsonNode t : catalog.path("tools")) {
            if (tool.equals(t.path("toolName").asText())) {
                entry = t;
            }
        }
        assertThat(entry).as("catalog 含 %s", tool).isNotNull();
        JsonNode schema;
        try (InputStream in = SpareFieldWhitelistTest.class.getResourceAsStream(schemaPath)) {
            assertThat(in).as("schema 在 classpath：%s（Phase 1 迁移项）", schemaPath).isNotNull();
            schema = MAPPER.readTree(in);
        }
        List<String> allowed = new java.util.ArrayList<>();
        entry.path("allowedFields").forEach(n -> allowed.add(n.asText()));
        List<String> props = new java.util.ArrayList<>();
        schema.path("properties").fieldNames().forEachRemaining(props::add);
        assertThat(props).containsExactlyInAnyOrderElementsOf(allowed);
        assertThat(schema.path("additionalProperties").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("序列化出栈零仓外禁词：price/supplier/purchaseOrder 不得被任何字段间接携带")
    void serializedViewsCarryNoOutboundForbiddenConcepts() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().rows.add(SpareTestKit.stockRow(6, "two-fix-fw", "丝杠", "CNC-850",
                3L, "根", java.time.LocalDateTime.now().minusDays(1),
                "two-fixture-fw-01", null, null, null));
        SpareTestKit.signInAs("u1");

        String json;
        try {
            json = MAPPER.writeValueAsString(h.stock("TBL-6#1").items());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        for (String word : List.of("price", "supplier", "purchaseOrder", "cost", "金额",
                "采购", "单价")) {
            assertThat(json).as("出栈 JSON 禁词 %s", word).doesNotContain(word);
        }
    }

    @Test
    @DisplayName("partRef pattern 封闭：TBL-数字#数字 / SPARE-UNKNOWN 放行，伪造备件号 ARGS_INVALID")
    void partRefPatternClosesFabricatedRefs() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        SpareTestKit.signInAs("u1");

        for (String bad : List.of("SPARE-BEARING-01", "TBL-abc#1", "TBL-1", "SPARE-1",
                "TBL-1#1#2", "tblextra", "SPARE-UNKNOWN-EXTRA")) {
            ToolExecutionResult r = h.stock(bad);
            assertThat(r.reasonCode())
                    .as("非法引用形态 %s 必被 pattern 闸拒绝（禁造备件号）", bad)
                    .isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);
        }
        assertThat(h.stock("TBL-7#12").status()).isNotEqualTo(ToolStatus.ARGS_INVALID);
        assertThat(h.stock("SPARE-UNKNOWN").status()).isEqualTo(ToolStatus.OK);
    }

    private static JsonNode readCatalog() throws Exception {
        try (InputStream in = SpareFieldWhitelistTest.class
                .getResourceAsStream("/tool-catalog/tool-catalog.json")) {
            return MAPPER.readTree(in);
        }
    }
}
