package com.zl.d54.tool;

import com.zl.d54.D54SpringAiApplication;
import com.zl.d54.tool.audit.ToolExecutionRecordLedger;
import com.zl.d54.tool.config.ToolProperties;
import com.zl.d54.tool.config.ToolRegistrationGuard;
import com.zl.d54.tool.config.ToolRetryPolicy;
import com.zl.d54.tool.fault.D54FaultInjectionTestConfiguration;
import com.zl.d54.tool.fault.FaultInjectingToolPortExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A15 容器装载臂（D53 §11 A15、§13「禁以文本比对代替装载臂」）。
 *
 * <p><b>为什么必须有容器臂</b>：{@code ToolRegistrationGuard} 在
 * {@code afterSingletonsInstantiated} 才把 {@link ToolRetryPolicy} 与记录账挂到
 * {@link ToolInvokeService}，纯 Java 单测走的是手工 {@code attach...}，
 * <b>证明不了"容器路径也会挂"</b>。D52 的在册教训（A06：双重 Bean 声明只在真进程
 * 启动才炸）同样适用——本类五臂全部真起 Spring 上下文。</p>
 *
 * <p>臂 1 走 {@code @SpringBootTest}（满足任务书字面要求的注解路径），
 * 臂 2–5 走 {@link SpringApplicationBuilder}（负向臂要断言"上下文启动必炸"，
 * {@code @SpringBootTest} 的失败会直接记为测试错误而非可控断言）。</p>
 */
@DisplayName("D53 容器装载臂：重试策略与执行记录账的装配面真启动取证")
class D54StartupWiringTest {

    // ==================== 臂1 @SpringBootTest 默认容器态 ====================

    @Nested
    @SpringBootTest(classes = D54SpringAiApplication.class,
            webEnvironment = SpringBootTest.WebEnvironment.NONE)
    // 注：<b>不能</b>激活 tool profile——实测 tool 轨把 pgvector/two/hybrid/rerank 全置 false 后，
    // KnowledgeDocumentLifecycleController 依赖的 DocumentVectorIndexService 缺席，
    // 整个 ApplicationContext 起不来（F17 继承缺陷组合，非本代改动造成；取证见日志
    // "APPLICATION FAILED TO START ... required a bean of type DocumentVectorIndexService"）。
    // 故容器臂沿用 D52 冒烟 arm4 口径：默认轨 + 命令行式属性覆盖。
    @TestPropertySource(properties = {
            // 必须显式压回默认轨：surefire 的 systemPropertyVariables 会把
            // spring.profiles.active 设成 tool（命令行 -Dsurefire.spring.profile=tool），
            // 而 tool 轨因 vectorindex 缺席不可整体启动（实测）。测试属性优先级高于系统属性。
            // 不显式设置 app.vectorstore.pgvector.enabled：主 yml 无此键时，
            // DocumentVectorIndexService（matchIfMissing=true）在场、
            // RerankValueExperimentRunner（无 matchIfMissing）缺席，容器才可整体启动。
            // 实测反证：手工置 true 会连带装配 RerankValueExperimentRunner，
            // 而它依赖 app.rerank.enabled=false（默认）时不存在的 LocalLexicalReranker
            // → 整上下文启动失败。该耦合为骨架既有事实，非本代改动，已如实记录。
            "spring.profiles.active=default",
            "app.tool.enabled=true",
            "app.tool.max-attempts=1",
            "app.tool.exec-record-path=docs/temp_docs/D54/startup-arm1-exec-record.jsonl"
    })
    @DisplayName("臂1 @SpringBootTest 默认容器态（max-attempts=1）")
    class Arm1SpringBootTestDefault {

        private final org.springframework.context.ApplicationContext context;

        Arm1SpringBootTestDefault(org.springframework.context.ApplicationContext context) {
            this.context = context;
        }

