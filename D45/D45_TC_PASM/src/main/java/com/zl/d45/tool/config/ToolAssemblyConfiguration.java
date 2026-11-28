package com.zl.d45.tool.config;

import com.zl.d45.access.AccessGuard;
import com.zl.d45.access.AccessPolicyService;
import com.zl.d45.knowledge.KnowledgeRetrievalService;
import com.zl.d45.tool.ToolArgumentValidator;
import com.zl.d45.tool.ToolCatalog;
import com.zl.d45.tool.ToolCatalogLoader;
import com.zl.d45.tool.ToolCatalogService;
import com.zl.d45.tool.ToolInvokeService;
import com.zl.d45.tool.adapter.DisabledSparePartQueryAdapter;
import com.zl.d45.tool.adapter.DisabledTicketQueryAdapter;
import com.zl.d45.tool.adapter.KnowledgeManualSearchAdapter;
import com.zl.d45.tool.adapter.SessionScopedEquipmentAdapter;
import com.zl.d45.tool.audit.ToolCallLedger;
import com.zl.d45.tool.port.EquipmentQueryPort;
import com.zl.d45.tool.port.FaultManualSearchPort;
import com.zl.d45.tool.port.SparePartQueryPort;
import com.zl.d45.tool.port.TicketQueryPort;
import com.zl.d45.tool.port.model.EquipmentQueryArgs;
import com.zl.d45.tool.port.model.ManualSearchArgs;
import com.zl.d45.tool.port.model.SparePartQueryArgs;
import com.zl.d45.tool.port.model.TicketQueryArgs;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 工具面装配（app.tool.enabled=true 才生效；关闭态容器零新 Bean、主链路零行为差异——评审 Q9）。
 *
 * <p>不动 service/DeepSeekAiChatService（D6：真实模型轮挂载属 A1 授权项，本轮零 ChatClient
 * 接线）。端口→执行器映射为唯一新增挂载点。</p>
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ToolProperties.class)
@ConditionalOnProperty(prefix = "app.tool", name = "enabled", havingValue = "true")
public class ToolAssemblyConfiguration {

    @Bean
    public ToolCatalogLoader toolCatalogLoader() {
        return new ToolCatalogLoader();
    }

    @Bean
    public ToolCatalog toolCatalog(ToolCatalogLoader loader) {
        return new ToolCatalog(loader.load());
    }

    @Bean
    public ToolArgumentValidator toolArgumentValidator(ToolCatalog catalog) {
        return new ToolArgumentValidator(catalog);
    }

    @Bean
    public ToolCallLedger toolCallLedger(ToolProperties properties) {
        properties.requireValid();
        return new ToolCallLedger(Path.of(properties.getLedgerPath()));
    }

    @Bean
    public KnowledgeManualSearchAdapter KnowledgeManualSearchAdapter(
            ObjectProvider<KnowledgeRetrievalService> retrievalProvider,
            ObjectProvider<AccessGuard> guardProvider) {
        return new KnowledgeManualSearchAdapter(retrievalProvider, guardProvider);
    }

    @Bean
    public EquipmentQueryPort equipmentQueryPort() {
        return SessionScopedEquipmentAdapter.empty(); // 无会话事实源=EMPTY 诚实口径（H4）
    }

    @Bean
    public TicketQueryPort ticketQueryPort() {
        return new DisabledTicketQueryAdapter();
    }

    @Bean
    public SparePartQueryPort sparePartQueryPort() {
        return new DisabledSparePartQueryAdapter();
    }

    @Bean
    public ToolCatalogService toolCatalogService(ToolCatalog catalog) {
        return new ToolCatalogService(catalog);
    }

    @Bean
    public ToolInvokeService toolInvokeService(ToolCatalog catalog,
                                               ToolArgumentValidator validator,
                                               ToolCallLedger ledger,
                                               KnowledgeManualSearchAdapter manualPort,
                                               EquipmentQueryPort equipmentPort,
                                               TicketQueryPort ticketPort,
                                               SparePartQueryPort sparePort,
                                               ObjectProvider<AccessGuard> guardProvider,
                                               ObjectProvider<AccessPolicyService> policyProvider) {
        Map<String, ToolInvokeService.ToolPortExecutor> executors = Map.of(
                "search_fault_manual", args -> manualPort.searchManual(new ManualSearchArgs(
                        str(args, "query"), str(args, "documentId"), str(args, "section"),
                        intOrNull(args, "topK"))),
                "get_device_status", args -> equipmentPort.lookupEquipmentStatus(
                        new EquipmentQueryArgs(str(args, "deviceId"), str(args, "deviceModel"),
                                str(args, "faultCode"))),
                "query_ticket", args -> ticketPort.queryTicket(new TicketQueryArgs(
                        str(args, "deviceIdentifier"), str(args, "faultCode"), str(args, "category"))),
                "query_spare_part", args -> sparePort.querySparePart(new SparePartQueryArgs(
                        str(args, "deviceModel"), str(args, "partKeyword"))));
        return new ToolInvokeService(catalog, validator, ledger, executors, guardProvider,
                policyProvider.getIfAvailable());
    }

    @PreDestroy
    public void shutdownToolExecutor() {
        // ToolInvokeService 持有虚拟线程执行器；容器关闭时由 GC 自然终止（虚拟线程 per-task）
    }

    private static String str(Map<String, Object> args, String key) {
        Object v = args.get(key);
        return v == null ? null : String.valueOf(v);
    }

    private static Integer intOrNull(Map<String, Object> args, String key) {
        Object v = args.get(key);
        return v instanceof Number n ? n.intValue() : null;
    }

    /** 未被 Bean 化但保留装配说明：4 端口清单（防误删构造依赖）。 */
    static List<Class<?>> registeredPorts() {
        return List.of(KnowledgeManualSearchAdapter.class, SessionScopedEquipmentAdapter.class,
                DisabledTicketQueryAdapter.class, DisabledSparePartQueryAdapter.class);
    }
}
