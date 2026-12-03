package com.zl.d50.tool;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 0 缺陷前置（任务书 G-0 门禁：本代四项既有缺陷必须先跑出红再修）。
 *
 * <p>四项缺陷＝P0-1 契约 module 字段代际残留（D-02/A2）、P0-1b 全模块残留面收敛、
 * P0-2 {@code chainBudget()} 返回常量不读配置（D-06）、P0-3 {@code activeTrace} 死字段、
 * P0-4 工具面无任何并发/调用预算闸（F16 全净新增）。</p>
 *
 * <p><b>编译自洽纪律</b>：本件在 Phase 1 落码<b>之前</b>就必须可编译可运行（G-0 要求先红），
 * 故对新构件（{@code ToolBudgetGuard} 等）的一切引用一律走字符串反射，
 * 类/方法缺席即判红并给出缺陷号——禁为凑编译先把主码写进来（那是"先修后测"假序）。</p>
 *
 * <p>另附两枚 GREEN 基线锚（t6/t7）：契约名↔{@code @Tool} 声明名↔执行器键集三方对账，
 * 现况即绿，Phase 1 之后禁变红（①B-1 回归锁）。</p>
 */
class ToolBaselineDefectTest {

    /** 本轮真实模块目录名（user.dir＝模块根，surefire 工作目录实测）。 */
    private static String moduleDirName() {
        return Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize().getFileName().toString();
    }

    private static final List<String> CATALOG_TOOLS = List.of(
            "get_device_status", "get_spare_part_stock", "get_ticket_detail",
            "query_spare_part", "query_ticket", "search_fault_manual");

    private static final List<String> ADAPTER_CLASSES = List.of(
            "com.zl.d50.tool.adapter.KnowledgeManualSearchAdapter",
            "com.zl.d50.tool.adapter.SessionDerivedEquipmentAdapter",
            "com.zl.d50.tool.adapter.SessionDerivedTicketAdapter",
            "com.zl.d50.tool.adapter.TableOrDocSourcedSparePartAdapter",
            "com.zl.d50.tool.adapter.DisabledSparePartQueryAdapter",
            "com.zl.d50.tool.adapter.DisabledTicketQueryAdapter");

    // ==================== P0-1 / P0-1b 代际残留 ====================

    @Test
    @DisplayName("P0-1 RED：catalog.module 必须等于 D50/实际模块名（现残留 D50_ROQOSPI）")
    void p0_1_catalogModuleFieldMustMatchActualDirectory() throws Exception {
        var root = new ToolCatalogLoader().load().root();
        String actual = root.path("module").asText();
        String expected = "D50/" + moduleDirName();
        assertThat(actual)
                .as("F10/D-02：catalog module 残留前代代号，契约自述与磁盘目录不符（禁改 catalogVersion，仅改此行）")
                .isEqualTo(expected);
    }

    @Test
    @DisplayName("P0-1b RED：src/main 树 ROQOSPI 残留必须归零（实测现 1 文件 1 行）")
    void p0_1b_noPreviousGenerationCodeNameRemains() throws Exception {
        // 作用域限定 src/main：测试件按 §3-3 要求必须自带"已知值+变异臂"，
        // 含 ROQOSPI 字面量属合法夹具——扫全 src 会让守卫自身带病（前代 D48 的 D-17 同源教训）
        Path src = Path.of(System.getProperty("user.dir")).resolve("src/main");
        List<String> hits = new ArrayList<>();
        try (var walk = Files.walk(src)) {
            for (Path f : walk.filter(Files::isRegularFile).toList()) {
                String name = f.getFileName().toString();
                if (!name.endsWith(".java") && !name.endsWith(".json")
                        && !name.endsWith(".yml") && !name.endsWith(".xml")) {
                    continue;
                }
                String text = Files.readString(f);
                if (text.contains("ROQOSPI")) {
                    hits.add(src.relativize(f) + ":" + countOf(text, "ROQOSPI"));
                }
            }
        }
        assertThat(hits)
                .as("A2 授权范围＝1 文件 1 行；扩大即越界（D-02 纠正面极小，越界须熔断）")
                .isEmpty();
    }

    // ==================== P0-2 链预算声明未接线 ====================

    @Test
    @DisplayName("P0-2 RED：chainBudget() 必须读配置值而非返回常量（D-06/F17 消费点 0）")
    void p0_2_chainBudgetMustReadConfiguredProperties(@TempDir Path tmp) throws Exception {
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
        ToolInvokeService service = service(catalog, tmp);

        Class<?> guardType = budgetGuardType();      // 缺席即 AssertionError（P0-2/P0-4 同因）
        Object props = newConfig("com.zl.d50.tool.config.ToolProperties");
        invokeSetter(props, "setChainBudgetMillis", int.class, 7000);
        Object guard = newConfig2(guardType, props);
        attach(service, guardType, guard);

        assertThat(service.chainBudget().toMillis())
                .as("链预算唯一取值源=配置；返回常量=声明未接线（§7.2-③）")
                .isEqualTo(7000L);
    }

    // ==================== P0-3 死字段 ====================

    @Test
    @DisplayName("P0-3 RED：activeTrace 声明后 0 引用，必须清理（D-07/§4 禁清单新增死代码）")
    void p0_3_deadActiveTraceFieldMustBeRemoved() {
        Set<String> fields = new TreeSet<>();
        for (Field f : ToolInvokeService.class.getDeclaredFields()) {
            fields.add(f.getName());
        }
        assertThat(fields)
                .as("F23/D-07：Map 字段声明后全类引用 0＝死代码，本轮随预算闸一并清理")
                .doesNotContain("activeTrace");
    }

    // ==================== P0-4 无任何调用预算闸 ====================

