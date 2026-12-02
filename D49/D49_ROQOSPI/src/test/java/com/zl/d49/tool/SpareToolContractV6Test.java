package com.zl.d49.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d49.tool.adapter.DisabledSparePartQueryAdapter;
import com.zl.d49.tool.adapter.TableOrDocSourcedSparePartAdapter;
import com.zl.d49.tool.port.SparePartStockPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.annotation.Tool;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-P26 契约 v6 四方锁（D-07/D-10：@Tool 注解、catalog、schema、matrix 逐字一致；
 * CT 断言对象=D48 四方测试范式在备件轮的延伸）。
 *
 * <p>并锁 v6 结构事实：6 工具、matrix v5 行 6/testCases 26（T-P19…T-P26 净增 8）、
 * evidenceAnchor 现算值（备件 1 处/库存 0 处——手抄失准第 2 次复发的制度化防再犯）、
 * 双面 possibleReasonCodes 恒不含 TOOL_DENIED_ROLE（D-04 不加 requireAdmin 的
 * 声明面固化）。</p>
 */
class SpareToolContractV6Test {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode resource(String path) throws Exception {
        try (InputStream in = SpareToolContractV6Test.class.getResourceAsStream(path)) {
            assertThat(in).as("classpath 资源存在: %s", path).isNotNull();
            return MAPPER.readTree(in);
        }
    }

    @Test
    @DisplayName("catalog v6：6 工具且第 6 枚=get_spare_part_stock（净新增，禁替旧）")
    void catalogV6HasSixToolsIncludingStockPort() throws Exception {
        JsonNode catalog = resource("/tool-catalog/tool-catalog.json");
        assertThat(catalog.path("catalogVersion").asText()).isEqualTo("v6");
        JsonNode tools = catalog.path("tools");
        assertThat(tools).hasSize(6);
        List<String> names = new ArrayList<>();
        tools.forEach(n -> names.add(n.path("toolName").asText()));
        assertThat(names).containsExactly("search_fault_manual", "get_device_status",
                "query_ticket", "get_ticket_detail", "query_spare_part",
                "get_spare_part_stock");
        // SparePartStockPort 已进注册面
        assertThat(SparePartStockPort.class.isInterface()).isTrue();
    }

    @Test
    @DisplayName("matrix v5：rows=6、testCases=26 且含 T-P19…T-P26 净增 8 条")
    void matrixV5RowsAndTestCases() throws Exception {
        JsonNode matrix = resource("/tool-catalog/permission-side-effect-matrix.json");
        assertThat(matrix.path("matrixVersion").asText()).isEqualTo("v5");
        assertThat(matrix.path("rows")).hasSize(6);
        List<String> ids = new ArrayList<>();
        matrix.path("testCases").forEach(n -> ids.add(n.path("id").asText()));
        assertThat(ids).hasSize(26);
        for (int i = 19; i <= 26; i++) {
            assertThat(ids).as("备件负向用例 T-P%d 在册", i).contains("T-P" + i);
        }
    }

    @Test
    @DisplayName("四方逐字（query 面）：catalog ≡ schema ≡ 新适配器 @Tool ≡ Disabled @Tool")
    void querySideDescriptionsVerbatimAcrossFourParties() throws Exception {
        String catalogDesc = toolNode(resource("/tool-catalog/tool-catalog.json"),
                "query_spare_part").path("description").asText();
        String schemaDesc = resource("/tool-catalog/schema/query_spare_part.schema.json")
                .path("description").asText();
        String newAdapterDesc = TableOrDocSourcedSparePartAdapter.class
                .getMethod("querySparePartTool", String.class, String.class, String.class)
                .getAnnotation(Tool.class).description();
        String disabledDesc = DisabledSparePartQueryAdapter.class
                .getMethod("querySparePartTool", String.class, String.class, String.class)
                .getAnnotation(Tool.class).description();
        assertThat(schemaDesc).isEqualTo(catalogDesc);
        assertThat(newAdapterDesc).isEqualTo(catalogDesc);
        assertThat(disabledDesc).isEqualTo(catalogDesc); // D-07 降档同步（旧恒 UNAVAILABLE 文案=红）
    }

    @Test
    @DisplayName("三方逐字（stock 面）：catalog ≡ schema ≡ @Tool（净新增枚无 Disabled 对照）")
    void stockSideDescriptionsVerbatimAcrossThreeParties() throws Exception {
        String catalogDesc = toolNode(resource("/tool-catalog/tool-catalog.json"),
                "get_spare_part_stock").path("description").asText();
        String schemaDesc = resource("/tool-catalog/schema/get_spare_part_stock.schema.json")
                .path("description").asText();
        String adapterDesc = TableOrDocSourcedSparePartAdapter.class
                .getMethod("getSparePartStockTool", String.class)
                .getAnnotation(Tool.class).description();
        assertThat(schemaDesc).isEqualTo(catalogDesc);
        assertThat(adapterDesc).isEqualTo(catalogDesc);
    }

