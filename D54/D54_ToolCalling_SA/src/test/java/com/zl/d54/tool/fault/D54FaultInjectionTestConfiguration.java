package com.zl.d54.tool.fault;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import java.util.List;
import java.util.Map;

/**
 * 故障注入的<b>测试侧装配面</b>（D53 §11 A5、§14 D-06 甲案）。
 *
 * <p><b>为什么必须有这个类</b>：任务书要求"故障注入必须走真实调用链"，同时硬约束
 * 「注入器禁进生产装配图」（D-06）。本类把这条边界做成<b>可断言的结构事实</b>：</p>
 * <ol>
 * <li>类文件位于 {@code src/test/java} → 生产 jar 里<b>连字节码都不存在</b>
 *     （比语料侧 {@code FaultInjectingVectorStore} 放 main 靠开关关掉的先例更严），
 *     启动臂断言 {@code context.getBeanNamesForType(注入器).length == 0}（默认态）；</li>
 * <li>唯一的生产可见入口是 {@code @TestConfiguration}——只在 {@code @SpringBootTest}
 *     显式 {@code classes = {...}} 引入时才进上下文；</li>
 * <li>即便被引入，Bean 仍受 {@code app.tool.fault-injection.enabled} 门控（默认关），
 *     形成"目录位置 + 引入方式 + 配置开关"三重独立闸（任一层关掉即零影响）。</li>
 * </ol>
 *
 * <p><b>刻意不做的事</b>：本类<b>不</b>替换 {@code ToolInvokeService} 的执行器表，也
 * <b>不</b>声明 {@code @Primary} 端口——替换 Bean 会让"被测对象"从生产链变成测试链，
 * 属 §13-5「测试绕过真实入口」。容器臂的故障注入走
 * {@code D54StartupWiringTest} 里的 {@code @DynamicPropertySource} + 真实端口的
 * 不可用态（{@code app.tool.enabled=true} 且语料面在 mock 轨本就返回
 * {@code TOOL_DATA_UNAVAILABLE}），断言的是<b>生产链自己的</b>重试判定与记录账落账。</p>
 */
@TestConfiguration(proxyBeanMethods = false)
public class D54FaultInjectionTestConfiguration {

    /** 注入器开关键（默认缺省＝关；仅测试上下文可显式置 true）。 */
    public static final String SWITCH_KEY = "app.tool.fault-injection.enabled";

    /** 注入器 Bean 名（断言"上下文里有/没有"时按名比对，禁按类型误伤）。 */
    public static final String BEAN_NAME = "d54FaultPort";

    /**
     * 仅在显式开启时提供注入器实例，供容器臂直接取用做端口装饰（不参与 service 的
     * 执行器 Map——见类注释）。默认 2 次尝试、零退避，保证容器臂时序可控。
     */
    @Bean(name = BEAN_NAME)
    @ConditionalOnProperty(prefix = "app.tool.fault-injection", name = "enabled", havingValue = "true")
    public FaultInjectingToolPortExecutor d54FaultPort() {
        return FaultInjectingToolPortExecutor.stub(SampleRows.forTest(), 1,
                FaultInjectingToolPortExecutor.Fault.OFFLINE);
    }

    /** 注入样例载荷（单行，字段名与真实视图无交集，禁伪装成业务数据）。 */
    public static final class SampleRows {
        private SampleRows() {
        }

        public static List<Map<String, Object>> forTest() {
            return List.of(Map.of("d54Sample", "fault-injection-arm"));
        }
    }
}