    @Test
    @DisplayName("P0-4 RED：service 必须持有预算闸（并发/次数/链时三轴，F16 现全净新增）")
    void p0_4_serviceMustHoldBudgetGate() {
        boolean holdsGuard = false;
        for (Field f : ToolInvokeService.class.getDeclaredFields()) {
            if ("ToolBudgetGuard".equals(f.getType().getSimpleName())) {
                holdsGuard = true;
            }
        }
        boolean attachable = false;
        for (Method m : ToolInvokeService.class.getDeclaredMethods()) {
            if (m.getName().equals("attachBudgetGuard")) {
                attachable = true;
            }
        }
        assertThat(holdsGuard || attachable)
                .as("§7.2-②：预算闸须落在 service 内（执行器调用之前），非仅 yml 声明")
                .isTrue();
    }

    // ==================== GREEN 基线锚（Phase 1 后禁变红） ====================

    @Test
    @DisplayName("基线锚：catalog 声明名 ↔ @Tool 平铺声明名 双向等集（①A-1/①B-1 现况）")
    void anchor_catalogNamesMatchToolAnnotatedNames() throws Exception {
        var root = new ToolCatalogLoader().load().root();
        Set<String> declared = new LinkedHashSet<>();
        root.path("tools").forEach(n -> declared.add(n.path("toolName").asText()));
        assertThat(new TreeSet<>(declared)).isEqualTo(new TreeSet<>(CATALOG_TOOLS));

        Set<String> annotated = new LinkedHashSet<>();
        for (String cls : ADAPTER_CLASSES) {
            annotated.addAll(toolNamesOf(Class.forName(cls)));
        }
        // 9 声明 / 6 名 / 3 对同名（F14）：去重后必须与契约名等集
        assertThat(annotated).isEqualTo(declared);
    }

    @Test
    @DisplayName("基线锚：service 执行器键集 ↔ catalog 名集 差集为空（①B-1 三方对账之接线轴）")
    @SuppressWarnings("unchecked")
    void anchor_executorKeysMatchCatalogNames(@TempDir Path tmp) throws Exception {
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
        Map<String, ToolInvokeService.ToolPortExecutor> wired = new LinkedHashMap<>();
        for (String name : catalog.names()) {
            wired.put(name, args -> List.of());
        }
        ToolInvokeService service = service(catalog, wired, tmp);
        Field f = ToolInvokeService.class.getDeclaredField("executors");
        f.setAccessible(true);
        Map<String, ToolInvokeService.ToolPortExecutor> actual =
                (Map<String, ToolInvokeService.ToolPortExecutor>) f.get(service);
        assertThat(new TreeSet<>(actual.keySet())).isEqualTo(new TreeSet<>(catalog.names()));
        assertThat(actual).hasSize(6);
    }

    // ==================== 反射与构造 helper（本件自洽，禁依赖 Phase 1 新类） ====================

    private ToolInvokeService service(ToolCatalog catalog, Path tmp) throws Exception {
        Map<String, ToolInvokeService.ToolPortExecutor> stub = new LinkedHashMap<>();
        for (String name : catalog.names()) {
            stub.put(name, args -> List.of());
        }
        return service(catalog, stub, tmp);
    }

    private ToolInvokeService service(ToolCatalog catalog,
                                      Map<String, ToolInvokeService.ToolPortExecutor> executors,
                                      Path tmp) throws Exception {
        return new ToolInvokeService(catalog, new ToolArgumentValidator(catalog),
                new com.zl.d50.tool.audit.ToolCallLedger(tmp.resolve("p0-ledger.jsonl")),
                executors, null, null);
    }

    private static Class<?> budgetGuardType() throws ClassNotFoundException {
        try {
            return Class.forName("com.zl.d50.tool.config.ToolBudgetGuard");
        } catch (ClassNotFoundException e) {
            throw new AssertionError("P0-2/P0-4 修复未落地：预算闸类不存在（com.zl.d50.tool.config.ToolBudgetGuard）", e);
        }
    }

    private static Object newConfig(String fqn) throws Exception {
        return Class.forName(fqn).getDeclaredConstructor().newInstance();
    }

    private static Object newConfig2(Class<?> guardType, Object props) throws Exception {
        return guardType.getConstructor(props.getClass()).newInstance(props);
    }

    private static void invokeSetter(Object target, String name, Class<?> type, int value) throws Exception {
        target.getClass().getMethod(name, type).invoke(target, value);
    }

    private static void attach(ToolInvokeService service, Class<?> guardType, Object guard) throws Exception {
        Method m;
        try {
            m = ToolInvokeService.class.getMethod("attachBudgetGuard", guardType);
        } catch (NoSuchMethodException e) {
            throw new AssertionError("P0-2 修复未落地：ToolInvokeService 无 attachBudgetGuard 挂载面", e);
        }
        m.invoke(service, guard);
    }

    /** 读一个类的 @Tool 平铺面工具名（含构造参数面，禁靠文本正则）。 */
    private static Set<String> toolNamesOf(Class<?> type) {
        Set<String> out = new LinkedHashSet<>();
        for (Method m : type.getDeclaredMethods()) {
            for (java.lang.annotation.Annotation a : m.getAnnotations()) {
                if (a.annotationType().getName().equals("org.springframework.ai.tool.annotation.Tool")) {
                    try {
                        Method name = a.annotationType().getMethod("name");
                        out.add(String.valueOf(name.invoke(a)));
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException("@Tool.name 读取失败", e);
                    }
                }
            }
        }
        return out;
    }

    private static int countOf(String text, String token) {
        int c = 0;
        for (int i = text.indexOf(token); i >= 0; i = text.indexOf(token, i + token.length())) {
            c++;
        }
        return c;
    }
}
