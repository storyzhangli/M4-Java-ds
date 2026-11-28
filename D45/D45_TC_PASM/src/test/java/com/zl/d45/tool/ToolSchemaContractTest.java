package com.zl.d45.tool;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Schema 三方对账（G-3 核心门）：适配器 @Tool/@ToolParam 注解面 ↔ 手写 *.schema.json ↔ 目录。
 *
 * <p>实现说明：本机依赖闭包缺 victools jsonschema-generator（Spring AI 1.1.8 反射生成
 * inputSchema 的运行时件），MethodToolCallbackProvider 离线不可用——已登记为 D46 真实
 * 模型轮的前置风险。此处用等效纯反射路径（-parameters 编译旗标实测开启，参数名保留在
 * 字节码），对账语义与 MethodToolCallbackProvider 的生成输入完全同源：
 * properties=形参名集、required=非 required=false 形参集、description=@Tool/@ToolParam 原文。</p>
 */
class ToolSchemaContractTest {

    private final ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());

    private record AnnotatedTool(String name, String description,
                                 Map<String, String> paramDescriptions,
                                 Set<String> requiredParams) {
    }

    /** 反射提取适配器上的 @Tool 方法契约面（与 Spring 生成器的输入件一致）。 */
    private static AnnotatedTool extract(Class<?> adapterClass) {
        Method target = null;
        for (Method m : adapterClass.getDeclaredMethods()) {
            if (m.isAnnotationPresent(Tool.class)) {
                target = m;
                break;
            }
        }
        assertNotNull(target, adapterClass.getSimpleName() + " 应含唯一 @Tool 方法");
        Tool tool = target.getAnnotation(Tool.class);
        Map<String, String> descs = new HashMap<>();
        Set<String> required = new HashSet<>();
        for (Parameter p : target.getParameters()) {
            ToolParam tp = p.getAnnotation(ToolParam.class);
            assertNotNull(tp, "参数缺 @ToolParam: " + p.getName());
            descs.put(p.getName(), tp.description());
            if (tp.required()) {
                required.add(p.getName());
            }
        }
        return new AnnotatedTool(tool.name(), tool.description(), descs, required);
    }

    private void assertTriplet(Class<?> adapterClass) {
        AnnotatedTool at = extract(adapterClass);
        ToolDefinitionSpec spec = catalog.get(at.name());
        assertNotNull(spec, "注解工具名未注册进目录: " + at.name());
        JsonNode schema = catalog.schemaOf(at.name());

        // 1) 名称逐字（catalog ↔ @Tool）
        assertEquals(spec.toolName(), at.name());

        // 2) 描述逐字（catalog ↔ schema ↔ @Tool 三点一线）
        assertEquals(schema.path("description").asText(), spec.description());
        assertEquals(at.description(), schema.path("description").asText(),
                at.name() + ": @Tool description 与 schema 漂移");

        // 3) properties 键集 = 形参名集（-parameters 字节码面）
        Set<String> schemaProps = new HashSet<>();
        schema.path("properties").fieldNames().forEachRemaining(schemaProps::add);
        assertEquals(schemaProps, at.paramDescriptions().keySet(), at.name() + ": 属性键集漂移");

        // 4) required 集 = 非 required=false 形参集
        Set<String> schemaRequired = new HashSet<>();
        schema.path("required").forEach(n -> schemaRequired.add(n.asText()));
        assertEquals(schemaRequired, at.requiredParams(), at.name() + ": required 集漂移");

        // 5) 逐参数 description 一致（模型可读面=契约冻结面）
        for (Map.Entry<String, String> e : at.paramDescriptions().entrySet()) {
            assertEquals(schema.path("properties").path(e.getKey()).path("description").asText(),
                    e.getValue(), at.name() + "." + e.getKey() + ": 参数描述漂移");
        }
    }

    @Test
    @DisplayName("search_fault_manual：注解/schema/目录 三方等构")
    void manualTriplet() {
        assertTriplet(com.zl.d45.tool.adapter.KnowledgeManualSearchAdapter.class);
    }

    @Test
    @DisplayName("get_device_status：三方等构")
    void equipmentTriplet() {
        assertTriplet(com.zl.d45.tool.adapter.SessionScopedEquipmentAdapter.class);
    }

    @Test
    @DisplayName("query_ticket：三方等构（UNAVAILABLE 面契约同纪律）")
    void ticketTriplet() {
        assertTriplet(com.zl.d45.tool.adapter.DisabledTicketQueryAdapter.class);
    }

    @Test
    @DisplayName("query_spare_part：三方等构 + 目录=4 工具全对齐（无漏注册）")
    void spareTripletAndCoverage() {
        assertTriplet(com.zl.d45.tool.adapter.DisabledSparePartQueryAdapter.class);
        Set<String> annotated = Set.of(
                extract(com.zl.d45.tool.adapter.KnowledgeManualSearchAdapter.class).name(),
                extract(com.zl.d45.tool.adapter.SessionScopedEquipmentAdapter.class).name(),
                extract(com.zl.d45.tool.adapter.DisabledTicketQueryAdapter.class).name(),
                extract(com.zl.d45.tool.adapter.DisabledSparePartQueryAdapter.class).name());
        assertEquals(catalog.names(), annotated, "注解面与目录注册面必须恒等");
    }
}
