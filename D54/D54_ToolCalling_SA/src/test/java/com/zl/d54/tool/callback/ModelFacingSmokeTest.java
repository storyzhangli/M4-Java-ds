package com.zl.d54.tool.callback;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.zl.d54.D54SpringAiApplication;
import com.zl.d54.tool.D54TestKit;
import com.zl.d54.tool.ToolCatalog;
import com.zl.d54.tool.ToolInvokeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A12 启动冒烟族（真容器，≥5 臂）+ U12 结案臂。
 *
 * <p>臂序对应 §11 A12 的五枚必查形态，另加两枚本代追加取证：</p>
 * <ol>
 * <li>model-facing=false（默认）→ 桥接 Bean 缺席 → 改造前零差异；</li>
 * <li>enabled=true ∧ model-facing=true → 挂载成功，集为 catalog 权威 7 枚；</li>
 * <li>越界配置（max-attempts=99）→ 启动必炸，且炸在配置校验面；</li>
 * <li>deepseek 缺凭据 → 启动必炸（凭据门先于装配门）；</li>
 * <li>第二个非桥接 {@code ToolCallbackProvider} → 第六方守卫必炸（I10）；</li>
 * <li>enabled=false ∧ model-facing=true → 互锁零投放（不静默挂工具）；</li>
 * <li>U12：真 {@code DeepSeekChatModel.getDefaultOptions()} 是否自带工具集（离线可测）。</li>
 * </ol>
 *
 * <p>本类不启真库写面（真库三臂在 {@code ModelFaceDbAcceptanceTest}）；
 * 容器一律 {@code WebApplicationType.NONE}，覆盖键走 {@code --k=v} 命令行参数
 * （口径同 {@code D54StartupWiringTest#boot}，用 {@code properties()} 压不住工具轨 yml）。</p>
 */
@DisplayName("A12 桥接挂载冒烟（真容器七臂）")
class ModelFacingSmokeTest {

    private ListAppender<ILoggingEvent> guardAppender;
    private Logger guardLogger;

    @AfterEach
    void detachAppender() {
        if (guardAppender != null && guardLogger != null) {
            guardLogger.detachAppender(guardAppender);
            guardLogger.setLevel(null); // 回继承，禁把 INFO 泄漏给同类后续臂
            guardAppender = null;
            guardLogger = null;
        }
    }

    /** 本仓真进程日志落点（由 {@code --APP_LOG_HOME} 压到本仓，默认值是他仓残留）。 */
    private static final java.nio.file.Path APP_LOG = Path.of(
            "E:/AI/project/AI-Learning-two-lp/M4-Java-ds/logs/D54/D54-access.log");

    /**
     * 为什么不用 ListAppender 断启动日志：{@code SpringApplication.run} 会经
     * {@code LogbackLoggingSystem#resetLogging} 重建日志系统，run 之前挂上的 appender
     * 会被清掉（SMOKE-2 首跑即抓空，实测日志文件里该行确实存在）。
     * 故启动臂一律改读<b>真进程日志文件</b>，证据形态也更强。
     */
    private static long markerCount(String marker) {
        if (!java.nio.file.Files.exists(APP_LOG)) {
            return 0L;
        }
        try (var stream = java.nio.file.Files.lines(APP_LOG, java.nio.charset.StandardCharsets.UTF_8)) {
            return stream.filter(l -> l.contains(marker)).count();
        } catch (java.io.IOException e) {
            return -1L;
        }
    }

    private static List<String> lastMarkerLines(String marker, int limit) {
        if (!java.nio.file.Files.exists(APP_LOG)) {
            return List.of();
        }
        try {
            List<String> all = java.nio.file.Files.readAllLines(APP_LOG,
                    java.nio.charset.StandardCharsets.UTF_8);
            List<String> hit = all.stream().filter(l -> l.contains(marker)).toList();
            return hit.subList(Math.max(0, hit.size() - limit), hit.size());
        } catch (java.io.IOException e) {
            return List.of();
        }
    }
    private String attachGuardAppender() {
        guardLogger = (Logger) LoggerFactory.getLogger(
                com.zl.d54.tool.config.ToolRegistrationGuard.class);
        // 实测：本仓 logback 根级把 com.zl 的 INFO 挡在外面，不显式放开即抓不到
        // tool_model_facing_mount 行（首跑 SMOKE-2 即因此红，非守卫未执行）。
        guardLogger.setLevel(ch.qos.logback.classic.Level.INFO);
        guardAppender = new ListAppender<>();
        guardAppender.start();
        guardLogger.addAppender(guardAppender);
        return guardLogger.getName();
    }

    /** 第二 provider 注入臂（只在需要它的测试里作为 sources 传入）。 */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "app.tool", name = "extra-provider", havingValue = "true")
    static class ExtraProviderConfiguration {

        @Bean
        ToolCallbackProvider secondProvider() {
            ToolCallback foreign = new ToolCallback() {
                @Override
                public ToolDefinition getToolDefinition() {
                    return new DefaultToolDefinition("scan_style_foreign_tool",
                            "守卫负向夹具：非桥接 provider",
                            "{\"type\":\"object\",\"properties\":{}}");
                }

                @Override
                public String call(String toolInput) {
                    return "{}";
                }
            };
            return () -> new ToolCallback[]{foreign};
        }
    }

    private ConfigurableApplicationContext boot(AtomicInteger holder, String... overrides) {
        List<String> args = new java.util.ArrayList<>();
        args.add("--spring.profiles.active=default");
        // 实测：logback-spring.xml 的 LOG_HOME 默认值是 E:/AI/project/AI-Learning-two-lp/
        // M3-Java-ds/logs（骨架生成器跨仓残留第 7 次同形态），不覆盖则本代日志落到他仓目录。
        // 本臂显式压到本仓约定日志目录，既满足取证落点，也不动 L1 的 logback 文件本身。
        // 实测：logback 的 ${APP_LOG_HOME:-默认值} 只解析「本地/上下文属性、JVM 系统属性、
        // 操作系统环境变量」，Spring 命令行属性源不在其中，故 --APP_LOG_HOME=... 无效
        // （首跑日志仍落到 M3-Java-ds/logs/D54，实测该文件被本代测试追加 400KB+）。
        // 正确做法是在同 JVM 里先设系统属性，再 run（日志系统在 run 内才初始化）。
        System.setProperty("APP_LOG_HOME", "E:/AI/project/AI-Learning-two-lp/M4-Java-ds/logs");
        // 实测坑（已入 D54-02 排坑清单）：同一键传两次 --k=v 不会后者覆盖前者，
        // 而是被拼成逗号串（"mock,deepseek"），再触发 AiProperties 的 @Pattern 拒绝，
        // 报错落在绑定面（ConfigurationPropertiesBindException），与"开关写错"毫无关系。
        // 故默认 mode 仅在调用方未覆盖时补入。
        boolean modeOverridden = false;
        for (String o : overrides) {
            if (o.startsWith("app.ai.mode=")) {
                modeOverridden = true;
            }
        }
        if (!modeOverridden) {
            args.add("--app.ai.mode=mock");
        }
        for (String o : overrides) {
            args.add("--" + o);
        }
        ConfigurableApplicationContext ctx = new SpringApplicationBuilder(
                D54SpringAiApplication.class, ExtraProviderConfiguration.class)
                .web(WebApplicationType.NONE)
                .bannerMode(org.springframework.boot.Banner.Mode.OFF)
                .run(args.toArray(new String[0]));
        holder.set(1);
        return ctx;
    }

    private static String chain(Throwable e) {
        StringBuilder sb = new StringBuilder();
        for (Throwable t = e; t != null && t != t.getCause(); t = t.getCause()) {
            sb.append(t.getClass().getName()).append(": ").append(t.getMessage()).append(" | ");
        }
        return sb.toString();
    }

    // ==================== 臂1 默认关：零差异 ====================

    @Test
    @DisplayName("SMOKE-1 model-facing=false（缺省）：桥接 Bean 缺席，工具链其余件在位")
    void defaultOffHasNoBridgeBean() {
        AtomicInteger opened = new AtomicInteger();
        attachGuardAppender();
        try (ConfigurableApplicationContext ctx = boot(opened, "app.tool.enabled=true")) {
            assertEquals(0, ctx.getBeanNamesForType(CatalogToolCallbackProvider.class).length,
                    "缺省必须零投放（§15-1）");
            assertEquals(1, ctx.getBeanNamesForType(ToolCatalog.class).length);
            assertEquals(1, ctx.getBeanNamesForType(ToolInvokeService.class).length);
            // 非桥接 provider 也应为 0（本代之前该模块从未注册过 provider）
            assertEquals(0, ctx.getBeanNamesForType(ToolCallbackProvider.class).length,
                    "出现任何 provider 都说明有隐式扫描路径");
            // 实测：守卫总会打一行 tool_model_facing_mount（关闸态为 modelFacing=false
            // providerCount=0 mounted=[]），它本身就是"零投放"的日志证据，
            // 因此本臂断的是"关闸行里不得出现 modelFacing=true"，而不是断"无该行"。
            List<String> offLines =
                    lastMarkerLines("tool_model_facing_mount modelFacing=false providerCount=0", 3);
            assertFalse(offLines.isEmpty(),
                    "关闸态必须留下一行 modelFacing=false providerCount=0 的挂载日志");
            assertTrue(offLines.get(offLines.size() - 1).contains("mounted=[]"),
                    "关闸行须记 mounted=[]，实测=" + offLines.get(offLines.size() - 1));
        }
    }

    // ==================== 臂2 开闸：挂载成功 ====================

    @Test
    @DisplayName("SMOKE-2 enabled ∧ model-facing：provider 在位且恰为 catalog 权威 7 枚")
    void bridgeMountsWhenBothSwitchesOn() {
        AtomicInteger opened = new AtomicInteger();
        attachGuardAppender();
        try (ConfigurableApplicationContext ctx = boot(opened,
                "app.tool.enabled=true", "app.tool.model-facing=true")) {
            assertEquals(1, ctx.getBeanNamesForType(CatalogToolCallbackProvider.class).length);
            CatalogToolCallbackProvider provider =
                    ctx.getBean(CatalogToolCallbackProvider.class);
            ToolCallback[] callbacks = provider.getToolCallbacks();
            assertEquals(7, callbacks.length, "实测=" + Arrays.toString(callbacks));
            ToolCatalog catalog = ctx.getBean(ToolCatalog.class);
            assertEquals(new TreeSet<>(catalog.names()),
                    Arrays.stream(callbacks).map(c -> c.getToolDefinition().name())
                            .collect(java.util.stream.Collectors.toCollection(TreeSet::new)));
            // 具体类型暴露（§4 裁决四：禁以接口暴露导致第二 provider 无从分辨）
            assertInstanceOf(CatalogToolCallbackProvider.class, provider);
            assertEquals(1, ctx.getBeanNamesForType(ToolCallbackProvider.class).length,
                    "provider 全图只允许桥接一枚");
            List<String> mountLines =
                    lastMarkerLines("tool_model_facing_mount modelFacing=true providerCount=1", 1);
            assertEquals(1, mountLines.size(), "真进程日志须出现开闸挂载行");
            String mountLine = mountLines.get(0);
            assertTrue(mountLine.contains("callbackBeans=0"),
                    "桥接之外出现直挂 ToolCallback Bean 即 I10 破坏：" + mountLine);
            assertTrue(mountLine.contains("disabledAdapterBeans=[]"),
                    "降级保留件出现在册即装配异常：" + mountLine);
            for (ToolCallback cb : ctx.getBean(CatalogToolCallbackProvider.class)
                    .getToolCallbacks()) {
                String name = cb.getToolDefinition().name();
                assertTrue(mountLine.contains(name), "挂载行未列出 " + name);
            }
            D54TestKit.appendEvidence("startup", "mount-log-line.txt",
                    "SMOKE-2 真进程日志原文（logs/D54/D54-access.log）"
                            + System.lineSeparator() + mountLine + System.lineSeparator()
                            + "落点说明：LOG_HOME 须经 JVM 系统属性覆盖（logback 不读 Spring 命令行源）。"
                            + System.lineSeparator());
        }
    }

    // ==================== 臂3 越界配置必炸 ====================

    @Test
    @DisplayName("SMOKE-3 越界预算键（max-attempts=99）+ 开闸：启动必炸在配置校验面")
    void outOfRangeConfigFailsStartup() {
        AtomicInteger opened = new AtomicInteger();
        RuntimeException ex = assertThrows(RuntimeException.class, () -> {
            try (ConfigurableApplicationContext ctx = boot(opened,
                    "app.tool.enabled=true", "app.tool.model-facing=true",
                    "app.tool.max-attempts=99")) {
                assertNotNull(ctx);
            }
        });
        String text = chain(ex);
        assertTrue(text.contains("TOOL_CONFIG_INVALID") || text.contains("app.tool"),
                "失败须落在配置校验面，禁被无关装配错误顶替：\n" + text);
    }

    // ==================== 臂4 deepseek 缺 key ====================

    @Test
    @DisplayName("SMOKE-4 app.ai.mode=deepseek 且 api-key 空白：启动必炸（凭据门）")
    void deepSeekWithoutCredentialFailsStartup() {
        AtomicInteger opened = new AtomicInteger();
        List<String> args = List.of("--spring.profiles.active=default",
                "--app.ai.mode=deepseek", "--app.ai.api-key=",
                "--app.tool.enabled=true", "--app.tool.model-facing=true");
        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> {
                    try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(
                            D54SpringAiApplication.class, ExtraProviderConfiguration.class)
                            .web(WebApplicationType.NONE)
                            .bannerMode(org.springframework.boot.Banner.Mode.OFF)
                            .run(args.toArray(new String[0]))) {
                        assertNotNull(ctx);
                    }
                });
        String text = chain(ex);
        assertTrue(text.toLowerCase().contains("key") || text.contains("凭据")
                        || text.contains("apiKey") || text.contains("api-key"),
                "报错须指到凭据缺失：\n" + text);
        assertEquals(0, opened.get());
    }

    // ==================== 臂5 第二 provider 必炸 ====================

    @Test
    @DisplayName("SMOKE-5 注入第二枚非桥接 provider：第六方守卫必炸（I10 负向）")
    void secondProviderFailsGuard() {
        AtomicInteger opened = new AtomicInteger();
        RuntimeException ex = assertThrows(RuntimeException.class, () -> {
            try (ConfigurableApplicationContext ctx = boot(opened,
                    "app.tool.enabled=true", "app.tool.model-facing=true",
                    "app.tool.extra-provider=true")) {
                assertNotNull(ctx);
            }
        });
        String text = chain(ex);
        assertTrue(text.contains("provider") || text.contains("Provider")
                        || text.contains("挂载") || text.contains("mount"),
                "守卫报错须指到挂载面，禁让运维猜失败原因：\n" + text);
        D54TestKit.appendEvidence("startup", "second-provider-rejected.txt",
                "SMOKE-5 第二 provider 被拒的异常链原文（证明非桥接 provider 无法静默上线）"
                        + System.lineSeparator() + text + System.lineSeparator());
    }

    // ==================== 臂6 互锁：enabled=false 时投放开关无效 ====================

    @Test
    @DisplayName("SMOKE-6 enabled=false ∧ model-facing=true：整链缺席，不静默挂工具")
    void interlockBlocksMountWhenChainDisabled() {
        AtomicInteger opened = new AtomicInteger();
        try (ConfigurableApplicationContext ctx = boot(opened,
                "app.tool.enabled=false", "app.tool.model-facing=true")) {
            assertEquals(0, ctx.getBeanNamesForType(CatalogToolCallbackProvider.class).length,
                    "工具总链关闭时投放开关必须无效（禁出现有 provider 无 service 的半挂态）");
            assertEquals(0, ctx.getBeanNamesForType(ToolInvokeService.class).length);
            assertEquals(0, ctx.getBeanNamesForType(ToolCallbackProvider.class).length);
        }
    }

    // ==================== 臂7 U12 结案：真模型 defaultOptions 不自带工具 ====================

    @Test
    @DisplayName("SMOKE-7 U12：真 DeepSeekChatModel 的 defaultOptions 工具集为空（零外呼）")
    void realChatModelDefaultOptionsCarryNoTools() {
        AtomicInteger opened = new AtomicInteger();
        attachGuardAppender();
        try (ConfigurableApplicationContext ctx = boot(opened,
                "app.ai.mode=deepseek", "app.ai.api-key=stub-offline-key-non-blank",
                "app.tool.enabled=true", "app.tool.model-facing=true")) {
            DeepSeekChatModel model = ctx.getBean(DeepSeekChatModel.class);
            var defaults = model.getDefaultOptions();
            if (defaults == null) {
                D54TestKit.appendEvidence("startup", "u12-default-options.txt",
                        "U12 结案：getDefaultOptions() 返回 null —— 真模型默认项不构成第二工具来源"
                                + System.lineSeparator());
            } else if (defaults instanceof DeepSeekChatOptions options) {
                assertTrue(options.getToolCallbacks() == null
                                || options.getToolCallbacks().isEmpty(),
                        "真模型默认项自带工具即构成第二工具来源（U12），实测="
                                + options.getToolCallbacks());
                assertTrue(options.getToolNames() == null || options.getToolNames().isEmpty(),
                        "真模型默认项自带 toolNames 即触发 resolver 回落扫描，实测="
                                + options.getToolNames());
                D54TestKit.appendEvidence("startup", "u12-default-options.txt",
                        "U12 结案：getDefaultOptions() 类型=" + defaults.getClass().getName()
                                + "；toolCallbacks=" + Map.of("size",
                                options.getToolCallbacks() == null ? -1
                                        : options.getToolCallbacks().size())
                                + "；toolNames=" + options.getToolNames()
                                + System.lineSeparator()
                                + "结论：本代无未授权出口被默认项注入工具（本臂零网络调用，"
                                + "仅装配期反射取值）。" + System.lineSeparator());
            } else {
                D54TestKit.appendEvidence("startup", "u12-default-options.txt",
                        "U12：getDefaultOptions() 返回非 DeepSeekChatOptions 类型="
                                + defaults.getClass().getName() + System.lineSeparator());
            }
            assertEquals(1, ctx.getBeanNamesForType(CatalogToolCallbackProvider.class).length);
            assertTrue(markerCount("tool_model_facing_mount") >= 1L,
                    "deepseek 态同样必须留下挂载日志行");
        }
    }
}
