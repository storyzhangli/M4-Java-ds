package com.zl.d47.tool.config;

import com.zl.d47.access.AccessGuard;
import com.zl.d47.access.AccessPolicyService;
import com.zl.d47.equipment.EquipmentInformationExtractor;
import com.zl.d47.history.ChatHistoryService;
import com.zl.d47.knowledge.KnowledgeRetrievalService;
import com.zl.d47.knowledge.document.repository.KnowledgeDocumentRepository;
import com.zl.d47.rag.config.RagProperties;
import com.zl.d47.tool.ToolArgumentValidator;
import com.zl.d47.tool.ToolCallContext;
import com.zl.d47.tool.ToolCatalog;
import com.zl.d47.tool.ToolCatalogLoader;
import com.zl.d47.tool.ToolCatalogService;
import com.zl.d47.tool.ToolInvokeService;
import com.zl.d47.tool.adapter.DisabledSparePartQueryAdapter;
import com.zl.d47.tool.adapter.DisabledTicketQueryAdapter;
import com.zl.d47.tool.adapter.KnowledgeManualSearchAdapter;
import com.zl.d47.tool.adapter.SessionDerivedEquipmentAdapter;
import com.zl.d47.tool.audit.ToolCallLedger;
import com.zl.d47.tool.config.ToolProperties;
import com.zl.d47.tool.port.DocumentAttributionPort;
import com.zl.d47.tool.port.EquipmentQueryPort;
import com.zl.d47.tool.port.HistorySessionEquipmentFactReader;
import com.zl.d47.tool.port.KnowledgeDocumentAttributionReader;
import com.zl.d47.tool.port.FaultManualSearchPort;
import com.zl.d47.tool.port.SparePartQueryPort;
import com.zl.d47.tool.port.TicketQueryPort;
import com.zl.d47.tool.port.model.EquipmentQueryArgs;
import com.zl.d47.tool.port.model.ManualSearchArgs;
import com.zl.d47.tool.port.model.SparePartQueryArgs;
import com.zl.d47.tool.port.model.TicketQueryArgs;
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
    public DocumentAttributionPort documentAttributionPort(
            KnowledgeDocumentRepository documentRepository) {
        // D47/D-05 + R02/D-47R2-01：必需注入（fail-fast），杜绝"仓储缺席→恒 empty"
        // 的 fail-open 误放行；@Repository 无条件注册，无新增启动负担
        return new KnowledgeDocumentAttributionReader(documentRepository);
    }

    @Bean
    public KnowledgeManualSearchAdapter knowledgeManualSearchAdapter(
            ObjectProvider<KnowledgeRetrievalService> retrievalProvider,
            ObjectProvider<AccessGuard> guardProvider,
            DocumentAttributionPort attributionPort,
            ObjectProvider<RagProperties> ragPropertiesProvider) {
        // D47/D-05：F03 死分支复活——归因端口注入，命中级 requireDocumentVisible 真实执行
        // R02/D-47R2-05：方法名去大写开头（bean 名字符串零引用实测，改名安全）
        return new KnowledgeManualSearchAdapter(retrievalProvider, guardProvider,
                attributionPort, ragPropertiesProvider);
    }

    @Bean
    public EquipmentQueryPort equipmentQueryPort(ObjectProvider<ChatHistoryService> historyProvider,
                                                 EquipmentInformationExtractor extractor) {
        // D-02(A2)：空心 .empty() → 会话派生真数据源（extractor+history 复用，禁建表 H1）
        return new SessionDerivedEquipmentAdapter(new HistorySessionEquipmentFactReader(historyProvider),
                extractor);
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

    // FIX-B（整改 §11.2）：旧 @PreDestroy shutdownToolExecutor 为空壳（方法体仅注释，
    // service.shutdown()/shutdownNow 从不执行）。改为 destroyMethod 由容器关闭时
    // 真调用 ToolInvokeService.shutdown()（L370 shutdownNow 实现在位）。
    @Bean(destroyMethod = "shutdown")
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
                "get_device_status", equipmentExecutor(equipmentPort),
                "query_ticket", args -> ticketPort.queryTicket(new TicketQueryArgs(
                        str(args, "deviceIdentifier"), str(args, "faultCode"), str(args, "category"))),
                "query_spare_part", args -> sparePort.querySparePart(new SparePartQueryArgs(
                        str(args, "deviceModel"), str(args, "partKeyword"))));
        return new ToolInvokeService(catalog, validator, ledger, executors, guardProvider,
                policyProvider.getIfAvailable());
    }

    private static String str(Map<String, Object> args, String key) {
        Object v = args.get(key);
        return v == null ? null : String.valueOf(v);
    }

    /**
     * R02（D-04 接线闭合）：equipment 项以匿名类同时实现单/双参面——service 经
     * 双参面把 ToolCallContext 下传端口重载；单参面保留为兼容兜底（ThreadLocal 现取）。
     * 提取为 static 使件可被测试直接构造（ctx 独立通路断言，不依赖 Spring 容器）。
     */
    public static ToolInvokeService.ToolPortExecutor equipmentExecutor(EquipmentQueryPort port) {
        return new ToolInvokeService.ToolPortExecutor() {
            @Override
            public List<?> execute(Map<String, Object> args) {
                return port.lookupEquipmentStatus(toQueryArgs(args));
            }

            @Override
            public List<?> execute(Map<String, Object> args, ToolCallContext ctx) {
                return port.lookupEquipmentStatus(toQueryArgs(args), ctx);
            }
        };
    }

    private static EquipmentQueryArgs toQueryArgs(Map<String, Object> args) {
        return new EquipmentQueryArgs(str(args, "deviceId"), str(args, "deviceModel"),
                str(args, "faultCode"));
    }

    private static Integer intOrNull(Map<String, Object> args, String key) {
        Object v = args.get(key);
        return v instanceof Number n ? n.intValue() : null;
    }

    /** 未被 Bean 化但保留装配说明：4 端口清单（防误删构造依赖；R02 修正 equipment 项为现行实现）。 */
    static List<Class<?>> registeredPorts() {
        return List.of(KnowledgeManualSearchAdapter.class, SessionDerivedEquipmentAdapter.class,
                DisabledTicketQueryAdapter.class, DisabledSparePartQueryAdapter.class);
    }
}
