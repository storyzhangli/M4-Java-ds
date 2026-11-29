package com.zl.d46.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d46.equipment.EquipmentInformationExtractor;
import com.zl.d46.tool.adapter.SessionDerivedEquipmentAdapter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 契约闭合（D46 §8.1 DeviceToolContractV2 + G-3/G-6）：
 * catalog v2 ↔ schema ↔ @Tool/@ToolParam ↔ matrix 四方一致，
 * ToolCatalog 构造期不变量负例，以及 **MethodToolCallbackProvider 离线实例化实证**
 * （A1 pin 生效的直接证据，G-6 第二条件——D45 面因 4.31.1 混配必抛
 * NoClassDefFoundError，见证据 I-02 新旧对照）。
 */
class DeviceToolContractV2Test {

    private static final String TOOL = "get_device_status";

    private final ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode rawCatalog() throws Exception {
        try (InputStream in = getClass().getClassLoader()
                .getResourceAsStream("tool-catalog/tool-catalog.json")) {
            assertNotNull(in);
            return mapper.readTree(in);
        }
    }

    @Test
    @DisplayName("CV1 catalog v2：顶层版本=v2、模块码 RODQT、条目 SESSION_DERIVED 且码集含 UPSTREAM/TIMEOUT（9 码）")
    void catalogV2Fields() throws Exception {
        JsonNode root = rawCatalog();
        assertEquals("v2", root.path("catalogVersion").asText());
        assertEquals("D46/D46_RODQT", root.path("module").asText());
        JsonNode g = null;
        for (JsonNode t : root.path("tools")) {
            if (TOOL.equals(t.path("toolName").asText())) {
                g = t;
            }
        }
        assertNotNull(g);
        assertEquals("SESSION_DERIVED", g.path("dataAvailability").asText());
        List<String> codes = new ArrayList<>();
        g.path("possibleReasonCodes").forEach(n -> codes.add(n.asText()));
        assertEquals(9, codes.size(), "D-14：TIMEOUT+UPSTREAM 补齐后共 9 码");
        assertTrue(codes.contains("TOOL_UPSTREAM_ERROR"));
        assertTrue(codes.contains("TOOL_TIMEOUT"));
    }

    @Test
    @DisplayName("CV2 schema 面：属性集不变（3 字段）+ x-data-availability=SESSION_DERIVED + description 与目录同文")
    void schemaV2MatchesCatalog() {
        JsonNode schema = catalog.schemaOf(TOOL);
        List<String> props = new ArrayList<>();
        schema.path("properties").fieldNames().forEachRemaining(props::add);
        assertEquals(List.of("deviceId", "deviceModel", "faultCode"), props, "属性集禁变（§7.1）");
        assertEquals("SESSION_DERIVED", schema.path("x-data-availability").asText());
        assertEquals(catalog.get(TOOL).description(), schema.path("description").asText(),
                "invariant L133：description 与 schema 一致");
        assertEquals("NONE", schema.path("x-side-effect").asText());
        assertEquals(3000, schema.path("x-timeout-millis").asInt());
    }

    @Test
    @DisplayName("CV3 matrix v2 同步：顶层 catalogVersion=v2、行 dataAvailability/codes 与目录一致、20 列")
    void matrixSyncedToV2() {
        JsonNode matrix = catalog.matrixNode();
        assertEquals("v2", matrix.path("catalogVersion").asText(), "KP8 矩阵同步");
        JsonNode row = null;
        for (JsonNode r : matrix.path("rows")) {
            if (TOOL.equals(r.path("toolName").asText())) {
                row = r;
            }
        }
        assertNotNull(row);
        assertEquals("SESSION_DERIVED", row.path("dataAvailability").asText());
        List<String> codes = new ArrayList<>();
        row.path("allowedResultCodes").forEach(n -> codes.add(n.asText()));
        assertEquals(9, codes.size());
        assertTrue(codes.contains("TOOL_UPSTREAM_ERROR"));
        assertEquals(20, matrix.path("columnOrder").size());
        assertEquals(4, matrix.path("rows").size());
        assertEquals(10, matrix.path("testCases").size());
        assertEquals(6, matrix.path("notImplemented").size());
    }

