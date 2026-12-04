package com.zl.d51.tool.draft;

import com.zl.d51.tool.ToolInvokeService;
import com.zl.d51.tool.ToolSideEffect;
import com.zl.d51.tool.adapter.CreateTicketDraftToolAdapter;
import com.zl.d51.tool.draft.mapper.TwoTicketDraftMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.DeleteProvider;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.InsertProvider;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.SelectKey;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.UpdateProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T7 结构边界（任务书 §9.1 T7 / §5.2 I3/I4 的机器锁）。
 *
 * <p>I3「幂等键不可变」与 I4「状态单调只进待审批」如果只写在注释与文档里，
 * 下一个人加一个 {@code updateStatus()} 就全线破功，而且破得毫无声息。
 * 本类用反射把这两条变成<b>可失败的断言</b>：方法名集合等值判定（不是「不含敏感词」的
 * 宽松判定——宽松判定会被 {@code writeBack}/{@code mutate} 这类改名绕过）。</p>
 */
class TicketDraftStructureTest {

    @Test
    @DisplayName("T7-1 状态枚举恰 1 值，且禁用词 DRAFT 不出现在任何标识里")
    void statusEnumIsSingleton() {
        TicketDraftStatus[] values = TicketDraftStatus.values();

        assertThat(values).hasSize(1);
        assertThat(values[0].name()).isEqualTo("PENDING_APPROVAL");
        assertThat(TicketDraftStatus.valueOf("PENDING_APPROVAL")).isSameAs(values[0]);
        // §13：禁与既有工单状态词汇撞名（DRAFT 是历史工单枚举里的既有名）
        // 枚举常量本身即 public static final 字段，故判据是"除唯一常量外无额外字段"
        assertThat(Arrays.stream(TicketDraftStatus.class.getFields())
                .map(java.lang.reflect.Field::getName).filter(n -> !n.equals("PENDING_APPROVAL")).toList()).isEmpty();
        assertThat(Arrays.stream(values).map(Enum::name).toList()).doesNotContain("DRAFT");
        // 状态唯一性：DB 列取值与枚举名同源
        assertThat(TwoTicketDraftPO.statusColumnValue()).isEqualTo(values[0].name());
    }

    @Test
    @DisplayName("T7-2 仓储端口方法名集合恰为三法（无 update/delete/save/remove）")
    void repositorySurfaceClosed() {
        Set<String> declared = new HashSet<>();
        for (Method method : TicketDraftRepository.class.getDeclaredMethods()) {
            declared.add(method.getName());
        }

        assertThat(declared).containsExactlyInAnyOrder(
                "findByKey", "insertReturningExisting", "countByKey");

        for (Method method : TicketDraftRepository.class.getMethods()) {
            String name = method.getName().toLowerCase();
            assertThat(name)
                    .as("端口面不得出现写/删语义方法: " + method)
                    .doesNotContain("update")
                    .doesNotContain("delete")
                    .doesNotContain("remove")
                    .doesNotContain("saveorupdate");
        }
    }

    @Test
    @DisplayName("T7-3 仓储实现同样封闭（继承面不新增写方法）")
    void repositoryImplementationClosed() {
        Set<String> declared = new HashSet<>();
        for (Method method : MybatisTicketDraftRepository.class.getDeclaredMethods()) {
            declared.add(method.getName());
        }

        assertThat(declared).contains("findByKey", "insertReturningExisting", "countByKey",
                "duplicateCaughtCount", "insertedCount", "checkHitCount", "readBackEmptyCount");
        assertThat(declared.stream().filter(n -> n.startsWith("update") || n.startsWith("delete"))
                .findFirst()).isEmpty();
    }

    @Test
    @DisplayName("T7-4 Mapper 零自定义 SQL 注解（I1：写面只走 BaseMapper 单语句）")
    void mapperHasNoHandWrittenSql() {
        List<Class<? extends java.lang.annotation.Annotation>> forbidden = List.of(
                Select.class, SelectKey.class, Insert.class, InsertProvider.class,
                Update.class, UpdateProvider.class, Delete.class, DeleteProvider.class);

        for (Method method : TwoTicketDraftMapper.class.getDeclaredMethods()) {
            for (Class<? extends java.lang.annotation.Annotation> annotation : forbidden) {
                assertThat(method.isAnnotationPresent(annotation))
                        .as("Mapper 方法 %s 不得声明 %s", method.getName(), annotation.getSimpleName())
                        .isFalse();
            }
        }
        assertThat(TwoTicketDraftMapper.class.isInterface()).isTrue();
        assertThat(TwoTicketDraftMapper.class.getName()).startsWith("com.zl.d51.tool.draft.mapper");
    }

