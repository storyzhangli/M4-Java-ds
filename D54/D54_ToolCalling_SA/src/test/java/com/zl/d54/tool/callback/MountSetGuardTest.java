package com.zl.d54.tool.callback;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d54.tool.ToolCatalog;
import com.zl.d54.tool.ToolCatalogLoader;
import com.zl.d54.tool.ToolDefinitionSpec;
import com.zl.d54.tool.ToolFailureKind;
import com.zl.d54.tool.ToolReasonCode;
import com.zl.d54.tool.ToolRiskLevel;
import com.zl.d54.tool.ToolSideEffect;
import com.zl.d54.tool.ToolStatus;
import com.zl.d54.tool.config.ToolRegistrationGuard;
import com.zl.d54.tool.draft.TicketDraftStatus;
import com.zl.d54.common.ResultCode;
import com.zl.d54.e2e.E2eReasonCode;
import com.zl.d54.e2e.E2eScenario;
import com.zl.d54.e2e.E2eVerdict;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T-A / T-B / T-C / T-D / T-L(静态段) / T-I(静态段)：挂载集结构与静态否决族。
 *
 * <p>对应任务书 §9 的否决线：<b>T-A 出现绕过、T-B 重名抢注、T-L 出现第二个 provider
 * 或字符串式挂载</b>——三者都属"一票否决"，故本族刻意不依赖 Spring 容器与真库，
 * 让它们在 CI 里恒可复现（容器态另由启动臂②③⑤与 {@code StubModelToolLoopTest} 取证）。</p>
 *
 * <p>技法纪律（§13 死路 2）：封闭枚举基数一律取 {@code values().length}，
 * catalog 一律 {@code ConvertFromJson} 等价的 Jackson 解析；本文件内<b>禁</b>用正则
 * 数枚举或抽 JSON 跨字段。</p>
 */
