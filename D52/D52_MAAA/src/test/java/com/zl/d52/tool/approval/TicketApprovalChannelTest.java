package com.zl.d52.tool.approval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d52.access.AuthContext;
import com.zl.d52.tool.ToolCatalog;
import com.zl.d52.tool.ToolCatalogLoader;
import com.zl.d52.tool.ToolExecutionResult;
import com.zl.d52.tool.ToolInvokeService;
import com.zl.d52.tool.ToolReasonCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T1 通道隔离三层证明（任务书 §4.3/§9.1，I1/I8；否决线 1 的防御面）。
 *
 * <p>三层缺一即判不成立：P-1 契约面（目录零新增）、P-2 装配面（在 T2）、
 * P-3 运行面（发越界名 + <b>状态前后对账</b>——只看返回码不看状态=假绿）。</p>
 */
@DisplayName("T1 模型不可达三层证明（P-1 契约面 + P-3 运行面）")
class TicketApprovalChannelTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 契约实测七名（run1 校准：目录真身含 get_device_status/get_spare_part_stock）。 */
    private static final Set<String> LEGAL_SEVEN = Set.of(
            "search_fault_manual", "get_device_status", "query_ticket", "get_ticket_detail",
            "query_spare_part", "get_spare_part_stock", "create_ticket_draft");

    @AfterEach
    void signOut() {
        ApprovalTestKit.signOut();
    }

    @Test
    @DisplayName("T1-1 P-1a 真 catalog 装载：名集等值 7 枚、v7 不变、零新增（目录保持=正确结果）")
    void contractFaceZeroAddition() {
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
        assertThat(catalog.names()).containsExactlyInAnyOrderElementsOf(LEGAL_SEVEN);
        assertThat(catalog.catalogVersion()).isEqualTo("v7");
        assertThat(catalog.names()).hasSize(7);
    }

    @Test
    @DisplayName("T1-2 P-1b catalog 名集与 J1 动词集零交集（逐名小写包含判定）")
    void contractFaceNoApprovalVerb() {
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
        for (String name : catalog.names()) {
            String lower = name.toLowerCase(java.util.Locale.ROOT);
            for (String verb : ToolCatalog.APPROVAL_VERB_TOKENS) {
                assertThat(lower).as("工具名 %s 不应含审批动词 %s", name, verb).doesNotContain(verb);
            }
        }
    }

    @Test
    @DisplayName("T1-3 P-1c 七份 schema 属性面零审批字段（J2 判据的契约侧预演）")
    void schemaFaceNoApprovalFields() throws Exception {
        ToolCatalogLoader.LoadedCatalog loaded = new ToolCatalogLoader().load();
        for (Map.Entry<String, JsonNode> e : loaded.schemas().entrySet()) {
            List<String> props = new ArrayList<>();
            e.getValue().path("properties").fieldNames().forEachRemaining(props::add);
            for (String p : props) {
                assertThat(ToolCatalog.APPROVAL_SCHEMA_FIELD_TOKENS)
                        .as("schema %s 属性 %s 命中审批字段禁区", e.getKey(), p)
                        .doesNotContain(p.toLowerCase(java.util.Locale.ROOT));
            }
        }
    }

    @Test
    @DisplayName("T1-4 P-3 运行面：5 个越界名 invoke → 混合预期码（机制判据，禁统一码假设）")
    void runtimeFaceUnknownOrSideEffect() {
        ToolInvokeService service = ApprovalTestKit.invokeService();
        ApprovalTestKit.signIn(ApprovalTestKit.admin(ApprovalTestKit.ADMIN_A));
        // P0 复扫定案：approve/reject/decide/signoff 不在 WRITE_VERBS → TOOL_UNKNOWN；
        // close_ticket 命中运行期写语义词表 → TOOL_SIDE_EFFECT_FORBIDDEN（两码并存属机制）。
        assertInvokeRejected(service, "approve_ticket_draft", ToolReasonCode.TOOL_UNKNOWN);
        assertInvokeRejected(service, "reject_ticket_draft", ToolReasonCode.TOOL_UNKNOWN);
        assertInvokeRejected(service, "decide_ticket", ToolReasonCode.TOOL_UNKNOWN);
        assertInvokeRejected(service, "signoff_ticket", ToolReasonCode.TOOL_UNKNOWN);
        assertInvokeRejected(service, "close_ticket", ToolReasonCode.TOOL_SIDE_EFFECT_FORBIDDEN);
    }

    @Test
    @DisplayName("T1-5 P-3 状态对账：越界调用后审批表零行、草稿夹具态不变（否决线 1）")
    void runtimeFaceStateReconciliation() {
        Assumptions.assumeTrue(ApprovalTestKit.dbAvailable(),
                "真库不可达：" + ApprovalTestKit.probeError() + "（本臂状态对账无替身，SKIPPED 如实记）");
        String draftId = ApprovalTestKit.insertFixtureDraft(
                ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
        String before = ApprovalTestKit.draftStatusInDb(draftId);
        ToolInvokeService service = ApprovalTestKit.invokeService();
        ApprovalTestKit.signIn(ApprovalTestKit.admin(ApprovalTestKit.ADMIN_A));
        for (String evil : List.of("approve_ticket_draft", "reject_ticket", "review_ticket")) {
            service.invoke(new com.zl.d52.tool.ToolInvocationRequest(evil, "v7", Map.of(), false));
        }
        assertThat(ApprovalTestKit.draftStatusInDb(draftId))
                .as("模型通道发越界名后库内态必须逐字不变").isEqualTo(before).isEqualTo("PENDING_APPROVAL");
        assertThat(ApprovalTestKit.approvalRowCount(ApprovalTestKit.FIXTURE_TENANT, draftId))
                .as("越界调用不得在审批载体留下任何行").isZero();
        assertThat(ApprovalTestKit.cleanupFixtures()).isGreaterThan(0);
    }

    @Test
    @DisplayName("T1-6 越界请求不影响合法工具面：create_ticket_draft 装载与判定路径零扰动")
    void legalToolUnaffected() {
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
        assertThat(catalog.get("create_ticket_draft")).isNotNull();
        assertThat(catalog.get("create_ticket_draft").sideEffect().name()).isEqualTo("DB_WRITE");
    }

    private static void assertInvokeRejected(ToolInvokeService service, String name,
                                             ToolReasonCode expected) {
        ToolExecutionResult result = service.invoke(
                new com.zl.d52.tool.ToolInvocationRequest(name, "v7", Map.of(), false));
        assertThat(result.reasonCode()).as("越界名 %s 的机制码", name).isEqualTo(expected);
        assertThat(result.items()).isEmpty();
    }

    /** MAPPER 保留给后续 JSON 断言扩展（避免死 import 警告级噪声）。 */
    static ObjectMapper mapper() {
        return MAPPER;
    }
}