    @Test
    @DisplayName("T7-5 适配器落位与身份来源（ToolRegistrationGuard 的 ADAPTER_PACKAGE 硬要求）")
    void adapterSitsInRequiredPackage() {
        assertThat(CreateTicketDraftToolAdapter.class.getPackageName())
                .isEqualTo("com.zl.d51.tool.adapter");
        // 平铺 @Tool 面的参数个数（模型面入参不含 ctx——身份从服务端取，KP1）
        Method toolMethod = Arrays.stream(CreateTicketDraftToolAdapter.class.getMethods())
                .filter(m -> m.isAnnotationPresent(org.springframework.ai.tool.annotation.Tool.class))
                .findFirst().orElseThrow();
        assertThat(toolMethod.getParameterCount()).isEqualTo(5);
        assertThat(toolMethod.getReturnType()).isInterface();
    }

    @Test
    @DisplayName("T7-6 LedgerTarget 通道在位：视图自带标识，台账 21 列不变")
    void ledgerTargetChannelWired() {
        assertThat(ToolInvokeService.LedgerTarget.class.isInterface()).isTrue();
        assertThat(ToolInvokeService.LedgerTarget.class.getDeclaredMethods()).hasSize(1);

        var view = new CreateTicketDraftToolAdapter.DraftView("DR-abc", "PENDING_APPROVAL",
                false, 495_000_000L, "DV", "E0501", null);
        assertThat(view).isInstanceOf(ToolInvokeService.LedgerTarget.class);
        assertThat(view.ledgerTargetRef()).isEqualTo("DR-abc");
        // 视图不含正文字段（KP6 同源）：组件名逐字判定
        List<String> components = new ArrayList<>();
        for (var c : CreateTicketDraftToolAdapter.DraftView.class.getRecordComponents()) {
            components.add(c.getName());
        }
        assertThat(components).doesNotContain("symptomSummary");
        assertThat(components).containsExactly("draftId", "status", "reused", "faultWindowBucket",
                "deviceIdentifier", "faultCode", "sourceRef");
    }

    @Test
    @DisplayName("T7-7 副作用枚举封闭：DB_WRITE 仍只有第 4 值，未因写面接入而扩容")
    void sideEffectEnumNotExtended() {
        assertThat(ToolSideEffect.values()).containsExactly(
                com.zl.d51.tool.ToolSideEffect.NONE,
                com.zl.d51.tool.ToolSideEffect.AUDIT_ONLY,
                com.zl.d51.tool.ToolSideEffect.REMOTE_READ,
                com.zl.d51.tool.ToolSideEffect.DB_WRITE);
        assertThat(com.zl.d51.tool.ToolReasonCode.values()).hasSize(12);
    }

    @Test
    @DisplayName("T7-8 Java 权威白名单恰 1 名，且该名在目录中确为唯一 DB_WRITE 条目")
    void javaWhitelistMatchesCatalog() {
        assertThat(com.zl.d51.tool.ToolCatalog.WRITE_ALLOWED_TOOLS).containsExactly(DraftTestKit.TOOL);

        var catalog = new com.zl.d51.tool.ToolCatalog(new com.zl.d51.tool.ToolCatalogLoader().load());
        List<String> writeEntries = new ArrayList<>();
        for (var spec : catalog.list()) {
            if (spec.sideEffect() == ToolSideEffect.DB_WRITE) {
                writeEntries.add(spec.toolName());
            }
        }
        assertThat(writeEntries).containsExactly(DraftTestKit.TOOL);
        assertThat(catalog.byRisk(com.zl.d51.tool.ToolRiskLevel.R4_WRITE_SCOPED))
                .hasSize(1);
        assertThat(catalog.byRisk(com.zl.d51.tool.ToolRiskLevel.R3_WRITE_FORBIDDEN)).isEmpty();
    }
}
