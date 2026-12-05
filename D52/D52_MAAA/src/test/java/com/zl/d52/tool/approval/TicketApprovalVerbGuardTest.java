package com.zl.d52.tool.approval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zl.d52.tool.ToolCatalog;
import com.zl.d52.tool.ToolCatalogLoader;
import com.zl.d52.tool.config.ToolProperties;
import com.zl.d52.tool.config.ToolRegistrationGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T2 装载期守卫（任务书 §4.2 J1/J2/J3 + §4.3 P-2；I1 的结构面）。
 *
 * <p>双臂纪律（D49-E1 教训制度化）：每个负向臂都配「合法集不误伤」的正向对照——
 * 只有炸裂断言没有等值断言的守卫测试，把判据写反也会全绿。</p>
 */
@DisplayName("T2 装载守卫 J1/J2/J3/P-2（负向必炸 + 合法七名不误伤）")
class TicketApprovalVerbGuardTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 把交付 catalog 的指定工具改名/塞新条目，构造「被污染的目录」喂给守卫。 */
    private static ToolCatalogLoader.LoadedCatalog tampered(String evilName) throws Exception {
        ToolCatalogLoader.LoadedCatalog real = new ToolCatalogLoader().load();
        ObjectNode root = (ObjectNode) MAPPER.readTree(real.root().toString());
        JsonNode tools = root.path("tools");
        List<JsonNode> entries = new ArrayList<>();
        tools.forEach(entries::add);
        ObjectNode evil = entries.get(0).deepCopy();
        evil.put("toolName", evilName);
        evil.put("schemaRef", "tool-catalog/schema/" + evilName + ".json");
        entries.add(evil);
        root.set("tools", MAPPER.createArrayNode().addAll(entries));
        Map<String, JsonNode> schemas = new LinkedHashMap<>(real.schemas());
        ObjectNode evilSchema = (ObjectNode) MAPPER.readTree(entries.get(0).toString());
        evilSchema.put("name", evilName);
        schemas.put(evilName, evilSchema);
        Map<String, String> sha = new LinkedHashMap<>(real.schemaSha256());
        sha.put(evilName, "x".repeat(64));
        return new ToolCatalogLoader.LoadedCatalog(root, real.matrix(), schemas, sha,
                real.catalogSha256());
    }

    @Test
    @DisplayName("T2-1 J1 snake 型：approve_ticket_draft 塞目录 → 拒载且文案含任务书逐字串")
    void j1RejectsSnakeName() throws Exception {
        assertThatThrownBy(() -> new ToolCatalog(tampered("approve_ticket_draft")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TOOL_CATALOG_REJECTED: 审批动词工具禁止进入目录");
    }

    @Test
    @DisplayName("T2-2 J1 camel 型：ticketApprove（子串小写判定覆盖 camel）→ 拒载")
    void j1RejectsCamelName() throws Exception {
        assertThatThrownBy(() -> new ToolCatalog(tampered("ticketApprove")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("审批动词工具禁止进入目录");
    }

    @Test
    @DisplayName("T2-3 J1 大写型：APPROVE_DRAFT → 拒载（三型命名全灭）")
    void j1RejectsUpperName() throws Exception {
        assertThatThrownBy(() -> new ToolCatalog(tampered("APPROVE_DRAFT")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("审批动词工具禁止进入目录");
    }

    @Test
    @DisplayName("T2-4 合法七名不误伤臂：逐一改名注入（search_/query_/get_/create_ 前缀族）装载仍绿")
    void j1DoesNotTouchLegalNames() {
        // 正向对照：交付目录本体（含七枚合法名）必须装得动——J1 判据写歪成恒拒会在此红
        assertThatCode(() -> new ToolCatalog(new ToolCatalogLoader().load()))
                .doesNotThrowAnyException();
        // 七名对 J1 集的字面零命中（独立于装载链的第二判据）
        for (String name : new ToolCatalog(new ToolCatalogLoader().load()).names()) {
            String lower = name.toLowerCase(java.util.Locale.ROOT);
            for (String verb : ToolCatalog.APPROVAL_VERB_TOKENS) {
                assertThat(lower).doesNotContain(verb);
            }
        }
    }

    @Test
    @DisplayName("T2-5 J2 schema 属性注入 decision → allowedFields∩schema 等集先炸或 J2 拦下（两道都是闸）")
    void j2RejectsApprovalFieldInSchema() throws Exception {
        ToolCatalogLoader.LoadedCatalog real = new ToolCatalogLoader().load();
        ObjectNode root = (ObjectNode) MAPPER.readTree(real.root().toString());
        // 给 create_ticket_draft 的 catalog allowedFields 与 schema properties 同步注入 decision
        for (JsonNode node : root.path("tools")) {
            if ("create_ticket_draft".equals(node.path("toolName").asText())) {
                ((com.fasterxml.jackson.databind.node.ArrayNode) node.path("allowedFields"))
                        .add("decision");
            }
        }
        Map<String, JsonNode> schemas = new LinkedHashMap<>(real.schemas());
        ObjectNode patchedSchema = (ObjectNode) MAPPER.readTree(
                schemas.get("create_ticket_draft").toString());
        ((ObjectNode) patchedSchema.path("properties")).putObject("decision").put("type", "string");
        schemas.put("create_ticket_draft", patchedSchema);
        assertThatThrownBy(() -> new ToolCatalog(
                new ToolCatalogLoader.LoadedCatalog(root, real.matrix(), schemas,
                        real.schemaSha256(), real.catalogSha256())))
                .isInstanceOf(IllegalStateException.class)
                // J2 优先命中（allowed 循环先判审批字段）；若等集校验先炸也仍是拒载——两序皆 fail-closed
                .hasMessageContaining("TOOL_CATALOG_REJECTED");
    }

    @Test
    @DisplayName("T2-6 J3 write-allowed-tools 塞审批动词 → TOOL_CONFIG_INVALID（allow-write=false 也拒）")
    void j3RejectsApprovalVerbInWhitelist() {
        ToolProperties closed = new ToolProperties();
        closed.setAllowWrite(false);
        closed.setWriteAllowedTools(List.of("approve_ticket_draft"));
        assertThatThrownBy(closed::requireValid)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TOOL_CONFIG_INVALID");
    }

    @Test
    @DisplayName("T2-7 J3 正向对照：合法白名单 create_ticket_draft 的 requireValid 不误伤")
    void j3KeepsLegalWhitelist() {
        ToolProperties properties = new ToolProperties();
        properties.setAllowWrite(true);
        properties.setWriteAllowedTools(List.of("create_ticket_draft"));
        assertThatCode(properties::requireValid).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("T2-8 P-2 装配面：verify 名集含审批动词 → TOOL_REGISTRATION_INVALID（三集合等型注入）")
    void p2RegistrationGuardRejects() {
        Set<String> evil = Set.of("approve_ticket_draft");
        Map<String, Integer> annotated = new LinkedHashMap<>();
        annotated.put("approve_ticket_draft", 1);
        assertThatThrownBy(() -> ToolRegistrationGuard.verify(evil, evil, annotated))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TOOL_REGISTRATION_INVALID");
    }

    @Test
    @DisplayName("T2-9 P-2 正向对照：交付七名三方等集 verify 绿（排除集不伤既有臂）")
    void p2RegistrationGuardKeepsLegal() {
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
        Map<String, Integer> annotated = new LinkedHashMap<>();
        catalog.names().forEach(n -> annotated.put(n, 1));
        assertThatCode(() -> ToolRegistrationGuard.verify(catalog.names(), catalog.names(), annotated))
                .doesNotThrowAnyException();
    }
}
