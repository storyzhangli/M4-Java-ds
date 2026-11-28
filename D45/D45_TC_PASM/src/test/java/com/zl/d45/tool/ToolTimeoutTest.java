package com.zl.d45.tool;

import com.zl.d45.access.AccessGuard;
import com.zl.d45.access.AccessPolicyService;
import com.zl.d45.access.AuthContext;
import com.zl.d45.access.AuthContextHolder;
import com.zl.d45.tool.audit.ToolCallLedger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 超时与预算（KP8 / G-4 / G-6）：端口超时→TIMEOUT+零重试；跨线程身份快照生效；
 * 结果裁剪 totalCount 保留裁剪前命中数（maxResultItems=5）。
 */
class ToolTimeoutTest {

    private final ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
    private ToolInvokeService service;

    @AfterEach
    void tearDown() {
        AuthContextHolder.clear();
        if (service != null) {
            service.shutdown();
        }
    }

    @SuppressWarnings("unchecked")
    private ToolInvokeService newService(Map<String, ToolInvokeService.ToolPortExecutor> executors) {
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public PermissionScope scopeFor(AuthContext context) {
                return new PermissionScope(context.tenantId(), Set.of("ALL"), Set.of("ALL"), true);
            }
        };
        ObjectProvider<AccessGuard> provider = Mockito.mock(ObjectProvider.class);
        Mockito.when(provider.getIfAvailable()).thenReturn(new AccessGuard(policy));
        Path ledger;
        try {
            ledger = Files.createTempFile("d45-tool-timeout-", ".jsonl");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        service = new ToolInvokeService(catalog, new ToolArgumentValidator(catalog),
                new ToolCallLedger(ledger), executors, provider, policy);
        return service;
    }

    private void login() {
        AuthContextHolder.restore(new AuthContext("u-timeout", "T-A", "D-1", Set.of(), AuthContext.ROLE_ADMIN));
    }

    @Test
    @DisplayName("端口超预算 → TIMEOUT + items 空 + 零重试（调用计数=1，KP8）")
    void slowPortTimesOutWithoutRetry() {
        AtomicInteger calls = new AtomicInteger();
        int budget = catalog.get("search_fault_manual").timeoutMillis(); // 契约=3000
        var svc = newService(Map.of("search_fault_manual", args -> {
            calls.incrementAndGet();
            Thread.sleep(budget + 1500L); // 越过预算（executor 声明 throws Exception）
            return java.util.List.of("late-hit");
        }));
        login();
        long t0 = System.currentTimeMillis();
        var r = svc.invoke(new ToolInvocationRequest("search_fault_manual", null,
                Map.of("query", "coolant leak"), false));
        long waited = System.currentTimeMillis() - t0;
        assertEquals(ToolStatus.TIMEOUT, r.status());
        assertEquals(ToolReasonCode.TOOL_TIMEOUT, r.reasonCode());
        assertTrue(r.items().isEmpty(), "超时零数据出栈（G-4）");
        assertTrue(r.elapsedMillis() >= budget, "elapsed>=预算");
        assertTrue(waited < budget + 1400L, "调用方在预算附近返回，不等待慢端口全程: " + waited);
        assertEquals(1, calls.get(), "超时不重试（KP8）");
        assertEquals(budget, r.timeoutMillis());
    }

    @Test
    @DisplayName("虚拟线程执行体可见服务端身份（F08 snapshot/restore 跨线程传播）")
    void identityPropagatesToPortThread() {
        var svc = newService(Map.of("search_fault_manual", args ->
                java.util.List.of(AuthContextHolder.get() == null ? "LOST" : "SEEN")));
        login();
        var r = svc.invoke(new ToolInvocationRequest("search_fault_manual", null,
                Map.of("query", "servo tuning"), false));
        assertEquals(ToolStatus.OK, r.status());
        assertEquals(java.util.List.of("SEEN"), r.items());
    }

    @Test
    @DisplayName("命中 7 条 → items 裁剪至 5、totalCount=7（maxResultItems 契约）")
    void resultTrimmedWithTotalPreserved() {
        var svc = newService(Map.of("get_device_status", args ->
                java.util.List.of("r1", "r2", "r3", "r4", "r5", "r6", "r7")));
        login();
        var r = svc.invoke(new ToolInvocationRequest("get_device_status", null,
                Map.of("deviceModel", "MG-38A141"), false));
        assertEquals(ToolStatus.OK, r.status());
        assertEquals(5, r.items().size());
        assertEquals(7, r.totalCount());
    }

    @Test
    @DisplayName("空命中 → EMPTY + TOOL_EMPTY（与 OK、拒绝三态分码，KP5）")
    void emptyResultDistinctCode() {
        var svc = newService(Map.of("get_device_status", args -> java.util.List.of()));
        login();
        var r = svc.invoke(new ToolInvocationRequest("get_device_status", null,
                Map.of("deviceModel", "MG-38A141"), false));
        assertEquals(ToolStatus.EMPTY, r.status());
        assertEquals(ToolReasonCode.TOOL_EMPTY, r.reasonCode());
    }
}
