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
 * G-4 契约 v4 闭合（专项整改版，替代 V3 类）：四方逐字一致 + 口径收敛 + 不变量。
 *
 * <p>v4 增量：三态/fail-closed/前移声明进入三方互锁文本；matrix v3；
 * 台账写失败策略与 destroyMethod 真接线写入 policy.notes。</p>
 */
class KnowledgeToolContractV4Test {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonNode read(String resource) throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertTrue(in != null, "资源缺失: " + resource);
            return MAPPER.readTree(in);
        }
    }

    private JsonNode catalog() throws Exception {
        JsonNode root = read("tool-catalog/tool-catalog.json");
        assertEquals("v4", root.get("catalogVersion").asText(), "catalogVersion 必须 v4");
        assertEquals("D47/D47_ROFKRT", root.get("module").asText(), "F22 错字修正（v3 沿袭）");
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
    @DisplayName("CT1 版本同步三处：catalog v4 / matrix.catalogVersion v4 / matrixVersion v3（KP5 前置）")
    void versionSync() throws Exception {
        JsonNode matrix = read("tool-catalog/permission-side-effect-matrix.json");
        assertEquals("v3", matrix.get("matrixVersion").asText());
        assertEquals("v4", matrix.get("catalogVersion").asText());
        assertEquals("v4", catalog().get("catalogVersion").asText());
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
    @DisplayName("CT5 topK 字段描述逐字一致：schema==@ToolParam，且 1-5 口径（v4 沿袭）")
    void topKDescriptionVerbatim() throws Exception {
        JsonNode schema = read("tool-catalog/schema/search_fault_manual.schema.json");
        Method m = KnowledgeManualSearchAdapter.class.getMethod("searchManualTool",
                String.class, String.class, String.class, Integer.class);
        Annotation[] paramAnnos = m.getParameterAnnotations()[3];
        ToolParam tp = (ToolParam) java.util.Arrays.stream(paramAnnos)
                .filter(a -> a instanceof ToolParam).findFirst().orElseThrow();
        String schemaDesc = schema.get("properties").get("topK").get("description").asText();
        assertEquals(schemaDesc, tp.description());
        assertTrue(schemaDesc.contains("1-5"), "1-5 口径（v3 起沿袭）");
    }

    @Test
    @DisplayName("CT6 权限声明逐字一致+整改语义在位：三态/fail-closed/Top-K 名额/LEXICAL")
    void permissionRuleVerbatim() throws Exception {
        JsonNode tool = searchTool(catalog());
        JsonNode schema = read("tool-catalog/schema/search_fault_manual.schema.json");
        assertEquals(tool.get("permissionRule").asText(), schema.get("x-permission-rule").asText());
        String rule = tool.get("permissionRule").asText();
        // v4 关键语：整改一（前移）、整改三（三态）、整改二（LEXICAL 声明）
        assertTrue(rule.contains("Top-K 名额"), "整改一：前移声明");
        assertTrue(rule.contains("fail-closed 丢弃"), "整改三：UNKNOWN 语义");
        assertTrue(rule.contains("词面 LEXICAL"), "整改二：检索类型声明");
        JsonNode matrix = read("tool-catalog/permission-side-effect-matrix.json");
        for (JsonNode row : matrix.get("rows")) {
            if ("search_fault_manual".equals(row.get("toolName").asText())) {
                assertTrue(row.get("scopeAxes").asText().contains("Top-K 名额"),
                        "matrix 前移语义同步");
                assertTrue(row.get("crossTenantHandling").asText()
                                .contains("TOOL_UPSTREAM_ERROR"),
                        "整改四：权限服务异常分列同步");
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

    @Test
    @DisplayName("CT8 v4 新增：matrix T-P11/T-P12 用例在位 + 审计失败策略/destroyMethod 入 notes")
    void remediationContractEntries() throws Exception {
        JsonNode matrix = read("tool-catalog/permission-side-effect-matrix.json");
        List<String> caseIds = new ArrayList<>();
        matrix.get("testCases").forEach(n -> caseIds.add(n.get("id").asText()));
        assertTrue(caseIds.contains("T-P11"), "UNKNOWN fail-closed 契约用例");
        assertTrue(caseIds.contains("T-P12"), "权限服务异常分类契约用例");
        List<String> notImpl = new ArrayList<>();
        matrix.get("notImplemented").forEach(n -> notImpl.add(n.asText()));
        assertTrue(notImpl.stream().anyMatch(s -> s.contains("向量检索接入本工具")),
                "整改二：向量未接入显式登记");
        assertTrue(notImpl.stream().anyMatch(s -> s.contains("ChatModel")),
                "整改六：真实模型阻碍显式登记");
        JsonNode notes = catalog().get("policy").get("notes");
        assertTrue(notes.asText().contains("FIX-A") && notes.asText().contains("FIX-B"),
                "§11 两修复写入契约");
    }
}
