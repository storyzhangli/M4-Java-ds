package com.zl.d51.tool.draft;

import com.zl.d51.tool.ToolExecutionResult;
import com.zl.d51.tool.ToolReasonCode;
import com.zl.d51.tool.ToolRiskLevel;
import com.zl.d51.tool.ToolSideEffect;
import com.zl.d51.tool.ToolStatus;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T8 只读面回归族（D51任务书 §9.1 T8、§12 P7）。
 *
 * <p><b>基线口径须先声明</b>：D51 骨架 {@code src/test} 实测继承用例数为 0（本代首基线），
 * 故不存在「移植 D50 用例全绿」这一证据形态。本代把「只读面零变化」拆成两条可独立复核的判据：
 * ① 契约字节等值——六枚既有 schema 与 {@code D50/D50_TSAID} 同名件逐字节 SHA-256 相等；
 * ② 行为四态不变——正/负/权限/空结果在本代装配基座上的状态与原因码仍落在既有集合内，
 * 且写面接入未改变只读路径的闸序与台账形状。</p>
 *
 * <p>基线目录缺失时本族记 SKIPPED（NOT RUN），禁把「文件不在」写成「回归通过」。</p>
 */
class TicketDraftReadOnlyRegressionTest {

    private static final List<String> READ_ONLY_TOOLS = List.of("search_fault_manual",
            "get_device_status", "query_ticket", "get_ticket_detail", "query_spare_part",
            "get_spare_part_stock");

    @TempDir
    Path tmp;