    @Test
    @DisplayName("D-04 声明面固化：两备件条目 possibleReasonCodes 恒不含 TOOL_DENIED_ROLE")
    void spareEntriesNeverDeclareDeniedRole() throws Exception {
        JsonNode catalog = resource("/tool-catalog/tool-catalog.json");
        for (String tool : List.of("query_spare_part", "get_spare_part_stock")) {
            List<String> codes = new ArrayList<>();
            toolNode(catalog, tool).path("possibleReasonCodes").forEach(n -> codes.add(n.asText()));
            assertThat(codes).as("%s 不加 requireAdmin", tool).doesNotContain("TOOL_DENIED_ROLE");
            assertThat(codes).contains("TOOL_DENIED_SCOPE", "TOOL_DATA_UNAVAILABLE",
                    "TOOL_EMPTY", "TOOL_OK");
        }
    }

    @Test
    @DisplayName("evidenceAnchor 现算锁：备件 1 处/库存 0 处（F06 实测；手抄旧值「2 处」=红）")
    void evidenceAnchorMatchesLiveCount() throws Exception {
        JsonNode catalog = resource("/tool-catalog/tool-catalog.json");
        String anchor = toolNode(catalog, "query_spare_part").path("evidenceAnchor").asText();
        assertThat(anchor).contains("备件 1 处").contains("库存 0 处")
                .doesNotContain("备件 2 处"); // catalog 锚点手抄失准第 2 次复发的防再犯闸
        String matrixAnchor = matrixRow("query_spare_part").path("evidenceAnchor").asText();
        assertThat(matrixAnchor).contains("备件 1 处").contains("库存 0 处");
    }

    @Test
    @DisplayName("oneOfGroups ≡ schema.oneOf（query 面 XOR；stock 面 required 单键）")
    void oneOfGroupsEquivalentToSchemaOneOf() throws Exception {
        JsonNode catalog = resource("/tool-catalog/tool-catalog.json");
        JsonNode entry = toolNode(catalog, "query_spare_part");
        List<String> groups = new ArrayList<>();
        entry.path("oneOfGroups").get(0).forEach(n -> groups.add(n.asText())); // 单组展开
        JsonNode schema = resource("/tool-catalog/schema/query_spare_part.schema.json");
        List<String> schemaOneOf = new ArrayList<>();
        schema.path("oneOf").forEach(o -> schemaOneOf.add(o.path("required").get(0).asText()));
        assertThat(groups).containsExactlyElementsOf(schemaOneOf);
        assertThat(entry.path("requiredFields")).isEmpty();
        // 行为臂：XOR 缺任一→ARGS_INVALID（validator 真链）
    }

    @Test
    @DisplayName("行为臂：两可参皆缺/双参齐给均 ARGS_INVALID；matrix 行为与校验一致")
    void oneOfBehaviourViaValidator() {
        var kit = SpareTestKit.emptyHarness(java.nio.file.Path.of(
                System.getProperty("java.io.tmpdir"), "d49-ct-" + System.nanoTime()));
        SpareTestKit.signInAs("u1");
        assertThat(kit.service().invoke(new ToolInvocationRequest(
                "query_spare_part", "v6", java.util.Map.of(), false)).reasonCode())
                .isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);
        assertThat(kit.service().invoke(new ToolInvocationRequest("query_spare_part", "v6",
                java.util.Map.of("deviceModel", "CNC-850", "partKeyword", "轴承"), false))
                .reasonCode()).isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID); // 恰一命中（§6.2 XOR）
        assertThat(kit.service().invoke(new ToolInvocationRequest("query_spare_part", "v6",
                java.util.Map.of("deviceModel", "CNC-850"), false))
                .status()).isNotEqualTo(ToolStatus.ARGS_INVALID); // 单参命中合法（表在 0 行=EMPTY）
        SpareTestKit.signOut();
    }

    private static JsonNode toolNode(JsonNode catalog, String name) {
        for (JsonNode t : catalog.path("tools")) {
            if (name.equals(t.path("toolName").asText())) {
                return t;
            }
        }
        throw new AssertionError("catalog 缺条目 " + name);
    }

    private static JsonNode matrixRow(String name) throws Exception {
        for (JsonNode r : resource("/tool-catalog/permission-side-effect-matrix.json")
                .path("rows")) {
            if (name.equals(r.path("toolName").asText())) {
                return r;
            }
        }
        throw new AssertionError("matrix 缺行 " + name);
    }
}
