package com.zl.d46.tool;

import com.zl.d46.access.AccessGuard;
import com.zl.d46.access.AccessPolicyService;
import com.zl.d46.access.AuthContext;
import com.zl.d46.access.AuthContextHolder;
import com.zl.d46.equipment.EquipmentInformationExtractor;
import com.zl.d46.tool.audit.ToolCallLedger;
import com.zl.d46.tool.adapter.SessionDerivedEquipmentAdapter;
import com.zl.d46.tool.port.DataUnavailableException;
import com.zl.d46.tool.port.EquipmentQueryPort;
import com.zl.d46.tool.port.SessionEquipmentFactReader;
import com.zl.d46.tool.port.model.EquipmentFactSource;
import com.zl.d46.tool.port.model.EquipmentQueryArgs;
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
 * 需求②用例五：工具执行异常（D46 §8.1 ToolExecutionFailure，四态分码 KP4）。
 *
 * <p>异常承接走 F09 既有通道（D-03 只写断言禁改语义）：RuntimeException/
 * IOException→ERROR+TOOL_UPSTREAM_ERROR；DataUnavailableException→
 * UNSUPPORTED+TOOL_DATA_UNAVAILABLE；慢源→TIMEOUT 且源调用=1（不重试）。
 * 四态共同硬断言：禁 OK/EMPTY（异常不得吞成空集）。</p>
 */
class ToolExecutionFailureTest {

    private final ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
    private final ToolArgumentValidator validator = new ToolArgumentValidator(catalog);
    private final AtomicInteger readerCalls = new AtomicInteger();
    private Path ledgerFile;
    private ToolInvokeService service;

    @SuppressWarnings("unchecked")
    private static ObjectProvider<AccessGuard> providerOf(AccessGuard guard) {
        ObjectProvider<AccessGuard> p = Mockito.mock(ObjectProvider.class);
        Mockito.when(p.getIfAvailable()).thenReturn(guard);
        return p;
    }

    private ToolInvokeService newService(SessionEquipmentFactReader reader) {
        try {
            ledgerFile = Files.createTempFile("d46-fail-", ".jsonl");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public PermissionScope scopeFor(AuthContext context) {
                return new PermissionScope(context.tenantId(), Set.of("ALL"),
                        Set.of("CNC-A01"), context.isAdmin());
            }
        };
        EquipmentQueryPort port = new SessionDerivedEquipmentAdapter(reader,
                new EquipmentInformationExtractor());
        service = new ToolInvokeService(catalog, validator,
                new ToolCallLedger(ledgerFile),
                Map.of("get_device_status", args -> port.lookupEquipmentStatus(
                        new EquipmentQueryArgs((String) args.get("deviceId"),
                                (String) args.get("deviceModel"), (String) args.get("faultCode")))),
                providerOf(new AccessGuard(policy)), policy);
        return service;
    }

    @AfterEach
    void tearDown() {
        AuthContextHolder.clear();
        if (service != null) {
            service.shutdown();
        }
    }

    private void restoreUser() {
        AuthContextHolder.restore(new AuthContext("d46ef01", "T-A", "D-1",
                Set.of("CNC-A01"), AuthContext.ROLE_USER));
    }

    private ToolExecutionResult invoke() {
        restoreUser();
        return service.invoke(new ToolInvocationRequest("get_device_status", null,
                Map.of("deviceId", "CNC-A01"), false));
    }

    @Test
    @DisplayName("EF1 历史源抛 RuntimeException → ERROR/TOOL_UPSTREAM_ERROR，items 空，台账 1 行")
    void runtimeFailureMapsToUpstreamError() throws Exception {
        newService((actor, sid) -> {
            readerCalls.incrementAndGet();
            throw new RuntimeException("boom-fake-source");
        });
        var r = invoke();
        assertEquals(ToolStatus.ERROR, r.status());
        assertEquals(ToolReasonCode.TOOL_UPSTREAM_ERROR, r.reasonCode());
        assertTrue(r.items().isEmpty(), "异常禁降级为数据（H6）");
        assertEquals(1, Files.readAllLines(ledgerFile).size());
    }

    @Test
    @DisplayName("EF2 历史源抛 IOException（包装）→ ERROR/TOOL_UPSTREAM_ERROR")
    void ioFailureMapsToUpstreamError() {
        newService((actor, sid) -> {
            readerCalls.incrementAndGet();
            throw new IOException("disk-unreachable");
        });
        var r = invoke();
        assertEquals(ToolStatus.ERROR, r.status());
        assertEquals(ToolReasonCode.TOOL_UPSTREAM_ERROR, r.reasonCode());
        assertTrue(r.items().isEmpty());
    }

    @Test
    @DisplayName("EF3 历史层不可达（DataUnavailable）→ UNSUPPORTED/TOOL_DATA_UNAVAILABLE，禁 EMPTY（KP4）")
    void dataUnavailableStaysUnsupported() {
        newService((actor, sid) -> {
            readerCalls.incrementAndGet();
            throw new DataUnavailableException("history layer down");
        });
        var r = invoke();
        assertEquals(ToolStatus.UNSUPPORTED, r.status());
        assertEquals(ToolReasonCode.TOOL_DATA_UNAVAILABLE, r.reasonCode());
        assertTrue(r.items().isEmpty());
    }

    @Test
    @DisplayName("EF4 慢源（sleep 3.5s > 3000ms）→ TIMEOUT 且源调用=1（不重试，F09）")
    void slowSourceTimeoutNoRetry() {
        newService((actor, sid) -> {
            readerCalls.incrementAndGet();
            try {
                Thread.sleep(3500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new EquipmentFactSource("s1", actor, DeviceNotFoundTest.FACT_MESSAGES);
        });
        long t0 = System.currentTimeMillis();
        var r = invoke();
        assertTrue(System.currentTimeMillis() - t0 < 4500, "超时预算生效（约 3000ms 断开）");
        assertEquals(ToolStatus.TIMEOUT, r.status());
        assertEquals(ToolReasonCode.TOOL_TIMEOUT, r.reasonCode());
        assertTrue(r.items().isEmpty());
        assertEquals(1, readerCalls.get(), "超时禁重试（F09 语义）");
    }
}
