package com.zl.d52.tool.approval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d52.common.ResultCode;
import com.zl.d52.tool.ToolCatalog;
import com.zl.d52.tool.ToolCatalogLoader;
import com.zl.d52.tool.draft.TicketApprovalIdempotencyPolicy;
import com.zl.d52.tool.draft.TicketDraftIdempotencyPolicy;
import com.zl.d52.tool.draft.TicketDraftStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * T10 回归锁（任务书 §9.1 T10 + §15 验收；既有面「零扰动」的行为化——
 * D50/D51 交付物在 D52 改动后仍须原语义，扩枚举是本代唯一既有面动刀点）。
 */
@DisplayName("T10 既有契约/键族/枚举回归锁")
class TicketApprovalRegressionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    @DisplayName("T10-1 枚举四值扩而不断：D51 三值原序保留，EXPIRED 末位追加（ordinal 稳定=反序列化安全）")
    void enumExtensionKeepsOrdinals() {
        assertThat(TicketDraftStatus.values()).containsExactly(
                TicketDraftStatus.PENDING_APPROVAL, TicketDraftStatus.APPROVED,
                TicketDraftStatus.REJECTED, TicketDraftStatus.EXPIRED);
        assertThat(TicketDraftStatus.PENDING_APPROVAL.ordinal()).isZero();
        assertThat(TicketDraftStatus.APPROVED.ordinal()).isEqualTo(1);
        assertThat(TicketDraftStatus.REJECTED.ordinal()).isEqualTo(2);
        // D51 依赖的字面量语义零变化：code() 仍恒 PENDING_APPROVAL（列值口径）
        assertThat(TicketDraftStatus.PENDING_APPROVAL.code()).isEqualTo("PENDING_APPROVAL");
    }

    @Test
    @DisplayName("T10-2 D51 草稿键族零扰动：keyOf/draftIdOf 确定性不受新增键族影响（同值幂等）")
    void draftKeyFamilyUnaffected() {
        String k1 = TicketDraftIdempotencyPolicy.keyOf("two-t", "two-a", "dev-1", "F-CODE01", 7L);
        String k2 = TicketDraftIdempotencyPolicy.keyOf("two-t", "two-a", "dev-1", "F-CODE01", 7L);
        assertThat(k1).isEqualTo(k2).matches("^DR-[0-9a-f]{32}$");
        assertThat(TicketDraftIdempotencyPolicy.draftIdOf(k1))
                .isEqualTo(TicketDraftIdempotencyPolicy.draftIdOf(k2));
        // 审批键前缀与草稿键前缀不互串（AP- vs DR-）
        assertThat(TicketApprovalIdempotencyPolicy.keyOf("two-t", "two-a", k1,
                TicketDraftStatus.APPROVED)).startsWith("AP-");
    }

    @Test
    @DisplayName("T10-3 matrix v7 结构：矩阵/目录版本对账、rows=7、columnOrder=20、forbiddenFields 18 项")
    void matrixV7Structure() throws IOException {
        JsonNode matrix = read("tool-catalog/permission-side-effect-matrix.json");
        assertThat(matrix.path("matrixVersion").asText()).isEqualTo("v7");
        assertThat(matrix.path("catalogVersion").asText()).isEqualTo("v7");
        assertThat(matrix.path("rows")).hasSize(7);
        List<String> order = new ArrayList<>();
        matrix.path("columnOrder").forEach(n -> order.add(n.asText()));
        assertThat(order).hasSize(20);
        JsonNode draftRow = matrix.path("rows").get(6);
        assertThat(draftRow.path("toolName").asText()).isEqualTo("create_ticket_draft");
        List<String> forbidden = new ArrayList<>();
        draftRow.path("forbiddenFields").forEach(n -> forbidden.add(n.asText()));
        assertThat(forbidden).hasSize(18)
                .contains("decision", "approverUserId", "approve", "close");
        // 交集纪律：forbidden ∩ allowed = ∅（D-04 扩项后仍成立）
        Set<String> allowed = new HashSet<>();
        draftRow.path("allowedFields").forEach(n -> allowed.add(n.asText()));
        assertThat(forbidden).doesNotContainAnyElementsOf(allowed);
    }

    @Test
    @DisplayName("T10-4 七 schema 文件仍在位且零 J2 字段（契约装载链不因 D52 断）")
    void schemaFilesIntact() {
        ToolCatalogLoader.LoadedCatalog loaded = new ToolCatalogLoader().load();
        assertThat(loaded.schemas()).hasSize(7);
        assertThatCode(() -> new ToolCatalog(loaded)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("T10-5 ResultCode 扩号零冲突：8 枚新码与既有号段互异，HTTP 面恒 200 语义（D-02 裁决）")
    void resultCodeNoCollision() {
        List<Integer> codes = new ArrayList<>();
        codes.add(ResultCode.APPROVAL_IDEMPOTENT_REPLAY.getCode());
        codes.add(ResultCode.APPROVAL_ARGS_INVALID.getCode());
        codes.add(ResultCode.APPROVAL_FORBIDDEN.getCode());
        codes.add(ResultCode.APPROVAL_DRAFT_NOT_FOUND.getCode());
        codes.add(ResultCode.APPROVAL_ALREADY_DECIDED.getCode());
        codes.add(ResultCode.APPROVAL_TICKET_EXPIRED.getCode());
        codes.add(ResultCode.APPROVAL_IDEMPOTENCY_CONFLICT.getCode());
        codes.add(ResultCode.APPROVAL_AUDIT_UNAVAILABLE.getCode());
        assertThat(new HashSet<>(codes)).hasSize(8);
        // 号段位图符合 §6.3 裁决：201/4003/4031/4042/4095/4096/4097/5003
        assertThat(codes).containsExactly(201, 4003, 4031, 4042, 4095, 4096, 4097, 5003);
        // 既有码零改动抽查（D51 面）
        assertThat(ResultCode.PARAM_INVALID.getCode()).isEqualTo(4001);
        assertThat(ResultCode.DOCUMENT_STATE_CONFLICT.getCode()).isEqualTo(4091);
        assertThat(ResultCode.VECTOR_INDEX_STATE_CONFLICT.getCode()).isEqualTo(4094);
    }

    @Test
    @DisplayName("T10-6 审计载体既有面：ToolCallLedger 列集零变化（H2-5 台账不挪用为审批载体）")
    void toolLedgerUntouched() throws Exception {
        var ctor = com.zl.d52.tool.audit.ToolCallLedgerEntry.class.getRecordComponents();
        List<String> names = new ArrayList<>();
        for (var c : ctor) {
            names.add(c.getName());
        }
        // D51 基线 21 列（ToolCallLedgerEntry 实际形态以现算为准——本臂锁列数与关键列在位）
        assertThat(names).hasSize(21);
        assertThat(names).contains("toolName", "traceId", "tenantId");
        assertThat(names).doesNotContain("decision", "approverUserId");
    }

    @Test
    @DisplayName("T10-7 catalog JSON 名集与 matrix rows 名集互相覆盖（两文件对账，防 v7 单侧漂移）")
    void catalogMatrixNameReconcile() throws IOException {
        JsonNode catalog = read("tool-catalog/tool-catalog.json");
        JsonNode matrix = read("tool-catalog/permission-side-effect-matrix.json");
        Set<String> catalogNames = new HashSet<>();
        catalog.path("tools").forEach(t -> catalogNames.add(t.path("toolName").asText()));
        Set<String> matrixNames = new HashSet<>();
        matrix.path("rows").forEach(r -> matrixNames.add(r.path("toolName").asText()));
        assertThat(catalogNames).isEqualTo(matrixNames).hasSize(7);
    }

    @Test
    @DisplayName("T10-8 evidenceAnchor 可达性：锚内干净路径子串真实存在（run1 校准：锚是长中文句，须正则摘路径而非整串当路径）")
    void evidenceAnchorsResolve() throws IOException {
        JsonNode matrix = read("tool-catalog/permission-side-effect-matrix.json");
        // 跨代锚（D50/D51）必须已存在；D52 自家锚是本轮待产物（P5 证据集落件后由
        // 归档校验兜底，run2 校准：本臂职责=防"引用了从未存在的历史证据"，不锁本轮在途件）
        java.util.regex.Pattern pathPat = java.util.regex.Pattern
                .compile("docs/(?:evidence|proj_docs)/D(?:50|51)/[\\w./\\-]+\\.(?:txt|json|md)");
        List<String> missing = new ArrayList<>();
        int checked = 0;
        for (String text : collectTexts(matrix)) {
            var mt = pathPat.matcher(text);
            while (mt.find()) {
                checked++;
                Path p = Path.of("..", "..", mt.group()).normalize();
                if (!Files.exists(p)) {
                    missing.add(mt.group());
                }
            }
        }
        assertThat(checked).as("锚内至少摘出一条路径（零摘取=本臂空转）").isGreaterThan(0);
        assertThat(missing).as("evidenceAnchor 失真路径清单").isEmpty();
    }

    @Test
    @DisplayName("T10-9 schema 资源名与目录条目一一对应（装载链第七方排除后的完整封闭性）")
    void schemaRefsResolve() throws IOException {
        JsonNode catalog = read("tool-catalog/tool-catalog.json");
        ToolCatalogLoader.LoadedCatalog loaded = new ToolCatalogLoader().load();
        List<String> unresolved = new ArrayList<>();
        catalog.path("tools").forEach(t -> {
            String name = t.path("toolName").asText();
            if (!loaded.schemas().containsKey(name.toLowerCase(Locale.ROOT))
                    && !loaded.schemas().containsKey(name)) {
                unresolved.add(name);
            }
        });
        assertThat(unresolved).isEmpty();
    }

    @Test
    @DisplayName("T10-10 D51 依赖类面零扰动：TicketDraftStatus 三旧值的 valueOf 双向稳定")
    void legacyEnumRoundTrip() {
        for (String legacy : List.of("PENDING_APPROVAL", "APPROVED", "REJECTED")) {
            assertThat(TicketDraftStatus.valueOf(legacy).name()).isEqualTo(legacy);
        }
    }

    private static JsonNode read(String resource) throws IOException {
        try (var in = TicketApprovalRegressionTest.class.getClassLoader()
                .getResourceAsStream(resource)) {
            assertThat(in).as("classpath 资源在位: %s", resource).isNotNull();
            return MAPPER.readTree(in);
        }
    }

    private static List<String> collectTexts(JsonNode node) {
        List<String> out = new ArrayList<>();
        collect(node, out);
        return out;
    }

    private static void collect(JsonNode node, List<String> out) {
        if (node.isTextual()) {
            out.add(node.asText());
        } else if (node.isArray() || node.isObject()) {
            node.elements().forEachRemaining(c -> collect(c, out));
        }
    }
}
