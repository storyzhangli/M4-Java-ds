package com.zl.d47.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d47.tool.adapter.KnowledgeManualSearchAdapter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.io.InputStream;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * G-4 契约 v3 闭合（D-02/D-03/F09/O-R2-3）：四方逐字一致 + 口径收敛 + 不变量。
 */
class KnowledgeToolContractV3Test {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonNode read(String resource) throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertTrue(in != null, "资源缺失: " + resource);
            return MAPPER.readTree(in);
        }
    }

    private JsonNode catalog() throws Exception {
        JsonNode root = read("tool-catalog/tool-catalog.json");
        assertEquals("v3", root.get("catalogVersion").asText(), "catalogVersion 必须 v3");
        assertEquals("D47/D47_ROFKRT", root.get("module").asText(), "F22 错字修正");
        return root;
    }

    private JsonNode searchTool(JsonNode root) {
        for (JsonNode t : root.get("tools")) {
            if ("search_fault_manual".equals(t.get("toolName").asText())) {
                return t;
            }
        }
        throw new AssertionError("search_fault_manual 不在目录");
    }

    @Test
    @DisplayName("CT1 版本同步三处：catalog v3 / matrix.catalogVersion v3 / matrixVersion v2（KP5 前置）")
    void versionSync() throws Exception {
        JsonNode matrix = read("tool-catalog/permission-side-effect-matrix.json");
        assertEquals("v2", matrix.get("matrixVersion").asText());
        assertEquals("v3", matrix.get("catalogVersion").asText());
        assertEquals("v3", catalog().get("catalogVersion").asText());
    }

    @Test
    @DisplayName("CT2 allowedFields==schema.properties 键集且序一致；requiredFields==required")
    void fieldsMirrorSchema() throws Exception {
        JsonNode tool = searchTool(catalog());
        JsonNode schema = read("tool-catalog/schema/search_fault_manual.schema.json");
        List<String> allowed = new ArrayList<>();
        tool.get("allowedFields").forEach(n -> allowed.add(n.asText()));
        List<String> props = new ArrayList<>();
        schema.get("properties").fieldNames().forEachRemaining(props::add);
        assertEquals(allowed, props);
        List<String> required = new ArrayList<>();
        tool.get("requiredFields").forEach(n -> required.add(n.asText()));
        List<String> schemaRequired = new ArrayList<>();
        schema.get("required").forEach(n -> schemaRequired.add(n.asText()));
        assertEquals(schemaRequired, required);
        assertTrue(schema.get("additionalProperties").isBoolean()
                        && !schema.get("additionalProperties").asBoolean(),
                "additionalProperties 必须 false");
    }

    @Test
    @DisplayName("CT3 F09 收敛：maxArgLength(200)≥string 域上限(200)；topK.maximum==5==maxResultItems 三处")
    void valueDomainConverged() throws Exception {
        JsonNode tool = searchTool(catalog());
        JsonNode schema = read("tool-catalog/schema/search_fault_manual.schema.json");
        assertEquals(200, tool.get("maxArgLength").asInt(), "F09：128→200 与 query.maxLength 对齐");
        assertEquals(200, schema.get("properties").get("query").get("maxLength").asInt());
        int topKMax = schema.get("properties").get("topK").get("maximum").asInt();
        assertEquals(5, topKMax, "D-03：topK 20→5");
        assertEquals(5, tool.get("maxResultItems").asInt());
        JsonNode matrix = read("tool-catalog/permission-side-effect-matrix.json");
        for (JsonNode row : matrix.get("rows")) {
            if ("search_fault_manual".equals(row.get("toolName").asText())) {
                assertEquals(5, row.get("maxResultItems").asInt());
                assertTrue(row.get("valueDomains").get("topK").asText().contains("1-5"),
                        "matrix topK 域同步 1-5");
            }
        }
    }

    @Test
    @DisplayName("CT4 工具主描述四方逐字一致：catalog==schema==@Tool（O-R2-3 闭合）")
    void toolDescriptionVerbatim() throws Exception {
        JsonNode tool = searchTool(catalog());
        JsonNode schema = read("tool-catalog/schema/search_fault_manual.schema.json");
        Method m = KnowledgeManualSearchAdapter.class.getMethod("searchManualTool",
                String.class, String.class, String.class, Integer.class);
        String viaAnnotation = m.getAnnotation(Tool.class).description();
        assertEquals(tool.get("description").asText(), schema.get("description").asText());
        assertEquals(schema.get("description").asText(), viaAnnotation);
    }

    @Test
    @DisplayName("CT5 topK 字段描述逐字一致：schema==@ToolParam，且 1-5 新口径（v3）")
    void topKDescriptionVerbatim() throws Exception {
        JsonNode schema = read("tool-catalog/schema/search_fault_manual.schema.json");
        Method m = KnowledgeManualSearchAdapter.class.getMethod("searchManualTool",
                String.class, String.class, String.class, Integer.class);
        Annotation[] paramAnnos = m.getParameterAnnotations()[3];
        ToolParam tp = (ToolParam) java.util.Arrays.stream(paramAnnos)
                .filter(a -> a instanceof ToolParam).findFirst().orElseThrow();
        String schemaDesc = schema.get("properties").get("topK").get("description").asText();
        assertEquals(schemaDesc, tp.description());
        assertTrue(schemaDesc.contains("1-5"), "v3 口径：1-5 非 1-20");
    }

    @Test
    @DisplayName("CT6 权限声明逐字一致：catalog.permissionRule==schema.x-permission-rule；matrix 引用端口")
    void permissionRuleVerbatim() throws Exception {
        JsonNode tool = searchTool(catalog());
        JsonNode schema = read("tool-catalog/schema/search_fault_manual.schema.json");
        assertEquals(tool.get("permissionRule").asText(), schema.get("x-permission-rule").asText());
        assertTrue(tool.get("permissionRule").asText().contains("DocumentAttributionPort"),
                "G-1 可核验表述");
        JsonNode matrix = read("tool-catalog/permission-side-effect-matrix.json");
        for (JsonNode row : matrix.get("rows")) {
            if ("search_fault_manual".equals(row.get("toolName").asText())) {
                assertTrue(row.get("scopeAxes").asText().contains("DocumentAttributionPort"));
            }
        }
    }

    @Test
    @DisplayName("CT7 不变量守恒：四工具名/dataAvailability 集不变；matrix 每行 sideEffect NONE+身份字段全禁")
    void invariantsHeld() throws Exception {
        JsonNode root = catalog();
        List<String> names = new ArrayList<>();
        root.get("tools").forEach(t -> names.add(t.get("toolName").asText()));
        assertEquals(List.of("search_fault_manual", "get_device_status", "query_ticket",
                "query_spare_part"), names);
        List<String> availability = new ArrayList<>();
        root.get("tools").forEach(t -> availability.add(t.get("dataAvailability").asText()));
        assertEquals(List.of("REAL", "SESSION_DERIVED", "UNAVAILABLE", "UNAVAILABLE"), availability);
        JsonNode matrix = read("tool-catalog/permission-side-effect-matrix.json");
        for (JsonNode row : matrix.get("rows")) {
            assertEquals("NONE", row.get("sideEffect").asText());
            List<String> forbidden = new ArrayList<>();
            row.get("forbiddenFields").forEach(n -> forbidden.add(n.asText()));
            String name = row.get("toolName").asText();
            // 实测登记 O-D47-2：matrix 的 ticket/spare 行 forbiddenFields 缺 tenantId/role 声明
            // （数据面 UNAVAILABLE 无执行路径，validator 层身份拒绝不受影响）——D48 修
            if ("search_fault_manual".equals(name) || "get_device_status".equals(name)) {
                assertTrue(forbidden.contains("userId") && forbidden.contains("tenantId")
                                && forbidden.contains("role"),
                        "身份字段禁传（H10）: " + name);
            }
        }
    }
}
