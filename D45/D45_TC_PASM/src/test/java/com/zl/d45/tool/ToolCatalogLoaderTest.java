package com.zl.d45.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 契约加载与目录构造期校验（任务书 §8.1 T-C 组 / KP7 / KP10 / G-3）。
 *
 * <p>断言面：4 工具齐载、schema↔allowedFields 双向等集、逐件 SHA256、
 * R3/DB_WRITE/超时越界/写语义字段 四类篡改构造=拒载（TOOL_CATALOG_REJECTED）。</p>
 */
class ToolCatalogLoaderTest {

    private static final ObjectMapper OM = new ObjectMapper();

    private static ToolCatalog loaded() {
        return new ToolCatalog(new ToolCatalogLoader().load());
    }

    @Test
    @DisplayName("目录加载：4 工具齐载，名称集与契约一致")
    void loadsAllFourTools() {
        ToolCatalog catalog = loaded();
        assertEquals(Set.of("search_fault_manual", "get_device_status", "query_ticket", "query_spare_part"),
                catalog.names());
        assertEquals(4, catalog.list().size());
        assertFalse(catalog.catalogVersion().isBlank());
    }

    @Test
    @DisplayName("逐件摘要：catalog + 4 schema 均产出 64 位十六进制 SHA256")
    void sha256PresentPerArtifact() {
        ToolCatalog catalog = loaded();
        assertTrue(catalog.catalogSha256().matches("[0-9a-f]{64}"));
        for (String name : catalog.names()) {
            assertNotNull(catalog.schemaOf(name), name);
            assertTrue(catalog.schemaSha256(name).matches("[0-9a-f]{64}"), name);
        }
    }

    @Test
    @DisplayName("双向等集：allowedFields == schema.properties 键集，required 对齐（G-3）")
    void allowedFieldsMirrorSchemaProperties() {
        ToolCatalog catalog = loaded();
        for (ToolDefinitionSpec spec : catalog.list()) {
            var props = catalog.schemaOf(spec.toolName()).path("properties");
            Set<String> schemaKeys = new java.util.HashSet<>();
            props.fieldNames().forEachRemaining(schemaKeys::add);
            assertEquals(schemaKeys, Set.copyOf(spec.allowedFields()), spec.toolName());
            Set<String> schemaRequired = new java.util.HashSet<>();
            props = catalog.schemaOf(spec.toolName()).path("required");
            props.forEach(n -> schemaRequired.add(n.asText()));
            assertEquals(schemaRequired, Set.copyOf(spec.requiredFields()), spec.toolName());
        }
    }

    @Test
    @DisplayName("结构保证：目录零 R3/DB_WRITE 条目（KP7 注册期收口）")
    void noWriteRiskEntries() {
        ToolCatalog catalog = loaded();
        assertTrue(catalog.byRisk(ToolRiskLevel.R3_WRITE_FORBIDDEN).isEmpty());
        for (ToolDefinitionSpec spec : catalog.list()) {
            assertNotEquals(ToolSideEffect.DB_WRITE, spec.sideEffect(), spec.toolName());
        }
    }

    @Test
    @DisplayName("篡改拒载：超时越界（20000ms）→ TOOL_CATALOG_REJECTED")
    void rejectsOutOfBudgetTimeout() {
        var loaded = new ToolCatalogLoader().load();
        ObjectNode root = ((ObjectNode) loaded.root()).deepCopy();
        ((ObjectNode) root.withArray("tools").get(0)).put("timeoutMillis", 20000);
        var ex = assertThrows(IllegalStateException.class, () -> new ToolCatalog(
                new ToolCatalogLoader.LoadedCatalog(root, loaded.matrix(), loaded.schemas(),
                        loaded.schemaSha256(), loaded.catalogSha256())));
        assertTrue(ex.getMessage().startsWith("TOOL_CATALOG_REJECTED"));
    }

    @Test
    @DisplayName("篡改拒载：R3 风险条目 → TOOL_CATALOG_REJECTED（运行期不可达的结构证明）")
    void rejectsR3Entry() {
        var loaded = new ToolCatalogLoader().load();
        ObjectNode root = ((ObjectNode) loaded.root()).deepCopy();
        ((ObjectNode) root.withArray("tools").get(0)).put("riskLevel", "R3_WRITE_FORBIDDEN");
        var ex = assertThrows(IllegalStateException.class, () -> new ToolCatalog(
                new ToolCatalogLoader.LoadedCatalog(root, loaded.matrix(), loaded.schemas(),
                        loaded.schemaSha256(), loaded.catalogSha256())));
        assertTrue(ex.getMessage().contains("R3/DB_WRITE 工具禁止注册"));
    }

    @Test
    @DisplayName("篡改拒载：写语义字段漏入白名单（catalog+schema 同步注入 action）→ 拒载")
    void rejectsWriteSemanticFieldLeak() {
        var loaded = new ToolCatalogLoader().load();
        ObjectNode root = ((ObjectNode) loaded.root()).deepCopy();
        ObjectNode first = (ObjectNode) root.withArray("tools").get(0);
        String toolName = first.path("toolName").asText();
        ((ArrayNode) first.withArray("allowedFields")).add("action");
        ObjectNode schema = ((ObjectNode) loaded.schemas().get(toolName)).deepCopy();
        schema.withObject("/properties").putObject("action").put("type", "string");
        var schemas = new java.util.LinkedHashMap<String, com.fasterxml.jackson.databind.JsonNode>(loaded.schemas());
        schemas.put(toolName, schema);
        var ex = assertThrows(IllegalStateException.class, () -> new ToolCatalog(
                new ToolCatalogLoader.LoadedCatalog(root, loaded.matrix(), schemas,
                        loaded.schemaSha256(), loaded.catalogSha256())));
        assertTrue(ex.getMessage().contains("写语义字段漏入白名单"));
    }

    @Test
    @DisplayName("description 漂移拒载：catalog 与 schema 描述不一致 → 拒载（KP10）")
    void rejectsDescriptionDrift() {
        var loaded = new ToolCatalogLoader().load();
        ObjectNode root = ((ObjectNode) loaded.root()).deepCopy();
        ObjectNode first = (ObjectNode) root.withArray("tools").get(0);
        first.put("description", first.path("description").asText() + "X");
        var ex = assertThrows(IllegalStateException.class, () -> new ToolCatalog(
                new ToolCatalogLoader.LoadedCatalog(root, loaded.matrix(), loaded.schemas(),
                        loaded.schemaSha256(), loaded.catalogSha256())));
        assertTrue(ex.getMessage().contains("description 与 schema 不一致"));
    }
}
