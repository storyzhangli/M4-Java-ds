package com.zl.d50.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.zl.d50.common.ResultCode;
import com.zl.d50.tool.config.ToolRegistrationGuard;
import com.zl.d50.tool.web.ToolInvokeController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 需求①族：Schema 与契约一致性（任务书 §8.2-①A/①B）。
 *
 * <p>本族全部走<b>装载臂</b>——真 {@link ToolCatalog} 从 classpath 解析 v6 契约 +
 * 六 schema（构造期即跑三条结构守卫），禁只做磁盘文本比对（D49-E1 死路）。
 * 变异臂直接用篡改后的集合喂 {@link ToolRegistrationGuard#verify}，
 * 不靠"人为改坏 JSON 再装载"（会污染工作区，且 D49 已定"双臂验证不依赖真实文件篡改"）。</p>
 */
class ToolSchemaContractAlignmentTest {

    @AfterEach
    void signOut() {
        ToolTestKit.signOut();
    }

    // ==================== ①A 声明面等集 ====================

    @Test
    @DisplayName("①A-1 三方名集对账：catalog=@Tool=executors，差集双向为空")
    void a1_threeWayNameSetsMustBeEqual(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        Set<String> catalogNames = new HashSet<>(h.catalog().names());
        assertThat(catalogNames).containsExactlyInAnyOrderElementsOf(ToolTestKit.TOOLS);

        Set<String> wired = new HashSet<>(h.service().executorNames());
        assertThat(wired).isEqualTo(catalogNames);

        Set<String> annotated = new LinkedHashSet<>();
        for (String cls : List.of("com.zl.d50.tool.adapter.KnowledgeManualSearchAdapter",
                "com.zl.d50.tool.adapter.SessionDerivedEquipmentAdapter",
                "com.zl.d50.tool.adapter.SessionDerivedTicketAdapter",
                "com.zl.d50.tool.adapter.TableOrDocSourcedSparePartAdapter",
                "com.zl.d50.tool.adapter.DisabledSparePartQueryAdapter",
                "com.zl.d50.tool.adapter.DisabledTicketQueryAdapter")) {
            for (Method m : Class.forName(cls).getDeclaredMethods()) {
                org.springframework.ai.tool.annotation.Tool t =
                        m.getAnnotation(org.springframework.ai.tool.annotation.Tool.class);
                if (t != null && !t.name().isBlank()) {
                    annotated.add(t.name());
                }
            }
        }
        assertThat(annotated).isEqualTo(catalogNames);
    }

    @Test
    @DisplayName("①A-2 allowedFields ↔ schema.properties 双向等集（装载期守卫，六工具逐个）")
    void a2_whitelistMustEqualSchemaProperties() throws Exception {
        ToolCatalog catalog = loadedCatalog();
        JsonNode root = new ToolCatalogLoader().load().root();
        List<String> checked = new ArrayList<>();
        for (JsonNode tool : root.path("tools")) {
            String name = tool.path("toolName").asText();
            Set<String> allowed = new HashSet<>();
            tool.path("allowedFields").forEach(n -> allowed.add(n.asText()));
            Set<String> properties = new HashSet<>();
            catalog.schemaOf(name).path("properties").fieldNames().forEachRemaining(properties::add);
            assertThat(allowed).as("%s 白名单与 schema 属性集必须等集", name).isEqualTo(properties);
            checked.add(name);
        }
        assertThat(checked).hasSize(6);
    }

    @Test
    @DisplayName("①A-3 requiredFields ↔ schema.required 等集，且必填缺失必被拒")
    void a3_requiredAlignmentMustBeEnforced(@TempDir Path tmp) throws Exception {
        JsonNode root = new ToolCatalogLoader().load().root();
        int withRequired = 0;
        for (JsonNode tool : root.path("tools")) {
            String name = tool.path("toolName").asText();
            Set<String> declared = new HashSet<>();
            tool.path("requiredFields").forEach(n -> declared.add(n.asText()));
            Set<String> inSchema = new HashSet<>();
            loadedCatalog().schemaOf(name).path("required").forEach(n -> inSchema.add(n.asText()));
            assertThat(declared).as("%s required 两侧不等", name).isEqualTo(inSchema);
            if (!declared.isEmpty()) {
                withRequired++;
            }
        }
        assertThat(withRequired).as("至少 search_fault_manual/get_ticket_detail/get_spare_part_stock 有必填")
                .isEqualTo(3);

        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_req"));
        // 真执行臂：抽掉必填字段必须被 G1 拒，而非静默当空值放过
        assertThat(h.call("get_ticket_detail", Map.of()).reasonCode())
                .isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);
        assertThat(h.call("search_fault_manual", Map.of("topK", 3)).reasonCode())
                .isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);
    }

    @Test
    @DisplayName("①A-4 oneOfGroups ≡ schema.oneOf 等价守卫：惰性键漂移必须拒载")
    void a4_oneOfGroupsMustMatchSchemaOneOf() throws Exception {
        ToolCatalog catalog = loadedCatalog();
        JsonNode root = new ToolCatalogLoader().load().root();
        int declaredGroups = 0;
        for (JsonNode tool : root.path("tools")) {
            JsonNode groups = tool.path("oneOfGroups");
            if (groups.isMissingNode() || groups.isEmpty()) {
                continue;
            }
            declaredGroups++;
            String name = tool.path("toolName").asText();
            JsonNode schemaOneOf = catalog.schemaOf(name).path("oneOf");
            assertThat(schemaOneOf.isArray()).as("%s schema 必须有 oneOf", name).isTrue();
            Set<String> declared = new HashSet<>();
            groups.forEach(g -> g.forEach(n -> declared.add(n.asText())));
            Set<String> enforced = new HashSet<>();
            schemaOneOf.forEach(b -> {
                JsonNode req = b.path("required");
                assertThat(req.size()).as("%s oneOf 分支必须是单例 required", name).isEqualTo(1);
                enforced.add(req.get(0).asText());
            });
            assertThat(declared).as("%s oneOfGroups 与 schema.oneOf 符号集不等", name).isEqualTo(enforced);
        }
        // 纠偏（见 evidence/D50/scan 重扫件）：任务书留痕 F13 记"6 工具 oneOfGroups 各 1"系
        // PowerShell 计数陷阱——@($_.oneOfGroups).Count 对缺失字段返回 1（@($null).Count==1）。
        // 实测只有 3 枚工具声明 XOR（get_device_status/query_ticket/query_spare_part），
        // 另 3 枚该字段根本不存在；两侧一致性由上方逐工具等集断言保证。
        assertThat(declaredGroups).as("实测 3 枚工具声明 XOR 组（非留痕件的 6/4）").isEqualTo(3);
    }

    @Test
    @DisplayName("①A-5 matrix.forbiddenFields ∩ allowedFields = ∅（身份字段不得同时可传又禁传）")
    void a5_forbiddenAndAllowedMustBeDisjoint() throws Exception {
        JsonNode matrix = new ToolCatalogLoader().load().matrix();
        JsonNode root = new ToolCatalogLoader().load().root();
        Map<String, Set<String>> allowedByName = new LinkedHashMap<>();
        for (JsonNode tool : root.path("tools")) {
            Set<String> s = new HashSet<>();
            tool.path("allowedFields").forEach(n -> s.add(n.asText()));
            allowedByName.put(tool.path("toolName").asText(), s);
        }
        int rows = 0;
        for (JsonNode row : matrix.path("rows")) {
            String tool = row.path("toolName").asText();
            Set<String> forbidden = new HashSet<>();
            row.path("forbiddenFields").forEach(n -> forbidden.add(n.asText()));
            Set<String> allowed = allowedByName.get(tool);
            assertThat(allowed).as("matrix 行必须对应一个契约工具: %s", tool).isNotNull();
            Set<String> overlap = new HashSet<>(forbidden);
            overlap.retainAll(allowed);
            assertThat(overlap).as("%s 白名单与禁传集相交（自相矛盾）", tool).isEmpty();
            rows++;
        }
        assertThat(rows).isEqualTo(6);
    }

    @Test
    @DisplayName("①A-6 description 两侧逐字一致（契约描述=模型可读描述，禁口径漂移）")
    void a6_descriptionMustMatchSchemaVerbatim() throws Exception {
        ToolCatalog catalog = loadedCatalog();
        JsonNode root = new ToolCatalogLoader().load().root();
        for (JsonNode tool : root.path("tools")) {
            String name = tool.path("toolName").asText();
            assertThat(tool.path("description").asText())
                    .as("%s catalog.description 与 schema.description 必须逐字相等", name)
                    .isEqualTo(catalog.schemaOf(name).path("description").asText());
            assertThat(tool.path("description").asText().length())
                    .as("%s description 长度受 200 字构造期硬约束（D49-E1 同源）", name)
                    .isLessThanOrEqualTo(200);
        }
    }

    @Test
    @DisplayName("①A-7 登记不修：maxArgLength 与 schema maxLength 存在两套口径（D-09 张力，本轮禁改）")
    void a7_documentedTensionMustStayUntilRuled(@TempDir Path tmp) throws Exception {
        JsonNode root = new ToolCatalogLoader().load().root();
        Map<String, Integer> catalogLimits = new LinkedHashMap<>();
        for (JsonNode tool : root.path("tools")) {
            catalogLimits.put(tool.path("toolName").asText(), tool.path("maxArgLength").asInt());
        }
        // 裁决 D-09：catalog 全局上限（128/200）与 schema 字段级上限（64/32/17…）并存，
        // 本轮不动契约数字，只把它钉成"已知张力"断言——有人悄悄改任一侧即红。
        assertThat(catalogLimits.get("search_fault_manual")).isEqualTo(200);
        assertThat(catalogLimits.get("get_ticket_detail")).isEqualTo(128);
        assertThat(catalogLimits.get("get_spare_part_stock")).isEqualTo(128);

        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_tension"));
        // 生效面必是"两者取严"：字段级 32 先拒，全局 128 不背锅
        ToolExecutionResult r = h.call("get_spare_part_stock", Map.of("partRef", "TBL-" + "9".repeat(40) + "#1"));
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);
        assertThat(r.status()).isEqualTo(ToolStatus.ARGS_INVALID);
    }

    // ==================== ①B 守卫与封闭集 ====================

    @Test
    @DisplayName("①B-1 注册守卫合法臂全绿 + 三类变异臂必抛（守卫自身不带病）")
    void b1_registrationGuardBothArms() {
        Set<String> catalogNames = new LinkedHashSet<>(ToolTestKit.TOOLS);
        Map<String, Integer> ok = new LinkedHashMap<>();
        for (String n : ToolTestKit.TOOLS) {
            ok.put(n, 1);
        }
        ToolRegistrationGuard.verify(catalogNames, catalogNames, ok); // 不抛即绿

        Map<String, Integer> dup = new LinkedHashMap<>(ok);
        dup.put("query_ticket", 2);
        assertThatThrownBy(() -> ToolRegistrationGuard.verify(catalogNames, catalogNames, dup))
                .as("已装配同名重复必须拒载").isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("同名重复");

        Set<String> extraWired = new LinkedHashSet<>(catalogNames);
        extraWired.remove("get_ticket_detail");
        assertThatThrownBy(() -> ToolRegistrationGuard.verify(catalogNames, extraWired, ok))
                .as("契约有而执行器未接线必须拒载（改 catalog 名不会静默放过）")
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("不等集");

        Map<String, Integer> ghost = new LinkedHashMap<>(ok);
        ghost.remove("query_spare_part");
        assertThatThrownBy(() -> ToolRegistrationGuard.verify(catalogNames, catalogNames, ghost))
                .as("契约声明但无 @Tool 实现面必须拒载").isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("无 @Tool 平铺实现面");

        Map<String, Integer> undeclared = new LinkedHashMap<>(ok);
        undeclared.put("delete_ticket", 1);
        assertThatThrownBy(() -> ToolRegistrationGuard.verify(catalogNames, catalogNames, undeclared))
                .as("@Tool 名不在契约内必须拒载").isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("不在契约内");
    }

    @Test
    @DisplayName("①B-2 装载臂：真 catalog 起得来，六 schema 全在，成功态 data 键数=11")
    void b2_loadingArmProducesElevenKeyData(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        for (String name : ToolTestKit.TOOLS) {
            assertThat(h.catalog().schemaOf(name)).as("%s schema 必须装载成功", name).isNotNull();
            assertThat(h.catalog().schemaSha256(name)).isNotBlank();
        }
        ToolTestKit.signIn(ToolTestKit.admin("u_load"));
        ToolExecutionResult r = h.call("search_fault_manual", ToolTestKit.VALID_ARGS.get("search_fault_manual"));
        assertThat(r.status()).isEqualTo(ToolStatus.EMPTY);
        assertThat(r.budgetOrNotEvaluated().budgetLimit()).isEqualTo(8);
        assertThat(r.budgetOrNotEvaluated().perTurn()).isEqualTo(1);

        // 真控制器臂（非文本比对）：成功态 data 必为 11 键，既有 8 键名与顺序逐字不变
        ToolInvokeController controller = new ToolInvokeController(h.service());
        var ok = controller.invoke(new ToolInvocationRequest("search_fault_manual",
                ToolTestKit.CATALOG_VERSION, ToolTestKit.VALID_ARGS.get("search_fault_manual"), false));
        assertThat(ok.getCode()).isEqualTo(ResultCode.SUCCESS.getCode());
        @SuppressWarnings("unchecked")
        List<String> keys = new ArrayList<>(((Map<String, Object>) ok.getData()).keySet());
        assertThat(keys).hasSize(11)
                .containsExactly("toolName", "status", "reasonCode", "items", "totalCount",
                        "elapsedMillis", "timeoutMillis", "traceId",
                        "budgetUsed", "budgetLimit", "perTurn");

        // 既有语义钉死：拒绝态 Result.fail 丢 data（data=null）→ 预算信息只在 message，
        // 禁为塞三字段改坏既有拒绝响应面（④B 越权响应零变化）
        var denied = controller.invoke(new ToolInvocationRequest("get_ticket_detail",
                ToolTestKit.CATALOG_VERSION, Map.of(), false)); // 缺必填 ticketRef
        assertThat(denied.getCode()).isEqualTo(4001);
        assertThat(denied.getData())
                .as("拒绝态 data 恒 null（本轮未动此面，预算信息只进 message）").isNull();
    }

    @Test
    @DisplayName("①B-3 参数校验八维逐项生效（未知字段/null/必填/oneOf/类型/pattern/min-max/enum）")
    void b3_allEightValidationDimensionsEnforced(@TempDir Path tmp) throws Exception {
        ToolTestKit.Harness h = ToolTestKit.harness(tmp);
        ToolTestKit.signIn(ToolTestKit.admin("u_eight"));

        ToolExecutionResult unknownField = h.call("query_ticket",
                Map.of("deviceIdentifier", "DV-50-1", "role", "ADMIN"));
        assertThat(unknownField.reasonCode()).as("维度1 未知字段").isEqualTo(ToolReasonCode.TOOL_ARGS_UNKNOWN_FIELD);

        Map<String, Object> nullVal = new LinkedHashMap<>();
        nullVal.put("deviceIdentifier", null);
        assertThat(h.call("query_ticket", nullVal).reasonCode())
                .as("维度2 null 值").isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);

        assertThat(h.call("get_ticket_detail", Map.of()).reasonCode())
                .as("维度3 必填缺失").isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);

        assertThat(h.call("get_device_status", Map.of("faultCode", "E01")).reasonCode())
                .as("维度4 oneOf：两个分支都不满足").isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);
        assertThat(h.call("get_device_status",
                Map.of("deviceId", "DV-50-1", "deviceModel", "CNC-850")).reasonCode())
                .as("维度4 oneOf：两分支同时命中亦拒").isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);

        assertThat(h.call("search_fault_manual", Map.of("query", "过热", "topK", "3")).reasonCode())
                .as("维度5 类型（string 冒充 integer）").isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);

        assertThat(h.call("get_ticket_detail", Map.of("ticketRef", "CAND-ZZZZZZZZZZZZ")).reasonCode())
                .as("维度6 pattern（非 hex）").isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);

        assertThat(h.call("search_fault_manual", Map.of("query", "过热", "topK", 99)).reasonCode())
                .as("维度7 maximum：拒绝而非截断").isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);
        assertThat(h.call("search_fault_manual", Map.of("query", "过", "topK", 3)).reasonCode())
                .as("维度7 minLength").isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);

        assertThat(h.call("query_ticket",
                Map.of("deviceIdentifier", "DV-50-1", "category", "NOT_A_CATEGORY")).reasonCode())
                .as("维度8 enum（全契约仅 1 处 enum）").isEqualTo(ToolReasonCode.TOOL_ARGS_INVALID);

    }
    @Test
    @DisplayName("①B-4 封闭枚举零改动：12/7/3/4（本轮禁扩码，ToolStatus 恒 7 含 ERROR）")
    void b4_closedSetsMustBeUnchanged() throws Exception {
        assertThat(ToolReasonCode.values()).hasSize(12);
        assertThat(ToolStatus.values()).as("前代记忆记 6 值系漏计无逗号末位 ERROR，实测 7").hasSize(7);
        assertThat(ToolRiskLevel.values()).hasSize(3);
        assertThat(ToolSideEffect.values()).hasSize(4);
        // 可注册值仍是 2/3（R3 与 DB_WRITE 只存分类学、注册期即拒）
        assertThat(ToolBudgetPolicyVisible.toolNamesWithR3Rejected()).isEqualTo(0);
    }

    @Test
    @DisplayName("①B-5 契约版本仍 v6 且 module 已纠为本代目录（KP01 禁 bump，A2 仅纠 module）")
    void b5_versionFrozenModuleCorrected() throws Exception {
        JsonNode root = new ToolCatalogLoader().load().root();
        assertThat(root.path("catalogVersion").asText()).isEqualTo("v6");
        assertThat(root.path("module").asText())
                .isEqualTo("D50/" + Path.of(System.getProperty("user.dir")).getFileName().toString());

        assertThat(root.path("policy").path("retryPolicy").asText()).isEqualTo("NONE");
        assertThat(root.path("policy").path("writeToolsRegistered").asInt()).isZero();
        assertThat(root.path("policy").path("gates")).hasSize(4);
    }

    /** 判定辅助件：R3/DB_WRITE 在注册期即拒，故 catalog 里可注册工具名中不该出现它们。 */
    static final class ToolBudgetPolicyVisible {
        static int toolNamesWithR3Rejected() throws Exception {
            ToolCatalog catalog = loadedCatalog();
            int bad = 0;
            for (ToolDefinitionSpec spec : catalog.list()) {
                if (spec.riskLevel() == ToolRiskLevel.R3_WRITE_FORBIDDEN
                        || spec.sideEffect() == ToolSideEffect.DB_WRITE) {
                    bad++;
                }
            }
            return bad;
        }
    }

    private static ToolCatalog loadedCatalog() throws Exception {
        return new ToolCatalog(new ToolCatalogLoader().load());
    }
}