    @Test
    @DisplayName("CV4 注解面：@Tool description 与目录/schema 字节同文；三枚 @ToolParam 描述与 schema 属性描述同文")
    void annotationsMatchContract() throws Exception {
        Method m = SessionDerivedEquipmentAdapter.class
                .getDeclaredMethod("lookupEquipmentStatusTool", String.class, String.class, String.class);
        Tool tool = m.getAnnotation(Tool.class);
        assertNotNull(tool);
        assertEquals("get_device_status", tool.name());
        assertEquals(catalog.get(TOOL).description(), tool.description(),
                "三方同文（D45 教训：description 漂移即拒载）");
        assertTrue(tool.description().length() <= 200);
        Parameter[] ps = m.getParameters();
        JsonNode props = catalog.schemaOf(TOOL).path("properties");
        for (Parameter p : ps) {
            ToolParam tp = p.getAnnotation(ToolParam.class);
            assertNotNull(tp);
            assertFalse(tp.required());
            assertEquals(props.path(p.getName()).path("description").asText(), tp.description(),
                    p.getName() + ": 参数描述与 schema 同文");
        }
    }

    @Test
    @DisplayName("CV5 构造期不变量负例：版本不一致/描述超 200/白名单≠属性集 → TOOL_CATALOG_REJECTED")
    void catalogInvariantsReject() throws Exception {
        ToolCatalogLoader.LoadedCatalog loaded = new ToolCatalogLoader().load();

        JsonNode bad1 = loaded.root().deepCopy();
        bad1.path("tools").forEach(t -> {
            if (TOOL.equals(t.path("toolName").asText())) {
                ((com.fasterxml.jackson.databind.node.ObjectNode) t).put("catalogVersion", "v9");
            }
        });
        var ex1 = assertThrows(IllegalStateException.class, () -> new ToolCatalog(
                new ToolCatalogLoader.LoadedCatalog(bad1, loaded.matrix(), loaded.schemas(),
                        loaded.schemaSha256(), loaded.catalogSha256())));
        assertTrue(ex1.getMessage().startsWith("TOOL_CATALOG_REJECTED"));

        JsonNode bad2 = loaded.root().deepCopy();
        bad2.path("tools").forEach(t -> {
            if (TOOL.equals(t.path("toolName").asText())) {
                ((com.fasterxml.jackson.databind.node.ObjectNode) t).put("description", "很".repeat(201));
            }
        });
        var ex2 = assertThrows(IllegalStateException.class, () -> new ToolCatalog(
                new ToolCatalogLoader.LoadedCatalog(bad2, loaded.matrix(), loaded.schemas(),
                        loaded.schemaSha256(), loaded.catalogSha256())));
        assertTrue(ex2.getMessage().contains("200"));

        JsonNode bad3 = loaded.root().deepCopy();
        bad3.path("tools").forEach(t -> {
            if (TOOL.equals(t.path("toolName").asText())) {
                ((com.fasterxml.jackson.databind.node.ObjectNode) t).withArray("allowedFields").add("ip");
            }
        });
        assertThrows(IllegalStateException.class, () -> new ToolCatalog(
                new ToolCatalogLoader.LoadedCatalog(bad3, loaded.matrix(), loaded.schemas(),
                        loaded.schemaSha256(), loaded.catalogSha256())));
    }

    @Test
    @DisplayName("CV6（G-6）victools pin 生效：MethodToolCallbackProvider 离线实例化并产出含 deviceId 的 inputSchema")
    void methodToolCallbackProviderWorksOffline() {
        var adapter = new SessionDerivedEquipmentAdapter(
                (actor, sid) -> new com.zl.d46.tool.port.model.EquipmentFactSource(
                        "s1", actor, List.of()),
                new EquipmentInformationExtractor());
        ToolCallback[] callbacks = MethodToolCallbackProvider.builder()
                .toolObjects(adapter)
                .build()
                .getToolCallbacks();
        assertEquals(1, callbacks.length, "本类唯一 @Tool 方法");
        var def = callbacks[0].getToolDefinition();
        assertEquals("get_device_status", def.name());
        assertTrue(def.inputSchema().contains("deviceId"), "反射式 schema 生成可用（pin 前必 NoClassDefFoundError）");
        assertTrue(def.inputSchema().contains("faultCode"));
        assertTrue(def.description().contains("SESSION_DERIVED"), "工具描述内嵌 v2 来源语义（三方同文生效）");
    }
}