    /** 跨代基线定位：{@code M4-Java-ds/D50/D50_TSAID/src/main/resources/tool-catalog/schema}。 */
    private static Path d50SchemaDir() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++, dir = dir.getParent()) {
            Path candidate = dir.resolve("D50").resolve("D50_TSAID")
                    .resolve("src").resolve("main").resolve("resources")
                    .resolve("tool-catalog").resolve("schema");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static String sha256(Path file) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(Files.readAllBytes(file)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用（JDK 必备算法，此路不通即环境异常）", e);
        }
    }

    @Test
    @DisplayName("T8-1 六枚只读 schema 与 D50 同名件逐字节等值（只读契约面零改动）")
    void readOnlySchemasByteIdenticalToBaseline() throws IOException {
        Path baseline = d50SchemaDir();
        Assumptions.assumeTrue(baseline != null, "D50 基线目录缺失 → 本判据 NOT RUN");
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath()
                .resolve("src").resolve("main").resolve("resources")
                .resolve("tool-catalog").resolve("schema");
        for (String tool : READ_ONLY_TOOLS) {
            String name = tool + ".schema.json";
            Path before = baseline.resolve(name);
            Assumptions.assumeTrue(Files.isRegularFile(before), name + " 基线缺失 → NOT RUN");
            assertThat(sha256(current.resolve(name)))
                    .as("%s 必须与 D50 基线逐字节相同", name)
                    .isEqualTo(sha256(before));
        }
    }

    @Test
    @DisplayName("T8-2 写面新增未污染只读声明：六枚 sideEffect 仍全为 NONE，riskLevel 无 R4")
    void readOnlyDeclarationsUnchanged() {
        var catalog = DraftTestKit.harness(tmp, DraftTestKit.admittedProperties(), false,
                Map.of()).catalog();
        for (String tool : READ_ONLY_TOOLS) {
            var spec = catalog.get(tool);
            assertThat(spec.sideEffect()).as(tool + " 只读性").isEqualTo(ToolSideEffect.NONE);
            assertThat(spec.riskLevel()).as(tool + " 风险级禁被升到写面档")
                    .isNotEqualTo(ToolRiskLevel.R4_WRITE_SCOPED);
            assertThat(spec.maxResultItems()).as(tool + " 返回上限保持 5").isEqualTo(5);
            assertThat(spec.timeoutMillis()).isEqualTo(3000);
        }
    }

    @Test
    @DisplayName("T8-3 正向态不变：只读工具命中数据仍落 OK/TOOL_OK 且 resultCount 与视图一致")
    void positivePathUnchanged() throws IOException {
        List<Object> rows = List.of(Map.of("deviceId", DraftTestKit.DEVICE, "online", true));
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false,
                Map.of("get_device_status", new DraftTestKit.CountingExecutor(() -> rows, null)));
        DraftTestKit.signIn(DraftTestKit.user(DraftTestKit.ACTOR));
        try {
            ToolExecutionResult r = harness.call("get_device_status", Map.of("deviceId", DraftTestKit.DEVICE));
            assertThat(r.status()).isEqualTo(ToolStatus.OK);
            assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_OK);
            assertThat(r.items()).hasSize(1);
            assertThat(r.auditEntry().resultCount()).isEqualTo(1);
            // 实测 ToolCallLedgerEntry.sideEffect() 是 String（台账落 JSON 原形），非枚举
            assertThat(r.auditEntry().sideEffect()).isEqualTo("NONE");
        } finally {
            DraftTestKit.signOut();
        }
    }

    @Test
    @DisplayName("T8-4 空结果态不变：查得到但无行仍落 EMPTY，禁被写面改造洗成 DENIED/ERROR")
    void emptyResultStillEmpty() throws IOException {
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false,
                Map.of("get_device_status", new DraftTestKit.CountingExecutor(List::of, null)));
        DraftTestKit.signIn(DraftTestKit.user(DraftTestKit.ACTOR));
        try {
            ToolExecutionResult r = harness.call("get_device_status", Map.of("deviceId", DraftTestKit.DEVICE));
            assertThat(r.status()).isEqualTo(ToolStatus.EMPTY);
            assertThat(r.reasonCode()).isNotEqualTo(ToolReasonCode.TOOL_SIDE_EFFECT_FORBIDDEN);
        } finally {
            DraftTestKit.signOut();
        }
    }

    @Test
    @DisplayName("T8-5 异常态不变：数据不可用仍落 TOOL_DATA_UNAVAILABLE，禁伪装 EMPTY")
    void unavailableStillNotEmpty() throws IOException {
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false,
                Map.of("search_fault_manual", new DraftTestKit.CountingExecutor(null,
                        new com.zl.d51.tool.port.DataUnavailableException("语料库不可达"))));
        DraftTestKit.signIn(DraftTestKit.user(DraftTestKit.ACTOR));
        try {
            ToolExecutionResult r = harness.call("search_fault_manual", Map.of("query", "轴承"));
            assertThat(r.status()).isNotEqualTo(ToolStatus.EMPTY);
            assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_DATA_UNAVAILABLE);
        } finally {
            DraftTestKit.signOut();
        }
    }

    @Test
    @DisplayName("T8-6 参数面不变：白名单外字段仍 ARGS_INVALID，校验维度未被写面改造削弱")
    void argumentDefenseUnchanged() throws IOException {
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false,
                Map.of("get_ticket_detail", new DraftTestKit.CountingExecutor(List::of, null)));
        DraftTestKit.signIn(DraftTestKit.user(DraftTestKit.ACTOR));
        try {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("ticketRef", "TK-1");
            args.put("draftId", "DR-" + "3".repeat(32)); // 白名单外，且是写面新字段
            ToolExecutionResult r = harness.call("get_ticket_detail", args);
            assertThat(r.status()).isEqualTo(ToolStatus.ARGS_INVALID);
            assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_ARGS_UNKNOWN_FIELD);
        } finally {
            DraftTestKit.signOut();
        }
    }

    @Test
    @DisplayName("T8-7 权限面不变：身份缺失的只读调用仍走既有拒绝码，与写面共用同一 G3")
    void identityDefenseUnchanged() throws IOException {
        List<Object> rows = List.of(Map.of("ticketId", "TK-9", "status", "OPEN"));
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false,
                Map.of("get_device_status", new DraftTestKit.CountingExecutor(() -> rows, null)));
        DraftTestKit.signOut(); // 明确无身份上下文
        ToolExecutionResult r = harness.call("get_device_status", Map.of("deviceId", DraftTestKit.DEVICE));
        assertThat(r.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(r.reasonCode()).isIn(ToolReasonCode.TOOL_DENIED_CONTEXT,
                ToolReasonCode.TOOL_DENIED_SCOPE);
    }

    @Test
    @DisplayName("T8-8 写面开关对只读面无影响：allow-write=false 时只读四态照旧")
    void writeSwitchDoesNotTouchReadOnlySurface() throws IOException {
        List<Object> rows = List.of(Map.of("deviceId", DraftTestKit.DEVICE, "online", false));
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.writeProperties(false, List.of()), false,
                Map.of("get_device_status", new DraftTestKit.CountingExecutor(() -> rows, null),
                        DraftTestKit.TOOL, new DraftTestKit.CountingExecutor(
                                DraftTestKit.draftItems("DR-" + "4".repeat(32)), null)));
        DraftTestKit.signIn(DraftTestKit.user(DraftTestKit.ACTOR));
        try {
            assertThat(harness.call("get_device_status", Map.of("deviceId", DraftTestKit.DEVICE)).status())
                    .isEqualTo(ToolStatus.OK);
            assertThat(harness.callDraft(DraftTestKit.validArgs()).reasonCode())
                    .isEqualTo(ToolReasonCode.TOOL_SIDE_EFFECT_FORBIDDEN);
            assertThat(harness.ledgerLinesOf("get_device_status")).isEqualTo(1);
        } finally {
            DraftTestKit.signOut();
        }
    }

    @Test
    @DisplayName("T8-9 台账形状不变：只读行仍 21 键且不含写面新语义键")
    void ledgerShapeUnchanged() throws IOException {
        List<Object> rows = List.of(Map.of("query", "主轴温升", "hit", true));
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false,
                Map.of("search_fault_manual", new DraftTestKit.CountingExecutor(() -> rows, null)));
        DraftTestKit.signIn(DraftTestKit.user(DraftTestKit.ACTOR));
        try {
            harness.call("search_fault_manual", Map.of("query", "主轴温升"));
            String line = harness.ledgerLines().get(0);
            DraftTestKit.assertLedgerStillTwentyOneKeys(line);
            assertThat(line).contains("\"catalogVersion\":\"" + DraftTestKit.CATALOG_VERSION + "\"");
            assertThat(line).contains("\"sideEffect\":\"NONE\"");
        } finally {
            DraftTestKit.signOut();
        }
    }

    @Test
    @DisplayName("T8-10 生产 profile 下只读面照常工作（三闸之③只拦写）")
    void prodProfileBlocksOnlyWrite() throws IOException {
        List<Object> rows = List.of(Map.of("partRef", "SPARE-UNKNOWN", "qty", 3));
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), true,
                Map.of("get_spare_part_stock", new DraftTestKit.CountingExecutor(() -> rows, null),
                        DraftTestKit.TOOL, new DraftTestKit.CountingExecutor(
                                DraftTestKit.draftItems("DR-" + "5".repeat(32)), null)));
        DraftTestKit.signIn(DraftTestKit.user(DraftTestKit.ACTOR));
        try {
            assertThat(harness.call("get_spare_part_stock",
                    Map.of("partRef", "SPARE-UNKNOWN")).status())
                    .isEqualTo(ToolStatus.OK);
            assertThat(harness.callDraft(DraftTestKit.validArgs()).status())
                    .isEqualTo(ToolStatus.DENIED);
        } finally {
            DraftTestKit.signOut();
        }
    }

    @Test
    @DisplayName("T8-11 只读角色门不变：query_ticket 对普通用户仍落 TOOL_DENIED_ROLE（写面放行未洗白角色门）")
    void readOnlyRoleGateUnchanged() throws IOException {
        List<Object> rows = List.of(Map.of("deviceIdentifier", DraftTestKit.DEVICE,
                "ticketRef", "CAND-000000000001"));
        DraftTestKit.CountingExecutor stub = new DraftTestKit.CountingExecutor(() -> rows, null);
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false,
                Map.of("query_ticket", stub,
                        DraftTestKit.TOOL, new DraftTestKit.CountingExecutor(
                                DraftTestKit.draftItems("DR-" + "6".repeat(32)), null)));
        DraftTestKit.signIn(DraftTestKit.user(DraftTestKit.ACTOR)); // 普通用户
        try {
            ToolExecutionResult r = harness.call("query_ticket",
                    Map.of("deviceIdentifier", DraftTestKit.DEVICE));
            assertThat(r.status()).isEqualTo(ToolStatus.DENIED);
            assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_DENIED_ROLE);
            assertThat(stub.calls()).as("角色门前置，端口零调用（与 D50 结论同型）").isZero();
        } finally {
            DraftTestKit.signOut();
        }
    }

    @Test
    @DisplayName("T8-12 管理员下同型调用照旧放行（角色门未被写面改造改向）")
    void readOnlyRoleGateStillPassesAdmin() throws IOException {
        List<Object> rows = List.of(Map.of("deviceIdentifier", DraftTestKit.DEVICE,
                "ticketRef", "CAND-000000000002"));
        DraftTestKit.CountingExecutor stub = new DraftTestKit.CountingExecutor(() -> rows, null);
        DraftTestKit.Harness harness = DraftTestKit.harness(tmp,
                DraftTestKit.admittedProperties(), false, Map.of("query_ticket", stub));
        DraftTestKit.signIn(DraftTestKit.admin(DraftTestKit.ACTOR));
        try {
            assertThat(harness.call("query_ticket",
                    Map.of("deviceIdentifier", DraftTestKit.DEVICE)).status())
                    .isEqualTo(ToolStatus.OK);
            assertThat(stub.calls()).isEqualTo(1);
        } finally {
            DraftTestKit.signOut();
        }
    }
}
