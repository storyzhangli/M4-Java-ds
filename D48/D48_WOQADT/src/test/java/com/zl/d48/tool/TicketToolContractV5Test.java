package com.zl.d48.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 契约 v5 面（G-4）：三方版本锁、description 四方逐字（catalog/schema/@Tool/装配）、
 * 三条构造期不变量的"篡改必拒载"实证（CT-4~6——不变量不是注释而是闸）。
 *
 * <p>不依赖 Spring 上下文：ToolCatalog 直接 new，LoadedCatalog record 支持注入
 * 篡改副本。</p>
 */
class TicketToolContractV5Test {

    private final ObjectMapper mapper = new ObjectMapper();

    private ToolCatalogLoader.LoadedCatalog real() {
        return new ToolCatalogLoader().load();
    }

    private ToolCatalog construct(ToolCatalogLoader.LoadedCatalog loaded) {
        return new ToolCatalog(loaded);
    }

    private ObjectNode deepCopy(JsonNode node) {
        try {
            return (ObjectNode) mapper.readTree(node.toString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private ToolCatalogLoader.LoadedCatalog withRoot(ToolCatalogLoader.LoadedCatalog base,
                                                     JsonNode tamperedRoot) {
        return new ToolCatalogLoader.LoadedCatalog(tamperedRoot, base.matrix(), base.schemas(),
                base.schemaSha256(), base.catalogSha256());
    }

    private ToolCatalogLoader.LoadedCatalog withSchema(ToolCatalogLoader.LoadedCatalog base,
                                                       String toolName, JsonNode tamperedSchema) {
        Map<String, JsonNode> schemas = new java.util.LinkedHashMap<>(base.schemas());
        schemas.put(toolName, tamperedSchema);
        return new ToolCatalogLoader.LoadedCatalog(base.root(), base.matrix(), schemas,
                base.schemaSha256(), base.catalogSha256());
    }

    private ToolCatalogLoader.LoadedCatalog withMatrix(ToolCatalogLoader.LoadedCatalog base,
                                                       JsonNode tamperedMatrix) {
        return new ToolCatalogLoader.LoadedCatalog(base.root(), tamperedMatrix, base.schemas(),
                base.schemaSha256(), base.catalogSha256());
    }

    @Test
    @DisplayName("CT-1 版本三方同步：catalog v5 == matrix.catalogVersion == 5 工具 + module 修正（F19）")
    void versionTripleSyncAndModuleFix() {
        ToolCatalog catalog = construct(real());
        JsonNode root = real().root();

        assertThat(root.path("catalogVersion").asText()).isEqualTo("v5");
        assertThat(root.path("module").asText()).isEqualTo("D48/D48_WOQADT");
        assertThat(root.path("module").asText()).doesNotContain("ROFKRT"); // 骨架残留错字已清
        assertThat(real().matrix().path("catalogVersion").asText()).isEqualTo("v5");
        assertThat(catalog.list()).hasSize(5);
        assertThat(catalog.list()).extracting(ToolDefinitionSpec::toolName)
                .containsExactlyInAnyOrder("search_fault_manual", "get_device_status",
                        "query_ticket", "get_ticket_detail", "query_spare_part");
    }

    @Test
    @DisplayName("CT-2 工单两工具 dataAvailability=SESSION_DERIVED；detail 无 DENIED_ROLE（无 admin 门）")
    void availabilityAndRoleCodeLock() {
        ToolCatalog catalog = construct(real());
        ToolDefinitionSpec query = catalog.get("query_ticket");
        ToolDefinitionSpec detail = catalog.get("get_ticket_detail");

        assertThat(query.possibleReasonCodes()).contains(ToolReasonCode.TOOL_DENIED_ROLE);
        assertThat(detail.possibleReasonCodes()).doesNotContain(ToolReasonCode.TOOL_DENIED_ROLE);
        assertThat(detail.allowedFields()).containsExactly("ticketRef");
        assertThat(detail.requiredFields()).containsExactly("ticketRef");
    }

    @Test
    @DisplayName("CT-3 description 四方逐字：catalog == schema == @Tool 注解（工单两枚）")
    void descriptionFourWayVerbatim() throws Exception {
        JsonNode root = real().root();
        Map<String, JsonNode> schemas = real().schemas();
        Class<?> adapterClass = com.zl.d48.tool.adapter.SessionDerivedTicketAdapter.class;

        for (String toolName : List.of("query_ticket", "get_ticket_detail")) {
            String fromCatalog = findTool(root, toolName).path("description").asText();
            String fromSchema = schemas.get(toolName).path("description").asText();
            String fromAnnotation = toolAnnotation(adapterClass, toolName).description();

            assertThat(fromSchema).as(toolName + " catalog↔schema 漂移")
                    .isEqualTo(fromCatalog);
            assertThat(fromAnnotation).as(toolName + " catalog↔@Tool 漂移")
                    .isEqualTo(fromCatalog);
            assertThat(fromCatalog.length()).as(toolName + " description ≤200 字").isLessThanOrEqualTo(200);
        }
    }

    @Test
    @DisplayName("CT-4 不变量①实证：注入重复 reasonCode 的篡改目录 → 拒载")
    void duplicateReasonCodeRejected() {
        ToolCatalogLoader.LoadedCatalog base = real();
        ObjectNode root = deepCopy(base.root());
        JsonNode queryTicket = findTool(root, "query_ticket");
        ((ObjectNode) queryTicket).putArray("possibleReasonCodes")
                .add("TOOL_OK").add("TOOL_EMPTY").add("TOOL_EMPTY"); // 重复注入

        assertThatThrownBy(() -> construct(withRoot(base, root)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TOOL_CATALOG_REJECTED")
                .hasMessageContaining("possibleReasonCodes 含重复码");
    }

    @Test
    @DisplayName("CT-5 不变量②实证：matrix 行 forbiddenFields 加入 allowed 字段 → 拒载")
    void forbiddenAllowedIntersectionRejected() {
        ToolCatalogLoader.LoadedCatalog base = real();
        ObjectNode matrix = deepCopy(base.matrix());
        for (JsonNode row : matrix.path("rows")) {
            if ("get_ticket_detail".equals(row.path("toolName").asText())) {
                ((ObjectNode) row).putArray("forbiddenFields").add("ticketRef"); // 相交注入
            }
        }

        assertThatThrownBy(() -> construct(withMatrix(base, matrix)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("allowedFields 与 matrix forbiddenFields 相交");
    }

    @Test
    @DisplayName("CT-6 不变量③实证：删 schema.oneOf（oneOfGroups 漂移）→ 拒载；同步删两侧 → 放行")
    void oneOfDriftRejectedAndConsistentPasses() {
        ToolCatalogLoader.LoadedCatalog base = real();

        // 漂移臂：catalog 留 oneOfGroups，schema 删 oneOf → 惰性键失真必熔断
        ObjectNode drifted = deepCopy(base.schemas().get("query_ticket"));
        drifted.remove("oneOf");
        assertThatThrownBy(() -> construct(withSchema(base, "query_ticket", drifted)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("oneOfGroups");

        // 一致臂：两侧同时删除 → 合法（无 XOR 声明）
        ObjectNode rootNoGroup = deepCopy(base.root());
        for (JsonNode tool : rootNoGroup.path("tools")) {
            if ("query_ticket".equals(tool.path("toolName").asText())) {
                ((ObjectNode) tool).remove("oneOfGroups");
            }
        }
        ObjectNode schemaNoOneOf = deepCopy(base.schemas().get("query_ticket"));
        schemaNoOneOf.remove("oneOf");
        ToolCatalogLoader.LoadedCatalog consistent = withRoot(
                withSchema(base, "query_ticket", schemaNoOneOf), rootNoGroup);
        assertThat(construct(consistent).get("query_ticket")).isNotNull();
    }

    @Test
    @DisplayName("CT-7 现状闭合：5 工具码表 n==uniq、工单类 matrix 身份禁传集齐、matrix 18 例/8 未完成")
    void currentContractClosed() {
        ToolCatalog catalog = construct(real());
        JsonNode matrix = real().matrix();

        for (ToolDefinitionSpec spec : catalog.list()) {
            Set<ToolReasonCode> uniq = new HashSet<>(spec.possibleReasonCodes());
            assertThat(uniq).as(spec.toolName() + " 码表重复")
                    .hasSize(spec.possibleReasonCodes().size());
        }
        List<String> identity = List.of("userId", "tenantId", "deptId", "role", "sessionId");
        for (String toolName : List.of("query_ticket", "get_ticket_detail", "query_spare_part")) {
            JsonNode row = findMatrixRow(matrix, toolName);
            Set<String> forbidden = new HashSet<>();
            row.path("forbiddenFields").forEach(n -> forbidden.add(n.asText()));
            assertThat(forbidden).as(toolName + " 身份禁传缺项").containsAll(identity);
        }
        assertThat(matrix.path("testCases")).hasSize(18);
        assertThat(matrix.path("notImplemented")).hasSize(8);
        assertThat(matrix.path("columnOrder")).hasSize(20);
    }

    @Test
    @DisplayName("CT-8 写语义零漏入 + 三工具 SESSION_DERIVED + schemaRef 全部真实可加载")
    void writeSemanticsAndAvailability() {
        ToolCatalog catalog = construct(real());

        for (ToolDefinitionSpec spec : catalog.list()) {
            for (String field : spec.allowedFields()) {
                String lower = field.toLowerCase();
                assertThat(lower)
                        .as(spec.toolName() + "." + field + " 写语义漏入")
                        .doesNotContain("create").doesNotContain("close")
                        .doesNotContain("update").doesNotContain("delete")
                        .doesNotContain("action").doesNotContain("command");
            }
        }
        assertThat(catalog.list()).filteredOn(s ->
                        "SESSION_DERIVED".equals(s.dataAvailability()))
                .extracting(ToolDefinitionSpec::toolName)
                .containsExactlyInAnyOrder("get_device_status", "query_ticket", "get_ticket_detail");
        assertThat(catalog.list()).allSatisfy(s ->
                assertThat(real().schemas()).containsKey(s.toolName()));
    }

    // ==================== helpers ====================

    private static JsonNode findTool(JsonNode root, String toolName) {
        for (JsonNode tool : root.path("tools")) {
            if (toolName.equals(tool.path("toolName").asText())) {
                return tool;
            }
        }
        throw new AssertionError("catalog 缺工具: " + toolName);
    }

    private static JsonNode findMatrixRow(JsonNode matrix, String toolName) {
        for (JsonNode row : matrix.path("rows")) {
            if (toolName.equals(row.path("toolName").asText())) {
                return row;
            }
        }
        throw new AssertionError("matrix 缺行: " + toolName);
    }

    private static org.springframework.ai.tool.annotation.Tool toolAnnotation(
            Class<?> clazz, String toolName) throws Exception {
        for (Method m : clazz.getDeclaredMethods()) {
            org.springframework.ai.tool.annotation.Tool tool =
                    m.getAnnotation(org.springframework.ai.tool.annotation.Tool.class);
            if (tool != null && toolName.equals(tool.name())) {
                return tool;
            }
        }
        throw new AssertionError("@Tool 注解缺失: " + toolName);
    }
}