@DisplayName("T-A/T-B/T-C/T-D/T-L 静态：挂载集结构与守卫否决线")
class MountSetGuardTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Path MAIN = Path.of("src", "main", "java", "com", "zl", "d54");

    private static final Path CALLBACK_FILE =
            MAIN.resolve(Path.of("tool", "callback", "CatalogBackedToolCallback.java"));

    private static final Path PROVIDER_FILE =
            MAIN.resolve(Path.of("tool", "callback", "CatalogToolCallbackProvider.java"));

    private static final Path CONFIG_FILE =
            MAIN.resolve(Path.of("tool", "config", "ToolCallbackConfiguration.java"));

    /** catalog 权威 7 枚名（顺序取 catalog 声明序）。 */
    private static final List<String> CATALOG_NAMES = List.of(
            "search_fault_manual", "get_device_status", "query_ticket", "get_ticket_detail",
            "query_spare_part", "get_spare_part_stock", "create_ticket_draft");

    // ==================== T-A：回调必过 service，禁 adapter 直连 ====================

    @Test
    @DisplayName("T-A-1 桥接主源三件确实存在于在册路径（禁以「计划要做」充当已落码）")
    void bridgeFilesExist() {
        assertTrue(Files.isRegularFile(CALLBACK_FILE), "缺 CatalogBackedToolCallback.java");
        assertTrue(Files.isRegularFile(PROVIDER_FILE), "缺 CatalogToolCallbackProvider.java");
        assertTrue(Files.isRegularFile(CONFIG_FILE), "缺 ToolCallbackConfiguration.java");
    }

    @Test
    @DisplayName("T-A-2 回调源内零 adapter 包引用（裁决二否决线：禁 ToolCallbacks.from(adapter)）")
    void callbackHasNoAdapterReference() throws IOException {
        // 词面计数必须先剥注释：本类 javadoc 会写出被禁 API 的名字作为"禁这样做"的说明，
        // 不剥注释即把文档引用误判成调用（本轮首跑 4 红即含此 3 条，失败历史见
        // docs/temp_docs/D54/mount-test-run1.log，改的是断言，生产码零回改）。
        String src = stripComments(Files.readString(CALLBACK_FILE, StandardCharsets.UTF_8));
        assertFalse(src.contains("com.zl.d54.tool.adapter"),
                "回调不得引用适配器包（引用即出现绕过 service 的第二执行路径）");
        assertFalse(src.contains("ToolCallbacks"),
                "禁使用 org.springframework.ai.support.ToolCallbacks（bean 反射推导 schema，违 I4）");
    }

    @Test
    @DisplayName("T-A-3 回调源内执行入口唯一：service.invoke( 命中恰 1 处")
    void callbackInvokesServiceExactlyOnce() throws IOException {
        String src = stripComments(Files.readString(CALLBACK_FILE, StandardCharsets.UTF_8));
        assertEquals(1, count(src, "service.invoke("),
                "治理面唯一入口应恰一次出现（多次即说明存在分叉执行路径）");
    }

    @Test
    @DisplayName("T-A-4 回调字段面零 adapter/端口类型（反射核对，禁只看文本）")
    void callbackFieldsReferenceOnlyGovernedTypes() {
        Set<String> allowed = Set.of(
                "com.zl.d54.tool.callback.CatalogToolCallbackProvider",
                "com.zl.d54.tool.ToolInvokeService",
                "com.zl.d54.tool.ToolDefinitionSpec",
                "org.springframework.ai.tool.definition.ToolDefinition",
                "com.fasterxml.jackson.databind.ObjectMapper",
                "com.fasterxml.jackson.core.type.TypeReference",
                "java.lang.String");
        List<String> offenders = new ArrayList<>();
        for (Field f : CatalogBackedToolCallback.class.getDeclaredFields()) {
            if (f.isSynthetic() || java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            String type = f.getType().getName();
            if (!allowed.contains(type) && !type.startsWith("com.zl.d54.tool.callback")) {
                offenders.add(f.getName() + ':' + type);
            }
        }
        assertTrue(offenders.isEmpty(), "回调出现未在册字段类型（可能旁路治理）: " + offenders);
    }

    @Test
    @DisplayName("T-A-5 回调实现 ToolCallback 接口且 provider 实现 ToolCallbackProvider")
    void bridgeImplementsSpringAiContracts() {
        assertTrue(org.springframework.ai.tool.ToolCallback.class
                        .isAssignableFrom(CatalogBackedToolCallback.class),
                "回调必须实现框架接口，否则不会被 ToolCallingManager 识别");
        assertTrue(org.springframework.ai.tool.ToolCallbackProvider.class
                        .isAssignableFrom(CatalogToolCallbackProvider.class),
                "挂载集必须实现 Provider 接口（自动装配按类型收集）");
    }

    // ==================== T-B：第六方对账与抢注守卫（纯判定面双臂） ====================

    private static ToolRegistrationGuard.MountFacts facts(List<String> providers,
                                                          Set<String> mounted, int callbacks) {
        return new ToolRegistrationGuard.MountFacts(List.copyOf(providers),
                Set.copyOf(mounted), callbacks);
    }

    private static Set<String> allSeven() {
        return new TreeSet<>(CATALOG_NAMES);
    }

    @Test
    @DisplayName("T-B-1 合法态：model-facing=true + 唯一桥接 provider + 名集全等 → 放行")
    void verifyMountHappyPath() {
        ToolRegistrationGuard.verifyMount(true, allSeven(),
                facts(List.of("CatalogToolCallbackProvider"), allSeven(), 0), List.of());
    }

    @Test
    @DisplayName("T-B-2 开关未开却投放 provider → 启动必炸（旁路装配）")
    void verifyMountRejectsProviderWithoutSwitch() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ToolRegistrationGuard.verifyMount(false, allSeven(),
                        facts(List.of("CatalogToolCallbackProvider"), allSeven(), 0), List.of()));
        assertTrue(e.getMessage().contains("TOOL_MOUNT_INVALID"), e.getMessage());
    }

    @Test
    @DisplayName("T-B-3 开关已开却无 provider → 炸「自称已接通」的假绿")
    void verifyMountRejectsMissingProvider() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ToolRegistrationGuard.verifyMount(true, allSeven(),
                        facts(List.of(), Set.of(), 0), List.of()));
        assertTrue(e.getMessage().contains("无 provider Bean"), e.getMessage());
    }

    @Test
    @DisplayName("T-B-4 第二个非桥接 provider（MethodToolCallbackProvider 类抢注）→ 炸（I10/T-L）")
    void verifyMountRejectsSecondProvider() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ToolRegistrationGuard.verifyMount(true, allSeven(),
                        facts(List.of("CatalogToolCallbackProvider", "MethodToolCallbackProvider"),
                                allSeven(), 0), List.of()));
        assertTrue(e.getMessage().contains("MethodToolCallbackProvider"), e.getMessage());
    }

    @Test
    @DisplayName("T-B-5 直挂 ToolCallback Bean（resolver 按类型收集）→ 炸")
    void verifyMountRejectsDirectCallbackBeans() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ToolRegistrationGuard.verifyMount(true, allSeven(),
                        facts(List.of("CatalogToolCallbackProvider"), allSeven(), 3), List.of()));
        assertTrue(e.getMessage().contains("直挂 ToolCallback"), e.getMessage());
    }

    @Test
    @DisplayName("T-B-6 Disabled 降级件被装配 → 炸（裁决三：重名抢注症状最难查）")
    void verifyMountRejectsDisabledAdapterWired() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ToolRegistrationGuard.verifyMount(true, allSeven(),
                        facts(List.of("CatalogToolCallbackProvider"), allSeven(), 0),
                        List.of("disabledTicketQueryAdapter#DisabledTicketQueryAdapter")));
        assertTrue(e.getMessage().contains("降级保留件"), e.getMessage());
    }

    @Test
    @DisplayName("T-B-7 挂载集缺一枚（契约 7、挂载 6）→ 炸并点名差集")
    void verifyMountRejectsMissingMount() {
        Set<String> six = new TreeSet<>(allSeven());
        six.remove("get_ticket_detail");
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ToolRegistrationGuard.verifyMount(true, allSeven(),
                        facts(List.of("CatalogToolCallbackProvider"), six, 0), List.of()));
        assertTrue(e.getMessage().contains("get_ticket_detail"), e.getMessage());
    }

    @Test
    @DisplayName("T-B-8 挂载集多一枚契约外名（第二权威名混入）→ 炸并点名")
    void verifyMountRejectsExtraMount() {
        Set<String> eight = new TreeSet<>(allSeven());
        eight.add("approve_ticket");
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ToolRegistrationGuard.verifyMount(true, allSeven(),
                        facts(List.of("CatalogToolCallbackProvider"), eight, 0), List.of()));
        assertTrue(e.getMessage().contains("approve_ticket"), e.getMessage());
    }

    @Test
    @DisplayName("T-B-9 未开模型面且零投放 → 放行（默认零差异态不得误红）")
    void verifyMountAllowsClosedDefault() {
        ToolRegistrationGuard.verifyMount(false, allSeven(),
                facts(List.of(), Set.of(), 0), List.of());
    }

    // ==================== T-C：封闭枚举零扩值（values().length 定案） ====================

    @Test
    @DisplayName("T-C-1 ToolStatus 恒 7 枚（四契约枚举之一，§8 零扩值）")
    void toolStatusCardinality() {
        assertEquals(7, ToolStatus.values().length,
                "实测枚举名: " + java.util.Arrays.toString(ToolStatus.values()));
    }

    @Test
    @DisplayName("T-C-2 ToolReasonCode 恒 12 枚（模型面复用同码，零新码 I3）")
    void toolReasonCodeCardinality() {
        assertEquals(12, ToolReasonCode.values().length);
    }

    @Test
    @DisplayName("T-C-3 ToolSideEffect 恒 4 枚（DB_WRITE 仅存在于分类学）")
    void toolSideEffectCardinality() {
        assertEquals(4, ToolSideEffect.values().length);
    }

    @Test
    @DisplayName("T-C-4 ToolRiskLevel 恒 4 枚（R4_WRITE_SCOPED 为 D51 授权末位值）")
    void toolRiskLevelCardinality() {
        assertEquals(4, ToolRiskLevel.values().length);
    }

    @Test
    @DisplayName("T-C-5 ToolFailureKind 恒 6 枚（第五件 Java 侧封闭枚举，无对外码）")
    void toolFailureKindCardinality() {
        assertEquals(6, ToolFailureKind.values().length);
    }

    @Test
    @DisplayName("T-C-6 TicketDraftStatus 恒 4 枚且序数不变（禁按 ordinal 落盘旧台账的前提）")
    void ticketDraftStatusCardinalityAndOrder() {
        TicketDraftStatus[] values = TicketDraftStatus.values();
        assertEquals(4, values.length);
        assertEquals("PENDING_APPROVAL", values[0].name());
        assertEquals("APPROVED", values[1].name());
        assertEquals("REJECTED", values[2].name());
        assertEquals("EXPIRED", values[3].name());
    }

    @Test
    @DisplayName("T-C-7 ResultCode 恒 23 枚（D53 实测正则产 24 为噪声，本处运行时定案）")
    void resultCodeCardinality() {
        assertEquals(23, ResultCode.values().length,
                "正则口径会多数一枚，见 §13 死路 2；此处取 values().length");
    }

    @Test
    @DisplayName("T-C-8 E2eVerdict 四态零扩值（PASS/FAIL/BLOCKED/NOT RUN）")
    void e2eVerdictCardinality() {
        assertEquals(4, E2eVerdict.values().length);
    }

    @Test
    @DisplayName("T-C-9 E2eReasonCode 恒 9 枚零扩值")
    void e2eReasonCodeCardinality() {
        assertEquals(9, E2eReasonCode.values().length);
    }

    @Test
    @DisplayName("T-C-10 E2eScenario 至少 18 枚且 S13–S18 在册（D-07 甲承载位落地）")
    void e2eScenarioCarriesToolCallingSix() {
        assertTrue(E2eScenario.values().length >= 18,
                "实测枚数=" + E2eScenario.values().length);
        Set<String> names = new TreeSet<>();
        for (E2eScenario s : E2eScenario.values()) {
            names.add(s.name());
        }
        for (String want : List.of("S13", "S14", "S15", "S16", "S17", "S18")) {
            assertTrue(names.contains(want), "缺 D54 场景枚举: " + want);
        }
    }

    @Test
    @DisplayName("T-C-11 S13–S18 每枚都带断言口径与非空场景号（定义侧不得空壳）")
    void newScenariosCarryAssertionSpec() {
        for (String name : List.of("S13", "S14", "S15", "S16", "S17", "S18")) {
            E2eScenario s = E2eScenario.valueOf(name);
            assertEquals(name, s.scenarioId());
            assertFalse(s.assertionSpec().isBlank(), name + " 断言口径为空");
            assertTrue(s.assertionSpec().length() > 20, name + " 断言口径过短");
        }
    }

    // ==================== T-D：挂载视图三处逐字一致（I4/F11） ====================

    @Test
    @DisplayName("T-D-1 catalog JSON 现读名集 == ToolCatalog 名集（装载器不失真）")
    void catalogNamesMatchRawJson() throws IOException {
        Set<String> fromJson = new TreeSet<>();
        try (InputStream in = Thread.currentThread().getContextClassLoader()
                .getResourceAsStream(ToolCatalogLoader.CATALOG_RESOURCE)) {
            assertNotNull(in, "catalog 资源不可达");
            JsonNode root = JSON.readTree(in);
            for (JsonNode tool : root.path("tools")) {
                fromJson.add(tool.path("toolName").asText());
            }
        }
        assertEquals(new TreeSet<>(CATALOG_NAMES), fromJson);
        assertEquals(fromJson, new TreeSet<>(D54CatalogHolder.readOnly().names()));
    }

    @Test
    @DisplayName("T-D-2 逐枚 spec.description 与 catalog 原文逐字相同（禁挂载层改写文案）")
    void descriptionsMatchCatalog() throws IOException {
        ToolCatalog catalog = D54CatalogHolder.readOnly();
        Map<String, String> raw = rawDescriptions();
        assertEquals(catalog.names(), raw.keySet(), "名集与 JSON 现读不一致");
        for (String name : catalog.names()) {
            ToolDefinitionSpec spec = catalog.get(name);
            assertEquals(raw.get(name), spec.description(), name + " description 漂移");
        }
    }

    @Test
    @DisplayName("T-D-3 每枚 schema 磁盘原文摘要 == catalog.schemaSha256（第二份 schema 即红）")
    void schemaDigestMatchesCatalog() throws IOException {
        ToolCatalog catalog = D54CatalogHolder.readOnly();
        for (String name : catalog.names()) {
            ToolDefinitionSpec spec = catalog.get(name);
            String resource = spec.schemaResource().replace("classpath:", "");
            byte[] bytes;
            try (InputStream in = Thread.currentThread().getContextClassLoader()
                    .getResourceAsStream(resource)) {
                assertNotNull(in, name + " schema 资源缺失: " + resource);
                bytes = in.readAllBytes();
            }
            assertEquals(catalog.schemaSha256(name), ToolCatalogLoader.sha256Hex(bytes),
                    name + " 的磁盘 schema 与契约摘要不符");
        }
    }

    @Test
    @DisplayName("T-D-4 回调 inputSchema 与磁盘原文逐字等（模型所见即契约本体，非重序列化）")
    void callbackInputSchemaIsRawFileText() throws IOException {
        ToolCatalog catalog = D54CatalogHolder.readOnly();
        try (var harness = com.zl.d54.tool.D54TestKit.harness(
                com.zl.d54.tool.D54TestKit.readOnlyProps(), Map.of(),
                com.zl.d54.tool.config.ToolRetryPolicy.DEFAULT, null)) {
            CatalogToolCallbackProvider provider =
                    new CatalogToolCallbackProvider(catalog, harness.service());
            for (String name : catalog.names()) {
                String resource = catalog.get(name).schemaResource().replace("classpath:", "");
                String raw;
                try (InputStream in = Thread.currentThread().getContextClassLoader()
                        .getResourceAsStream(resource)) {
                    assertNotNull(in);
                    raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
                assertEquals(raw, provider.callbackOf(name).getToolDefinition().inputSchema(),
                        name + " 模型可见 schema 与磁盘原文不同字节（违 I4）");
            }
        }
    }

    @Test
    @DisplayName("T-D-5 回调 name/description 逐字取 spec，且七枚定义齐全无 null")
    void callbackDefinitionsMatchSpecs() {
        try (var harness = com.zl.d54.tool.D54TestKit.harness(
                com.zl.d54.tool.D54TestKit.readOnlyProps(), Map.of(),
                com.zl.d54.tool.config.ToolRetryPolicy.DEFAULT, null)) {
            CatalogToolCallbackProvider provider =
                    new CatalogToolCallbackProvider(harness.catalog(), harness.service());
            assertEquals(harness.catalog().names(), provider.mountedNames());
            for (ToolDefinitionSpec spec : harness.catalog().list()) {
                CatalogBackedToolCallback callback = provider.callbackOf(spec.toolName());
                assertNotNull(callback, "未挂载: " + spec.toolName());
                assertEquals(spec.toolName(), callback.getToolDefinition().name());
                assertEquals(spec.description(), callback.getToolDefinition().description());
                assertEquals(spec.timeoutMillis(), callback.timeoutMillis(),
                        "回调超时视图必须取契约值，禁另立阈值");
                assertEquals(spec.sideEffect().name(), callback.sideEffectName());
            }
        }
    }

    @Test
    @DisplayName("T-D-6 写面 create_ticket_draft 确在挂载集内且 sideEffect=DB_WRITE（演示链前置）")
    void writeToolIsMountedWithDbWrite() {
        ToolCatalog catalog = D54CatalogHolder.readOnly();
        ToolDefinitionSpec draft = catalog.get("create_ticket_draft");
        assertEquals(ToolSideEffect.DB_WRITE, draft.sideEffect());
        assertEquals(ToolRiskLevel.R4_WRITE_SCOPED, draft.riskLevel());
        assertEquals(1, draft.maxResultItems(), "写面单次只回一行（uk 口径）");
        assertTrue(CATALOG_NAMES.contains("create_ticket_draft"));
    }

    // ==================== T-L 静态段：全仓禁字符串式挂载 API ====================

    @Test
    @DisplayName("T-L-S1 src/main 全仓零命中 toolNames( / defaultToolNames( / .tools(（I10）")
    void noScanStyleMountApisInMainSources() throws IOException {
        List<String> hits = new ArrayList<>();
        for (String token : List.of("toolNames(", "defaultToolNames(", ".tools(")) {
            for (Path file : mainJavaFiles()) {
                String src = Files.readString(file, StandardCharsets.UTF_8);
                if (count(stripComments(src), token) > 0) {
                    hits.add(MAIN.getParent().getParent().getParent().getParent()
                            .relativize(file) + " -> " + token);
                }
            }
        }
        assertTrue(hits.isEmpty(), "字符串式挂载会经 SpringBeanToolCallbackResolver 回落 bean 扫描"
                + "，正中 F06/F07 重名抢注（§13 死路 18）：" + hits);
    }

    @Test
    @DisplayName("T-L-S2 全仓零命中 ToolCallbacks.from（bean 反射推导 schema，违 I4/裁决二）")
    void noToolCallbacksFromAnywhere() throws IOException {
        List<String> hits = new ArrayList<>();
        for (Path file : mainJavaFiles()) {
            String src = stripComments(Files.readString(file, StandardCharsets.UTF_8));
            if (src.contains("ToolCallbacks.from")) {
                hits.add(file.getFileName().toString());
            }
        }
        assertTrue(hits.isEmpty(), "ToolCallbacks.from 即最省事也最危险的接法: " + hits);
    }

    @Test
    @DisplayName("T-L-S3 ChatClient 构造点零改动：不动 defaultTool* 系列（§17.4 未授权面）")
    void chatClientConstructionUntouched() throws IOException {
        String src = Files.readString(MAIN.resolve(Path.of("service", "DeepSeekAiChatService.java")),
                StandardCharsets.UTF_8);
        assertTrue(src.contains("ChatClient.builder(chatModel).build()"),
                "ChatClient 构造须保持前代原样（本轮注入点在 buildModelOptions，裁决七）");
        assertEquals(0, count(src, "defaultTool"),
                "禁在 ChatClient 上默认挂工具（会扩到未授权出口，T-L 负向必红）");
    }

    @Test
    @DisplayName("T-L-S4 注入点唯一：toolCallbacks( 在 service 源内命中恰 1 处")
    void singleInjectionPoint() throws IOException {
        String src = stripComments(
                Files.readString(MAIN.resolve(Path.of("service", "DeepSeekAiChatService.java")),
                        StandardCharsets.UTF_8));
        assertEquals(1, count(src, ".toolCallbacks("),
                "多处注入即双点注入风险（§13 死路 19：可能重名报错或让模型看见 14 枚）");
    }

    // ==================== T-I 静态段：零外呼纪律 ====================

    @Test
    @DisplayName("T-I-S1 桥接三件零 HTTP 客户端类型（禁回调内自发起外呼）")
    void bridgeHasNoHttpClient() throws IOException {
        for (Path file : List.of(CALLBACK_FILE, PROVIDER_FILE, CONFIG_FILE)) {
            String src = Files.readString(file, StandardCharsets.UTF_8);
            for (String token : List.of("RestTemplate", "WebClient", "HttpClient", "okhttp",
                    "java.net.Socket", "URLConnection")) {
                assertFalse(src.contains(token),
                        file.getFileName() + " 出现网络客户端类型: " + token);
            }
        }
    }

    @Test
    @DisplayName("T-I-S2 桥接件不引用模型出口类型（禁回调反向调 ChatClient 形成递归）")
    void bridgeDoesNotReferenceChatClient() throws IOException {
        for (Path file : List.of(CALLBACK_FILE, PROVIDER_FILE)) {
            String src = Files.readString(file, StandardCharsets.UTF_8);
            assertFalse(src.contains("ChatClient"), file.getFileName() + " 引用 ChatClient");
            assertFalse(src.contains("chatModel"), file.getFileName() + " 引用模型客户端");
        }
    }

    // ==================== 装配类结构断言 ====================

    @Test
    @DisplayName("A6-1 ToolCallbackConfiguration 用单条多 name 条件（双闸 all-match）")
    void configUsesSingleAllMatchCondition() throws IOException {
        String src = stripComments(Files.readString(CONFIG_FILE, StandardCharsets.UTF_8));
        // 剥注释后仍须含双键 all-match 结构（禁把条件写回注释里凑断言）
        assertTrue(src.contains("model-facing"), "剥注释后条件键丢失");
        assertEquals(1, count(src, "@ConditionalOnProperty"),
                "重复写两枚 @ConditionalOnProperty 不可靠（第二枚被静默丢弃）");
        assertTrue(src.contains("name = {\"enabled\", \"model-facing\"}"),
                "条件必须同时约束 enabled 与 model-facing");
        assertTrue(src.contains("havingValue = \"true\""));
    }

    @Test
    @DisplayName("A6-2 桥接 Provider 不在类上挂条件注解（避免双闸分家）")
    void providerHasNoConditionalAnnotation() {
        assertEquals(0, java.util.Arrays.stream(CatalogToolCallbackProvider.class.getAnnotations())
                .filter(a -> a.annotationType().getSimpleName().equals("ConditionalOnProperty"))
                .count(), "闸口只应在装配类，双处即两套口径");
    }

    @Test
    @DisplayName("A7-1 守卫源已含第六方与抢注守卫（结构性断言，禁以注释充当实现）")
    void guardCarriesSixthPartyChecks() throws IOException {
        String src = Files.readString(
                MAIN.resolve(Path.of("tool", "config", "ToolRegistrationGuard.java")),
                StandardCharsets.UTF_8);
        assertTrue(src.contains("verifyMount("), "守卫未调用第六方");
        assertTrue(src.contains("collectMountFacts"), "守卫未采集容器挂载事实");
        assertTrue(src.contains("\"Disabled\""), "守卫未采集降级件装配信号");
        assertTrue(src.contains("tool_model_facing_mount"), "挂载面缺独立日志行");
    }

    @Test
    @DisplayName("A7-2 守卫旧五方判定逐字保留（第五方审批动词排除集仍在）")
    void guardKeepsFifthParty() throws IOException {
        String src = Files.readString(
                MAIN.resolve(Path.of("tool", "config", "ToolRegistrationGuard.java")),
                StandardCharsets.UTF_8);
        assertTrue(src.contains("APPROVAL_VERB_TOKENS"), "第五方对账被删即回归");
        assertTrue(src.contains("TOOL_REGISTRATION_INVALID"));
    }

    // ==================== 辅助 ====================

    private static Map<String, String> rawDescriptions() throws IOException {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        try (InputStream in = Thread.currentThread().getContextClassLoader()
                .getResourceAsStream(ToolCatalogLoader.CATALOG_RESOURCE)) {
            assertNotNull(in, "catalog 资源不可达");
            JsonNode root = JSON.readTree(in);
            for (JsonNode tool : root.path("tools")) {
                out.put(tool.path("toolName").asText(), tool.path("description").asText());
            }
        }
        return out;
    }

    private static List<Path> mainJavaFiles() throws IOException {
        try (var stream = Files.walk(MAIN)) {
            return stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .toList();
        }
    }

    private static int count(String haystack, String needle) {
        int n = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            n++;
            idx += needle.length();
        }
        return n;
    }

    /** 粗剥注释（仅用于词面计数，禁用于语义判定）。 */
    private static String stripComments(String src) {
        String out = src;
        for (java.util.regex.Pattern p : List.of(
                java.util.regex.Pattern.compile("/\\*.*?\\*/", java.util.regex.Pattern.DOTALL),
                java.util.regex.Pattern.compile("//[^\\n]*"))) {
            out = p.matcher(out).replaceAll(" ");
        }
        return out;
    }

    /** catalog 只读装载（不启容器，禁在测试里复制一份 catalog）。 */
    static final class D54CatalogHolder {

        private D54CatalogHolder() {
        }

        static ToolCatalog readOnly() {
            return new ToolCatalog(new ToolCatalogLoader().load());
        }
    }

    @Test
    @DisplayName("T-C-12 ToolStatus.valueOf 双向可解析（四态不互洗的最低结构前提）")
    void statusParseProbe() {
        for (ToolStatus s : ToolStatus.values()) {
            assertEquals(s, ToolStatus.valueOf(s.name().toUpperCase(Locale.ROOT)));
        }
        assertEquals(7, java.util.Arrays.stream(ToolStatus.values())
                .map(Enum::name).distinct().count(), "枚举名不得重复");
    }
}
