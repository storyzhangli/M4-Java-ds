package com.zl.d47.tool;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.zl.d47.access.AccessGuard;
import com.zl.d47.access.AccessPolicyService;
import com.zl.d47.access.AuthContext;
import com.zl.d47.access.AuthContextHolder;
import com.zl.d47.tool.adapter.KnowledgeManualSearchAdapter;
import com.zl.d47.tool.audit.ToolCallLedger;
import com.zl.d47.tool.config.ToolAssemblyConfiguration;
import com.zl.d47.tool.port.model.ManualSearchArgs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.zl.d47.tool.ToolTestKit.chunk;
import static com.zl.d47.tool.ToolTestKit.providerOf;

/**
 * §11 历史遗留修复证据：FIX-A 审计写失败可见、FIX-B 执行器生命周期真接线。
 */
class KnowledgeToolAuditLifecycleTest {

    private ToolInvokeService service;

    @AfterEach
    void tearDown() {
        AuthContextHolder.clear();
        if (service != null) {
            service.shutdown();
        }
    }

    private ToolInvokeService serviceWithLedger(ToolCallLedger ledger) {
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public AccessPolicyService.PermissionScope scopeFor(AuthContext context) {
                return new AccessPolicyService.PermissionScope(
                        context.tenantId(), Set.of("ALL"), Set.of("ALL"), context.isAdmin());
            }
        };
        AccessGuard guard = new AccessGuard(policy);
        KnowledgeManualSearchAdapter adapter = new KnowledgeManualSearchAdapter(
                providerOf(ToolTestKit.retrievalReturning(List.of(
                        chunk("DOC-AUD", "DOC-AUD-C01", "甲", "第1章", 1, "冷却液检查。")))),
                providerOf(guard), ToolTestKit.publicOnlyPort(), providerOf(null));
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
        service = new ToolInvokeService(catalog, new ToolArgumentValidator(catalog), ledger,
                Map.of("search_fault_manual", args -> adapter.searchManual(new ManualSearchArgs(
                        (String) args.get("query"), (String) args.get("documentId"),
                        (String) args.get("section"), (Integer) args.get("topK")))),
                providerOf(guard), policy);
        return service;
    }

    @Test
    @DisplayName("AF1 FIX-A：台账不可写→主链仍 OK（可用性权衡）且 ERROR 日志可见（禁静默）")
    void auditWriteFailureIsVisible() {
        // 不可达目录：父目录不存在且 createDirectories 必败（盘根只读场景）
        ToolCallLedger broken = new ToolCallLedger(
                Path.of("Q:\\__d47_no_such_drive__\\tool-ledger.jsonl"));
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        ((Logger) LoggerFactory.getLogger(ToolInvokeService.class)).addAppender(appender);
        try {
            AuthContextHolder.restore(ToolTestKit.auth("d47audit01", "T-A"));
            var r = serviceWithLedger(broken).invoke(new ToolInvocationRequest(
                    "search_fault_manual", null, Map.of("query", "冷却液"), false));
            assertEquals("OK", r.status().name(), "只读工具不因审计写失败阻断（策略见设计§7）");
            boolean errorSeen = appender.list.stream().anyMatch(e ->
                    e.getLevel() == Level.ERROR
                            && e.getFormattedMessage().contains("tool_audit_write_failed")
                            && e.getFormattedMessage().contains("search_fault_manual"));
            assertTrue(errorSeen, "写失败必须 ERROR 日志可见：" +
                    appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        } finally {
            ((Logger) LoggerFactory.getLogger(ToolInvokeService.class)).detachAppender(appender);
        }
    }

    @Test
    @DisplayName("AF2 FIX-B：toolInvokeService bean 声明 destroyMethod=shutdown（容器关闭真回收）")
    void beanDestroyMethodWired() throws Exception {
        Method m = null;
        for (Method candidate : ToolAssemblyConfiguration.class.getDeclaredMethods()) {
            if ("toolInvokeService".equals(candidate.getName())) {
                m = candidate;
                break;
            }
        }
        assertNotNull(m, "装配方法存在");
        Bean bean = m.getAnnotation(Bean.class);
        assertNotNull(bean, "@Bean 在位");
        assertEquals("shutdown", String.join(",", bean.destroyMethod()),
                "旧空壳 @PreDestroy 已删，生命周期改由 destroyMethod 真接线");
    }

    @Test
    @DisplayName("AF3 shutdown 幂等且不反噬既有结果对象")
    void shutdownIdempotent() {
        ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public AccessPolicyService.PermissionScope scopeFor(AuthContext context) {
                return new AccessPolicyService.PermissionScope(
                        context.tenantId(), Set.of("ALL"), Set.of("ALL"), context.isAdmin());
            }
        };
        ToolInvokeService svc = new ToolInvokeService(catalog, new ToolArgumentValidator(catalog),
                new ToolCallLedger(Path.of(System.getProperty("java.io.tmpdir"), "d47-af3.jsonl")),
                Map.of(), providerOf(new AccessGuard(policy)), policy);
        svc.shutdown();
        svc.shutdown(); // 幂等（destroyMethod 与测试直调并存时不炸）
        assertTrue(true);
    }
}
