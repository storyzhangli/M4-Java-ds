package com.zl.d51.tool.draft;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zl.d51.tool.ToolCatalog;
import com.zl.d51.tool.ToolCatalogLoader;
import com.zl.d51.tool.ToolExecutionResult;
import com.zl.d51.tool.ToolReasonCode;
import com.zl.d51.tool.ToolRiskLevel;
import com.zl.d51.tool.ToolSideEffect;
import com.zl.d51.tool.ToolStatus;
import com.zl.d51.tool.config.ToolProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * T2 写面三闸与拒绝语义（任务书 §9.1 T2 / §9.2 否决线 4 / §14 D-02）。
 *
 * <p>核心是<b>反证结构</b>：每条「被拒」断言都必须同时证明「端口调用计数=0」，
 * 否则「先执行再报错」也能让断言假绿（§9.2 否决线 4）。放行臂与拒绝臂必须成对出现
 * （同一段代码只跑拒绝臂，把闸写成恒拒也会全绿——D50 R02 的同型教训）。</p>
 *
 * <p>本类<b>不启动 Spring</b>：目录用写面感知构造重载直接装，三闸的两个布尔量
 * （{@code allowWrite} / {@code prodProfile}）在测试里可控组合，比"改配置文件再重启"更可证伪。</p>
 */
class TicketDraftWriteGateTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tmp;

    // ==================== 放行臂 ====================

    @Test
    @DisplayName("T2-1 三闸全开：目录装载成功、isWriteAdmitted=true、端口被调一次、结果 OK")
    void allGatesOpenAdmits() throws Exception {
        DraftTestKit.CountingExecutor stub = new DraftTestKit.CountingExecutor(
                DraftTestKit.draftItems("DR-deadbeef"), null);
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false, Map.of(DraftTestKit.TOOL, stub));
        DraftTestKit.signIn(DraftTestKit.user(DraftTestKit.ACTOR));
        try {
            ToolExecutionResult result = harness.callDraft(DraftTestKit.validArgs());

            assertThat(result.status()).isEqualTo(ToolStatus.OK);
            assertThat(result.reasonCode()).isEqualTo(ToolReasonCode.TOOL_OK);
            assertThat(stub.calls()).isEqualTo(1);
            assertThat(harness.catalog().isWriteAdmitted(DraftTestKit.TOOL)).isTrue();
            assertThat(harness.catalog().writeAdmittedTools()).containsExactly(DraftTestKit.TOOL);
            assertThat(harness.catalog().names()).hasSize(7);
            assertThat(harness.ledgerLineCount()).isEqualTo(1);
        } finally {
            DraftTestKit.signOut();
        }
    }

    // ==================== 闸①：allow-write ====================

    @Test
    @DisplayName("T2-2 闸①关（allow-write=false）：TOOL_SIDE_EFFECT_FORBIDDEN + 端口零调用 + 台账仍一行")
    void configGateClosed() throws Exception {
        DraftTestKit.CountingExecutor stub = new DraftTestKit.CountingExecutor(List::of, null);
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.writeProperties(false, List.of()), false, Map.of(DraftTestKit.TOOL, stub));
        DraftTestKit.signIn(DraftTestKit.user(DraftTestKit.ACTOR));
        try {
            ToolExecutionResult result = harness.callDraft(DraftTestKit.validArgs());

            assertThat(result.status()).isEqualTo(ToolStatus.DENIED);
            assertThat(result.reasonCode()).isEqualTo(ToolReasonCode.TOOL_SIDE_EFFECT_FORBIDDEN);
            assertThat(stub.calls()).isZero();
            assertThat(result.items()).isEmpty();
            assertThat(harness.ledgerLineCount()).isEqualTo(1);
        } finally {
            DraftTestKit.signOut();
        }
    }

    // ==================== 闸③：prod profile ====================

    @Test
    @DisplayName("T2-3 闸③关（prod profile）：同一份 catalog v7 不靠改文件即降级，禁 prod 写库")
    void prodProfileGateClosed() throws Exception {
        DraftTestKit.CountingExecutor stub = new DraftTestKit.CountingExecutor(List::of, null);
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), true, Map.of(DraftTestKit.TOOL, stub));
        DraftTestKit.signIn(DraftTestKit.user(DraftTestKit.ACTOR));
        try {
            ToolExecutionResult result = harness.callDraft(DraftTestKit.validArgs());

            assertThat(result.reasonCode()).isEqualTo(ToolReasonCode.TOOL_SIDE_EFFECT_FORBIDDEN);
            assertThat(stub.calls()).isZero();
            assertThat(harness.catalog().isWriteAdmitted(DraftTestKit.TOOL)).isFalse();
            // 只读六枚不受影响（prod 关的是写面，不是工具面本身）
            assertThat(harness.catalog().get("search_fault_manual")
                    .sideEffect()).isEqualTo(ToolSideEffect.NONE);
        } finally {
            DraftTestKit.signOut();
        }
    }

    // ==================== 身份缺失（写面比读面更严） ====================

    @Test
    @DisplayName("T2-4 未登录：TOOL_DENIED_CONTEXT 且端口零调用（写面不因放行配置而绕过身份门）")
    void anonymousDeniedBeforePort() {
        DraftTestKit.CountingExecutor stub = new DraftTestKit.CountingExecutor(List::of, null);
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false, Map.of(DraftTestKit.TOOL, stub));
        DraftTestKit.signOut();

        ToolExecutionResult result = harness.callDraft(DraftTestKit.validArgs());

        assertThat(result.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(result.reasonCode()).isEqualTo(ToolReasonCode.TOOL_DENIED_CONTEXT);
        assertThat(stub.calls()).isZero();
    }

    // ==================== 白名单脱节（F24 同型负向） ====================

    @Test
    @DisplayName("T2-5 配置白名单越出 Java 权威集：启动配置校验与目录对账双向都拒")
    void whitelistDriftFailsClosed() {
        ToolProperties rogue = DraftTestKit.writeProperties(true, List.of("create_ticket_update"));
        IllegalStateException config = assertThrows(IllegalStateException.class, rogue::requireValid);
        assertThat(config.getMessage()).contains("TOOL_CONFIG_INVALID");

        ToolProperties empty = DraftTestKit.writeProperties(true, List.of());
        assertThat(assertThrows(IllegalStateException.class, empty::requireValid).getMessage())
                .contains("write-allowed-tools");

        // 目录侧对账：白名单里的名字在目录内不存在或非写 → 装载期拒
        ToolProperties notInCatalog = DraftTestKit.writeProperties(true, List.of("search_fault_manual"));
        assertThat(assertThrows(IllegalStateException.class, () -> new ToolCatalog(
                new ToolCatalogLoader().load(), notInCatalog, false)).getMessage())
                .contains("TOOL_CATALOG_REJECTED");
    }

    @Test
    @DisplayName("T2-6 含写条目的 catalog 在 allow-write=false 下仍能装载（服务不因声明而拒绝启动）")
    void writeEntryPresentStillLoads() {
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load(),
                DraftTestKit.writeProperties(false, List.of()), false);

        assertThat(catalog.names()).contains(DraftTestKit.TOOL);
        assertThat(catalog.isWriteAdmitted(DraftTestKit.TOOL)).isFalse();
        assertThat(catalog.writeAdmittedTools()).isEmpty();
    }

    // ==================== 参数门优先于写面（§9.4-6 顺序证据） ====================

    @Test
    @DisplayName("T2-7 参数非法先于写面判定？否——G2 在 G1 之后，故非法参数落 ARGS_INVALID 且不触端口")
    void argumentGatePrecedesExecution() {
        DraftTestKit.CountingExecutor stub = new DraftTestKit.CountingExecutor(List::of, null);
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false, Map.of(DraftTestKit.TOOL, stub));
        DraftTestKit.signIn(DraftTestKit.user(DraftTestKit.ACTOR));
        try {
            Map<String, Object> missingTime = DraftTestKit.validArgs();
            missingTime.remove("faultOccurredAt");
            assertThat(harness.callDraft(missingTime).reasonCode())
                    .isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);

            Map<String, Object> unknownField = DraftTestKit.validArgs();
            unknownField.put("userId", "somebody-else");
            assertThat(harness.callDraft(unknownField).reasonCode())
                    .isEqualTo(ToolReasonCode.TOOL_ARGS_UNKNOWN_FIELD);

            Map<String, Object> tooLong = DraftTestKit.validArgs();
            tooLong.put("symptomSummary", "字".repeat(513));
            assertThat(harness.callDraft(tooLong).reasonCode())
                    .isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);

            Map<String, Object> badCode = DraftTestKit.validArgs();
            badCode.put("faultCode", "e0501-lower");
            assertThat(harness.callDraft(badCode).reasonCode())
                    .isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);

            // 日历非法但 pattern 合法——若 G1 无 format 分支，这条会一路走到端口再抛（落 ERROR）
            Map<String, Object> fakeDay = DraftTestKit.validArgs();
            fakeDay.put("faultOccurredAt", "2026-02-30T10:00:00");
            assertThat(harness.callDraft(fakeDay).reasonCode())
                    .isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);

            assertThat(stub.calls()).isZero();
        } finally {
            DraftTestKit.signOut();
        }
    }

    @Test
    @DisplayName("T2-8 未注册写名：G0 写语义启发式即拒（未动 WRITE_VERBS，§13-10）")
    void unregisteredWriteNameRejected() {
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false, Map.of());

        assertThat(harness.call("create_ticket_update", Map.of()).reasonCode())
                .isEqualTo(ToolReasonCode.TOOL_SIDE_EFFECT_FORBIDDEN);
        assertThat(harness.call("query_ticket_but_wrong", Map.of()).reasonCode())
                .isEqualTo(ToolReasonCode.TOOL_UNKNOWN);
    }

    // ==================== 装载期结构负向臂（本代新增校验的证明） ====================

    @Test
    @DisplayName("T2-9 R3 条目仍拒载且文案逐字不变（KP01 配对零改动）")
    void r3EntryStillRejectedWithSameMessage() {
        ToolCatalogLoader.LoadedCatalog loaded = new ToolCatalogLoader().load();
        ObjectNode root = loaded.root().deepCopy();
        JsonNode draft = root.withArray("tools").get(6);
        ((ObjectNode) draft).put("riskLevel", "R3_WRITE_FORBIDDEN");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> new ToolCatalog(new ToolCatalogLoader.LoadedCatalog(root, loaded.matrix(),
                        loaded.schemas(), loaded.schemaSha256(), loaded.catalogSha256()),
                        DraftTestKit.admittedProperties(), false));
        assertThat(failure.getMessage())
                .isEqualTo("TOOL_CATALOG_REJECTED: R3/DB_WRITE 工具禁止注册: create_ticket_draft");
    }

    @Test
    @DisplayName("T2-10 R4 与 DB_WRITE 必须成对：只改 sideEffect=NONE 即拒载（禁「标写风险当只读」）")
    void r4MustPairWithDbWrite() {
        ToolCatalogLoader.LoadedCatalog loaded = new ToolCatalogLoader().load();
        ObjectNode root = loaded.root().deepCopy();
        ((ObjectNode) root.withArray("tools").get(6)).put("sideEffect", "NONE");

        assertThat(assertThrows(IllegalStateException.class,
                () -> new ToolCatalog(new ToolCatalogLoader.LoadedCatalog(root, loaded.matrix(),
                        loaded.schemas(), loaded.schemaSha256(), loaded.catalogSha256()),
                        DraftTestKit.admittedProperties(), false)).getMessage())
                .contains("写风险级与副作用声明不成对");
    }

    @Test
    @DisplayName("T2-11 白名单外的 DB_WRITE 条目：装载期即拒（Java 权威集是上界）")
    void writeToolOutsideJavaWhitelistRejectedAtLoad() {
        ToolCatalogLoader.LoadedCatalog loaded = new ToolCatalogLoader().load();
        ObjectNode root = loaded.root().deepCopy();
        ((ObjectNode) root.withArray("tools").get(6)).put("toolName", "approve_ticket");

        assertThat(assertThrows(IllegalStateException.class,
                () -> new ToolCatalog(new ToolCatalogLoader.LoadedCatalog(root, loaded.matrix(),
                        loaded.schemas(), loaded.schemaSha256(), loaded.catalogSha256()),
                        DraftTestKit.admittedProperties(), false)).getMessage())
                .contains("写工具不在 Java 权威白名单");
    }

    @Test
    @DisplayName("T2-12 单参构造版＝fail-closed 等价物：未授权装载必拒写面（既有负向臂零改动）")
    void singleArgConstructorStaysFailClosed() {
        ToolCatalog legacy = new ToolCatalog(new ToolCatalogLoader().load());

        assertThat(legacy.isWriteAdmitted(DraftTestKit.TOOL)).isFalse();
        assertThat(legacy.writeAdmittedTools()).isEmpty();
        assertThat(legacy.names()).hasSize(7);
        assertThat(legacy.byRisk(ToolRiskLevel.R4_WRITE_SCOPED))
                .extracting(spec -> spec.toolName()).containsExactly(DraftTestKit.TOOL);
    }
}
