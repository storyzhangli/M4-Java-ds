package com.zl.d45.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * JSONL 台账面（T-P05 / KP6 脱敏 / §6.6 21 列序 / D7 不写库）。
 */
class ToolAuditLedgerTest {

    private static final List<String> COLUMN_ORDER = List.of(
            "ts", "toolName", "catalogVersion", "riskLevel", "sideEffect",
            "actorUserId", "tenantId", "role", "action", "targetRef",
            "requestId", "traceId", "argsSha256", "paramCount", "permissionDecision",
            "status", "reasonCode", "resultCount", "elapsedMillis", "timeoutMillis",
            "remoteCalled");

    private final ToolCatalog catalog = new ToolCatalog(new ToolCatalogLoader().load());
    private Path ledgerFile;

    @AfterEach
    void tearDown() {
        AuthContextHolder.clear();
    }

    private ToolInvokeService newService() {
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public PermissionScope scopeFor(AuthContext context) {
                return new PermissionScope(context.tenantId(), Set.of("ALL"), Set.of("ALL"), true);
            }
        };
        @SuppressWarnings("unchecked")
        ObjectProvider<AccessGuard> provider = Mockito.mock(ObjectProvider.class);
        Mockito.when(provider.getIfAvailable()).thenReturn(new AccessGuard(policy));
        try {
            ledgerFile = Files.createTempFile("d45-tool-audit-", ".jsonl");
            Files.deleteIfExists(ledgerFile); // 空起点（Ledger 写时自建）
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new ToolInvokeService(catalog, new ToolArgumentValidator(catalog),
                new ToolCallLedger(ledgerFile),
                Map.of("get_device_status", args -> List.of("ok-row")),
                provider, policy);
    }

    @Test
    @DisplayName("一次拒绝=一行 JSONL；键序=§6.6 冻结 21 列序；remoteCalled 恒 false")
    void oneCallOneLineWithFrozenColumnOrder() throws IOException {
        var svc = newService();
        AuthContextHolder.restore(new AuthContext("u-audit", "T-A", "D-1", Set.of(), AuthContext.ROLE_ADMIN));
        var r = svc.invoke(new ToolInvocationRequest("get_device_status", null,
                Map.of("deviceId", "CNC-SECRET-9527", "unknownKey", "x"), false));
        svc.shutdown();
        assertEquals(ToolStatus.ARGS_INVALID, r.status());

        List<String> lines = Files.readAllLines(ledgerFile);
        assertEquals(1, lines.size());
        JsonNode row = new ObjectMapper().readTree(lines.get(0));
        assertEquals(COLUMN_ORDER, collect(row), "JSONL 键序=§6.6 冻结 21 列序");
        assertFalse(row.get("remoteCalled").asBoolean());
        assertEquals("DENY", row.get("permissionDecision").asText());
        assertEquals(r.auditEntry().traceId(), row.get("traceId").asText());
    }

    private static List<String> collect(JsonNode row) {
        List<String> keys = new java.util.ArrayList<>();
        row.fieldNames().forEachRemaining(keys::add);
        return keys;
    }

    @Test
    @DisplayName("KP6 脱敏：台账行零参数原文（deviceId 明文不出现），targetRef/argsSha256 为摘要")
    void ledgerCarriesDigestsOnly() throws IOException {
        var svc = newService();
        AuthContextHolder.restore(new AuthContext("u-audit", "T-A", "D-1", Set.of(), AuthContext.ROLE_ADMIN));
        var r = svc.invoke(new ToolInvocationRequest("get_device_status", null,
                Map.of("deviceId", "CNC-SECRET-9527"), false));
        svc.shutdown();
        assertEquals(ToolStatus.OK, r.status());
        String content = Files.readString(ledgerFile);
        assertFalse(content.contains("CNC-SECRET-9527"), "参数原文禁入台账");
        JsonNode row = new ObjectMapper().readTree(content.trim());
        assertEquals(ToolCallLedger.sha256Hex("CNC-SECRET-9527"), row.get("targetRef").asText());
        assertTrue(row.get("argsSha256").asText().matches("[0-9a-f]{64}"));
        assertEquals(1, row.get("paramCount").asInt());
        assertEquals("invoke.get_device_status", row.get("action").asText());
    }

    @Test
    @DisplayName("身份缺失路径（合法参数过 G1）：actor 三列=ANONYMOUS/NONE/NONE，仍留痕")
    void anonymousStillAudited() throws IOException {
        var svc = newService();
        AuthContextHolder.clear();
        var r = svc.invoke(new ToolInvocationRequest("get_device_status", null,
                Map.of("deviceModel", "MG-38A141"), false));
        svc.shutdown();
        assertEquals(ToolReasonCode.TOOL_DENIED_CONTEXT, r.reasonCode());
        JsonNode row = new ObjectMapper().readTree(Files.readString(ledgerFile).trim());
        assertEquals("ANONYMOUS", row.get("actorUserId").asText());
        assertEquals("NONE", row.get("tenantId").asText());
        assertEquals("NONE", row.get("role").asText());
        assertEquals("TOOL_DENIED_CONTEXT", row.get("reasonCode").asText());
    }
}