        @Test
        @DisplayName("W1-1 容器路径同样完成挂载：策略=不重试、记录账文件在位、零 skip")
        void guardMountsRetryPolicyAndRecordLedger() {
            ToolRegistrationGuard guard = context.getBean(ToolRegistrationGuard.class);
            ToolRetryPolicy attached = guard.attachedRetryPolicy();
            assertNotNull(attached, "容器路径未挂载重试策略＝A12 只在单测里成立");
            assertEquals(1, attached.maxAttempts(), "测试轨显式配 1，装配值必须等于配置值");
            assertTrue(attached.retryDisabled());
            assertNotNull(guard.attachedExecRecords());
            assertNotNull(guard.attachedGuard(), "预算闸与重试策略必须同一挂载点（F30）");

            ToolInvokeService service = context.getBean(ToolInvokeService.class);
            assertEquals(1, service.retryPolicySnapshot().maxAttempts());
            assertEquals(1, service.effectiveMaxAttempts(ToolSideEffect.NONE));
            assertEquals(1, service.effectiveMaxAttempts(ToolSideEffect.DB_WRITE));
            assertNotNull(service.execRecordFile(), "容器路径必须挂上执行记录账");
            assertEquals(Path.of("docs/temp_docs/D54/startup-arm1-exec-record.jsonl"),
                    service.execRecordFile(), "记录账落点必须来自 app.tool.exec-record-path");
        }

        @Test
        @DisplayName("W1-2 注入器禁进生产装配图（D-06 甲案的结构事实：上下文里零注入器 Bean）")
        void faultInjectorIsAbsentFromProductionGraph() {
            assertEquals(0, context.getBeanNamesForType(FaultInjectingToolPortExecutor.class).length,
                    "注入器一旦被生产上下文看见，就等于把故障开关交给了运维面");
            assertEquals(0, context.getBeanNamesForType(D54FaultInjectionTestConfiguration.class).length,
                    "测试侧装配面未显式引入时不得存在");
            // 记录账也<b>不是</b> Bean（由守卫现场 new，沿用预算闸同一取巧点，A4 文件上限）
            assertEquals(0, context.getBeanNamesForType(ToolExecutionRecordLedger.class).length,
                    "记录账以 Bean 形态存在＝改了装配文件，本轮未授权");
        }
    }

    // ==================== 臂2 容器态开启重试 ====================

    @Test
    @DisplayName("臂2 容器态 max-attempts=2 + 零退避：策略真生效，写面仍硬顶 1")
    void arm2RetryEnabledContainer() {
        try (ConfigurableApplicationContext ctx = boot(
                "app.tool.enabled=true",
                "app.tool.max-attempts=2",
                "app.tool.retry-initial-backoff-millis=0",
                "app.tool.retry-max-backoff-millis=0",
                "app.tool.exec-record-path=docs/temp_docs/D54/startup-arm2-exec-record.jsonl")) {
            ToolInvokeService service = ctx.getBean(ToolInvokeService.class);
            assertEquals(2, service.retryPolicySnapshot().maxAttempts());
            assertFalse(service.retryPolicySnapshot().retryDisabled());
            assertEquals(2, service.effectiveMaxAttempts(ToolSideEffect.NONE));
            assertEquals(1, service.effectiveMaxAttempts(ToolSideEffect.DB_WRITE),
                    "写面硬顶必须由容器路径同样守住（I1）");
            ToolProperties props = ctx.getBean(ToolProperties.class);
            assertEquals(2, props.getMaxAttempts(), "配置→快照→生效值三处必须同值（禁第二取值源）");
        }
    }

    // ==================== 臂3 越界配置必炸（容器级 I8）====================

    @Test
    @DisplayName("臂3 max-attempts=9 越界：容器启动必失败（不是回落默认，也不是静默夹取）")
    void arm3OutOfRangeConfigFailsStartup() {
        // Spring 会把 @Bean 工厂方法抛出的 IllegalStateException 包成
        // BeanCreationException（同为 RuntimeException），故断言基类再走异常链
        RuntimeException e = assertThrows(RuntimeException.class,
                () -> boot("app.tool.enabled=true", "app.tool.max-attempts=9"));
        assertContainsToolConfigInvalid(e);
    }

