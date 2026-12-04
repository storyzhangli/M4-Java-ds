package com.zl.d51.tool.draft;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d51.tool.ToolCatalog;
import com.zl.d51.tool.adapter.CreateTicketDraftToolAdapter;
import com.zl.d51.tool.ToolCatalogLoader;
import com.zl.d51.tool.ToolDefinitionSpec;
import com.zl.d51.tool.ToolRiskLevel;
import com.zl.d51.tool.ToolSideEffect;
import com.zl.d51.tool.audit.ToolCallLedgerEntry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.annotation.Tool;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * T6 契约一致性族（任务书 §9.1 T6 / §11.1 断言项）。
 *
 * <p>本代把三件「声明与生效面脱节」的历史缺陷升级为断言：</p>
 * <ol>
 * <li>{@code module} 字段元数据错值（v2 起 5 代未纠）——不再只比字符串，
 *     而是与<b>当前工作目录的模块目录名</b>对账，骨架改名第 6 次复发即红；</li>
 * <li>{@code schema} 顶层 {@code description} 与 catalog 逐字一致（装载期已校验，
 *     这里补 {@code @Tool} 第三处，构成三面闭环）；</li>
 * <li>{@code maxArgLength=512}——任务书 §7.3 原写 128，会让 512 字正文全被 G1 拒；
 *     本断言即该更正项的机器留痕。</li>
 * </ol>
 */
class TicketDraftCatalogContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CATALOG = "tool-catalog/tool-catalog.json";
    private static final String MATRIX = "tool-catalog/permission-side-effect-matrix.json";
    private static final String SCHEMA = "tool-catalog/schema/create_ticket_draft.schema.json";

    private static JsonNode read(String resource) throws IOException {
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(resource)) {
            assertThat(in).as("classpath 资源必须存在: " + resource).isNotNull();
            return MAPPER.readTree(in.readAllBytes());
        }
    }

    private static ToolCatalog catalog() {
        return assertDoesNotThrow(() -> new ToolCatalog(new ToolCatalogLoader().load()),
                "catalog v7 + matrix v6 + 七份 schema 必须能装载（装载失败即契约不一致，禁带病运行）");
    }

    @Test
    @DisplayName("T6-1 catalog v7：7 枚工具、版本自证、新条目在末位")
    void catalogVersionAndSize() throws Exception {
        ToolCatalog catalog = catalog();
        JsonNode root = read(CATALOG);

        assertThat(catalog.catalogVersion()).isEqualTo("v7");
        assertThat(root.path("catalogVersion").asText()).isEqualTo("v7");
        assertThat(catalog.names()).hasSize(7);
        assertThat(root.path("tools")).hasSize(7);
        assertThat(root.path("tools").get(6).path("toolName").asText()).isEqualTo(DraftTestKit.TOOL);
        assertThat(root.path("tools").get(6).path("riskLevel").asText())
                .isEqualTo(ToolRiskLevel.R4_WRITE_SCOPED.name());
        assertThat(root.path("tools").get(6).path("sideEffect").asText())
                .isEqualTo(ToolSideEffect.DB_WRITE.name());
    }

    @Test
    @DisplayName("T6-2 policy：14 键、gates 4、riskLevels 含 R4、写面两键声明与 Java 默认值同值")
    void policyKeys() throws Exception {
        JsonNode policy = read(CATALOG).path("policy");

        assertThat(iterSize(policy.fieldNames())).isEqualTo(14);
        assertThat(iterSize(policy.path("gates").elements())).isEqualTo(4);
        assertThat(toStringList(policy.path("riskLevels")))
                .contains("R4_WRITE_SCOPED", "R3_WRITE_FORBIDDEN", "R1_READONLY_STATIC", "R2_READONLY_SCOPED");
        assertThat(toStringList(policy.path("sideEffects"))).contains("DB_WRITE");
        assertThat(toStringList(policy.path("writeAllowedTools"))).containsExactly(DraftTestKit.TOOL);
        assertThat(policy.path("ticketDraftWindowMillis").asLong())
                .isEqualTo(new com.zl.d51.tool.config.ToolProperties().getTicketDraftWindowMillis());
        assertThat(policy.path("ticketDraftWindowMillis").asLong())
                .isEqualTo(TicketDraftIdempotencyPolicy.WINDOW_MILLIS_DEFAULT);
        // writeToolsRegistered 是<b>计数</b>（件内类型 IntNode），本轮为 1；任务书写 true 属表述偏差
        assertThat(policy.path("writeToolsRegistered").isNumber()).isTrue();
        assertThat(policy.path("writeToolsRegistered").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("T6-3 module 元数据与真实模块目录对账（防第 6 次复发）")
    void moduleMetadataMatchesRealDirectory() throws Exception {
        String declared = read(CATALOG).path("module").asText();

        assertThat(declared).isEqualTo("D51/D51_WODAIK");
        // 机器对账：声明的模块目录名必须等于当前工作目录名（surefire 在模块目录执行）
        String workingDirectory = Path.of(System.getProperty("user.dir")).getFileName().toString();
        String declaredLeaf = declared.substring(declared.lastIndexOf('/') + 1);
        assertThat(declaredLeaf).isEqualTo(workingDirectory);
        assertThat(read(CATALOG).path("updatedAt").asText()).isEqualTo("2026-12-04");
    }

    @Test
    @DisplayName("T6-4 schema↔catalog 双向等集：allowedFields==properties、required 对齐、additionalProperties=false")
    void schemaMatchesCatalog() throws Exception {
        ToolDefinitionSpec spec = catalog().get(DraftTestKit.TOOL);
        JsonNode schema = read(SCHEMA);
        Set<String> properties = new HashSet<>();
        for (Iterator<String> it = schema.path("properties").fieldNames(); it.hasNext(); ) {
            properties.add(it.next());
        }

        assertThat(properties).containsExactlyInAnyOrderElementsOf(new HashSet<>(spec.allowedFields()));
        assertThat(spec.requiredFields()).containsExactlyInAnyOrderElementsOf(
                toStringList(schema.path("required")).stream().filter(properties::contains).toList());
        assertThat(schema.path("additionalProperties").asBoolean()).isFalse();
        assertThat(spec.schemaResource()).endsWith(SCHEMA);
        // 装载期已做的 description 等值，这里独立复算一次（换方法复核）
        assertThat(schema.path("description").asText()).isEqualTo(spec.description());
        assertThat(schema.path("name").asText()).isEqualTo(DraftTestKit.TOOL);
        assertThat(schema.path("$id").asText()).isNotBlank();
        assertThat(schema.path("x-tool-risk").asText()).isEqualTo("R4_WRITE_SCOPED");
        assertThat(schema.path("x-side-effect").asText()).isEqualTo("DB_WRITE");
    }

    @Test
    @DisplayName("T6-5 三面 description 逐字一致：catalog / schema / @Tool")
    void descriptionIsIdenticalAcrossThreePlaces() throws Exception {
        ToolDefinitionSpec spec = catalog().get(DraftTestKit.TOOL);
        String fromSchema = read(SCHEMA).path("description").asText();
        String fromAnnotation = null;
        for (java.lang.reflect.Method method : CreateTicketDraftToolAdapter.class.getMethods()) {
            Tool tool = method.getAnnotation(Tool.class);
            if (tool != null && tool.name().equals(DraftTestKit.TOOL)) {
                fromAnnotation = tool.description();
            }
        }

        assertThat(fromAnnotation).as("@Tool 面必须存在且描述非空").isNotNull();
        assertThat(fromSchema).isEqualTo(spec.description());
        assertThat(fromAnnotation).isEqualTo(spec.description());
        assertThat(spec.description().length())
                .isLessThanOrEqualTo(ToolCatalog.DESCRIPTION_MAX_CHARS);
    }

    @Test
    @DisplayName("T6-6 maxArgLength=512（任务书 §7.3 的 128 会拒掉 512 字正文——本断言即更正留痕）")
    void argumentCeilingMatchesColumnWidth() {
        ToolDefinitionSpec spec = catalog().get(DraftTestKit.TOOL);

        assertThat(spec.maxArgLength()).isEqualTo(512);
        assertThat(spec.maxArgLength())
                .isGreaterThanOrEqualTo(TicketDraftIdempotencyPolicy.SYMPTOM_MAX_LENGTH);
        assertThat(spec.maxResultItems()).isEqualTo(1);
        assertThat(spec.timeoutMillis()).isEqualTo(3000);
    }

    @Test
    @DisplayName("T6-7 matrix v6：7 行、每行 forbiddenFields∩allowedFields=∅、列序 20（D51-A05 申报）、catalogVersion 同步")
    void matrixConsistency() throws Exception {
        JsonNode matrix = read(MATRIX);

        assertThat(matrix.path("matrixVersion").asText()).isEqualTo("v6");
        assertThat(matrix.path("catalogVersion").asText()).isEqualTo("v7");
        assertThat(matrix.path("rows")).hasSize(7);
        // 实测 columnOrder=20 列（矩阵行键序），与台账 21 列是两个不同的模式，禁互相换算。
        // 已知继承缺陷 D51-A05：4 行（query_ticket/query_spare_part/get_spare_part_stock/
        // create_ticket_draft）带 forbiddenResultCodes，但该键未列入 columnOrder——
        // 本代不擅改冻结契约的列序，只以断言固定现状并向用户申报。
        assertThat(iterSize(matrix.path("columnOrder").elements())).isEqualTo(20);
        java.util.List<String> order = new java.util.ArrayList<>();
        matrix.path("columnOrder").forEach(x -> order.add(x.asText()));
        assertThat(order).containsExactly("toolName", "riskLevel", "sideEffect", "allowedFields",
                "forbiddenFields", "required", "valueDomains", "identityRequirement", "scopeAxes",
                "crossTenantHandling", "idempotency", "timeoutDefaultMillis", "timeoutMaxMillis",
                "retryPolicy", "maxResultItems", "auditFields", "allowedResultCodes",
                "dataAvailability", "requiresAuthorization", "evidenceAnchor");
        for (JsonNode row : matrix.path("rows")) {
            List<String> extra = new ArrayList<>();
            row.fieldNames().forEachRemaining(k -> {
                if (!order.contains(k)) {
                    extra.add(k);
                }
            });
            assertThat(extra).as("行外键只可能是已申报的 forbiddenResultCodes").isSubsetOf("forbiddenResultCodes");
        }

        for (JsonNode row : matrix.path("rows")) {
            Set<String> allowed = new HashSet<>(toStringList(row.path("allowedFields")));
            Set<String> forbidden = new HashSet<>(toStringList(row.path("forbiddenFields")));
            Set<String> intersection = new HashSet<>(allowed);
            intersection.retainAll(forbidden);
            assertThat(intersection).as("行 " + row.path("toolName").asText() + " 允许集与禁止集不得相交").isEmpty();
        }

        JsonNode draftRow = matrix.path("rows").get(6);
        assertThat(draftRow.path("toolName").asText()).isEqualTo(DraftTestKit.TOOL);
        assertThat(toStringList(draftRow.path("forbiddenFields")))
                .contains("userId", "tenantId", "idempotencyKey", "draftId", "category");
        assertThat(draftRow.path("idempotency").asText()).contains("DR-").contains("floorDiv");
    }

    @Test
    @DisplayName("T6-8 只读面零影响证明：既有 6 份 schema 的 format 命中数为 0（validator 新分支不可达）")
    void readOnlySchemasUnaffectedByFormatBranch() throws Exception {
        int formatHits = 0;
        for (JsonNode tool : read(CATALOG).path("tools")) {
            String name = tool.path("toolName").asText();
            if (DraftTestKit.TOOL.equals(name)) {
                continue;
            }
            JsonNode schema = read(tool.path("schemaRef").asText().replace("classpath:", ""));
            for (Iterator<JsonNode> it = schema.path("properties").elements(); it.hasNext(); ) {
                if (it.next().has("format")) {
                    formatHits++;
                }
            }
        }

        assertThat(formatHits).as("G1 的 format 分支对既有六枚不可达，故只读校验面零变化").isZero();
        assertThat(read(SCHEMA).path("properties").path("faultOccurredAt").has("format")).isTrue();
    }

    @Test
    @DisplayName("T6-9 台账与 spec 组件数不变：21 列 / 18 组件（§7.3 冻结面）")
    void ledgerAndSpecShapeFrozen() {
        assertThat(ToolCallLedgerEntry.class.getRecordComponents()).hasSize(21);
        assertThat(ToolDefinitionSpec.class.getRecordComponents()).hasSize(18);
        assertThat(ToolStatusProbe.statusCount()).isEqualTo(7);
        assertThat(ToolStatusProbe.reasonCodeCount()).isEqualTo(12);
        assertThat(ToolSideEffect.values()).hasSize(4);
        assertThat(ToolRiskLevel.values()).hasSize(4);
        // 序数稳定：既有三值不得因扩枚而移位（按 ordinal 落盘的旧行才安全）
        assertThat(ToolRiskLevel.R1_READONLY_STATIC.ordinal()).isZero();
        assertThat(ToolRiskLevel.R2_READONLY_SCOPED.ordinal()).isEqualTo(1);
        assertThat(ToolRiskLevel.R3_WRITE_FORBIDDEN.ordinal()).isEqualTo(2);
        assertThat(ToolRiskLevel.R4_WRITE_SCOPED.ordinal()).isEqualTo(3);
    }

    @Test
    @DisplayName("T6-10 schema 文件存在性与 catalog 装载的 schema 集对齐（7 件，禁缺件）")
    void schemaFilesAllPresent() throws Exception {
        List<String> missing = new ArrayList<>();
        for (JsonNode tool : read(CATALOG).path("tools")) {
            String resource = tool.path("schemaRef").asText().replace("classpath:", "");
            if (Thread.currentThread().getContextClassLoader().getResource(resource) == null) {
                missing.add(resource);
            }
        }
        assertThat(missing).isEmpty();
        assertThat(Files.exists(Path.of("src/main/resources/" + SCHEMA))).isTrue();
    }

    // ==================== 小工具 ====================

    private static int iterSize(Iterator<?> it) {
        int n = 0;
        while (it.hasNext()) {
            it.next();
            n++;
        }
        return n;
    }

    private static List<String> toStringList(JsonNode array) {
        List<String> out = new ArrayList<>();
        for (JsonNode node : array) {
            out.add(node.asText());
        }
        return out;
    }

    /** 枚举计数探针（独立于本类，避免与 ToolStatus 循环 import 语义混淆）。 */
    static final class ToolStatusProbe {
        static int statusCount() {
            return com.zl.d51.tool.ToolStatus.values().length;
        }

        static int reasonCodeCount() {
            return com.zl.d51.tool.ToolReasonCode.values().length;
        }
    }
}