    @Test
    @DisplayName("臂4 统一不等式违规（n=3 配默认退避）：容器启动必失败")
    void arm4InequalityViolationFailsStartup() {
        RuntimeException e = assertThrows(RuntimeException.class,
                () -> boot("app.tool.enabled=true", "app.tool.max-attempts=3"));
        assertContainsToolConfigInvalid(e);
    }

    // ==================== 臂5 总开关关闭 ====================

    @Test
    @DisplayName("臂5 app.tool.enabled=false：整条工具链缺席，重试面随之缺席（零新 Bean 主链零差异）")
    void arm5DisabledMeansNoToolBeans() {
        try (ConfigurableApplicationContext ctx = boot(
                "app.tool.enabled=false",
                "app.tool.max-attempts=2")) {
            assertEquals(0, ctx.getBeanNamesForType(ToolInvokeService.class).length);
            assertEquals(0, ctx.getBeanNamesForType(ToolRegistrationGuard.class).length);
            assertEquals(0, ctx.getBeanNamesForType(ToolExecutionRecordLedger.class).length);
        }
    }

    // ==================== 辅助 ====================

    /**
     * 真起一个 NONE-web 上下文（默认轨 + 覆盖键走命令行参数，口径同 D52 冒烟 arm4）。
     *
     * <p>覆盖键<b>必须</b>经 {@code run(String...)} 以 {@code --k=v} 命令行参数传入，
     * 不能用 {@code SpringApplicationBuilder#properties}——后者写入 defaultProperties，
     * 优先级<b>低于</b> surefire 经 systemPropertyVariables 注入的
     * {@code spring.profiles.active=tool}，压不住工具轨 yml。实测：工具轨把
     * {@code app.vectorstore.pgvector.enabled} 置 false，而无条件的
     * {@code KnowledgeDocumentLifecycleController} 因 {@code DocumentVectorIndexService}
     * 缺席导致启动失败（首轮容器臂即栽在此）。</p>
     */
    private static ConfigurableApplicationContext boot(String... overrides) {
        String[] args = new String[overrides.length + 2];
        args[0] = "--spring.profiles.active=default";
        args[1] = "--app.ai.mode=mock";
        for (int i = 0; i < overrides.length; i++) {
            args[i + 2] = "--" + overrides[i];
        }
        return new SpringApplicationBuilder(D54SpringAiApplication.class)
                .web(WebApplicationType.NONE)
                .bannerMode(org.springframework.boot.Banner.Mode.OFF)
                .run(args);
    }

    private static void assertContainsToolConfigInvalid(Throwable e) {
        StringBuilder chain = new StringBuilder();
        for (Throwable t = e; t != null && t != t.getCause(); t = t.getCause()) {
            chain.append(t.getClass().getName()).append(": ").append(t.getMessage()).append(" | ");
        }
        assertTrue(chain.toString().contains("TOOL_CONFIG_INVALID"),
                "启动失败原因未落在配置校验面（禁被别的装配错误顶替）：\n" + chain);
        assertTrue(chain.toString().contains("max-attempts")
                        || chain.toString().contains("重试最坏耗时")
                        || chain.toString().contains("acquire-wait"),
                "报错文案必须指到 D53 新键，禁让运维猜是哪条约束：\n" + chain);
    }

    /** 上下文资源由 try-with-resources 关闭；本类不清理 temp_docs 记录账文件（用户自行决定）。 */
    @Test
    @DisplayName("W0 前置自检：记录账目录可创建（禁把'目录不存在'误报成'挂载失败'）")
    void recordDirectoryIsUsable() {
        Path dir = Path.of("docs/temp_docs/D54");
        assertDoesNotThrow(() -> Files.createDirectories(dir));
        assertTrue(Files.isDirectory(dir));
    }
}
