package com.zl.d53.tool.config;

import com.zl.d53.tool.D53TestKit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A7/A15 配置校验族：{@code app.tool.*} 四新键 + 统一不等式（D53 §5.2、§4 裁决二第 4 条）。
 *
 * <p>核心纪律是 <b>越界＝启动失败，禁静默回落默认值</b>（对齐 {@code RerankProperties}
 * 与 {@code ToolBudgetPolicy} 既有范式）。本族每一例都是"装配期就该炸"的负向臂——
 * 若某例没炸，说明带病配置能上线，那就是缺陷。</p>
 */
class ToolConfigValidationTest {

    private static ToolProperties base() {
        ToolProperties p = new ToolProperties();
        p.setEnabled(true);
        return p;
    }

    @Test
    @DisplayName("V-1 出厂默认配置必须通过校验，且默认态即「不重试」")
    void defaultsPassAndMeanNoRetry() {
        ToolProperties p = new ToolProperties();
        assertDoesNotThrow(p::requireValid);
        assertEquals(1, p.getMaxAttempts());
        assertEquals(500L, p.getRetryInitialBackoffMillis());
        assertEquals(2000L, p.getRetryMaxBackoffMillis());
        assertTrue(p.retryPolicySnapshot().retryDisabled(), "默认快照必须等价于不重试");
        assertFalse(p.retryPolicySnapshot() == ToolRetryPolicy.DEFAULT
                && p.retryPolicySnapshot().maxAttempts() != ToolRetryPolicy.MAX_ATTEMPTS_DEFAULT);
        assertEquals(ToolRetryPolicy.MAX_ATTEMPTS_DEFAULT,
                ToolRetryPolicy.DEFAULT.maxAttempts(), "默认常量与 DEFAULT 实例必须同值");
    }

    @ParameterizedTest(name = "V-2 max-attempts={0} 越界必须启动失败")
    @ValueSource(ints = {-1, 0, 4, 5, 10, Integer.MAX_VALUE})
    void maxAttemptsOutOfRangeFails(int attempts) {
        ToolProperties p = base();
        p.setMaxAttempts(attempts);
        // 不等式也可能先炸（attempts 大必然超链预算），但两者都是 TOOL_CONFIG_INVALID——
        // 故只断前缀与"必抛"，不锁死具体子句（锁死等于把实现细节当契约）。
        IllegalStateException e = assertThrows(IllegalStateException.class, p::requireValid);
        assertTrue(e.getMessage().startsWith("TOOL_CONFIG_INVALID"), "实际文案: " + e.getMessage());
    }

    @ParameterizedTest(name = "V-3 max-attempts={0}（合法区间内）且链预算配套时必须通过")
    @CsvSource({
            "1, 10000, 500, 2000",   // 默认态：250+3000+0=3250 ≤ 10000
            "2, 10000, 500, 2000",   // 250+6000+500=6750 ≤ 10000
            "3, 10000, 0, 0"         // 250+9000+0=9250 ≤ 10000（退避必须为 0 才撑得住）
    })
    void legalCombinationsPass(int attempts, int chain, long initial, long max) {
        ToolProperties p = base();
        p.setMaxAttempts(attempts);
        p.setChainBudgetMillis(chain);
        p.setRetryInitialBackoffMillis(initial);
        p.setRetryMaxBackoffMillis(max);
        assertDoesNotThrow(p::requireValid, "合法组合被误拒: n=" + attempts + " chain=" + chain);
        assertEquals(attempts, p.retryPolicySnapshot().maxAttempts());
    }

    @Test
    @DisplayName("V-4 统一不等式：n=3 配默认退避必须炸（250+9000+1500=10750 > 10000）")
    void inequalityRejectsOverBudgetThreeAttempts() {
        ToolProperties p = base();
        p.setMaxAttempts(3); // 默认 initial=500/max=2000 → Σbackoff=1500
        IllegalStateException e = assertThrows(IllegalStateException.class, p::requireValid);
        assertTrue(e.getMessage().contains("重试最坏耗时越出链预算"), "实际文案: " + e.getMessage());
        assertTrue(e.getMessage().contains("TOOL_CONFIG_INVALID"));
    }

    @Test
    @DisplayName("V-5 退避上限小于首次退避＝反向裁剪，必须拒")
    void backoffCeilingBelowInitialFails() {
        ToolProperties p = base();
        p.setRetryInitialBackoffMillis(800L);
        p.setRetryMaxBackoffMillis(500L);
        IllegalStateException e = assertThrows(IllegalStateException.class, p::requireValid);
        assertTrue(e.getMessage().startsWith("TOOL_CONFIG_INVALID"), "实际文案: " + e.getMessage());
    }

    @ParameterizedTest(name = "V-6 退避键越界 initial={0} max={1} 必须拒")
    @CsvSource({
            "-1, 2000",        // 负退避
            "500, 10001",      // 上界超 10 s
            "6000, 9000"       // 首次退避超 5 s 区间
    })
    void backoffOutOfRangeFails(long initial, long max) {
        ToolProperties p = base();
        p.setRetryInitialBackoffMillis(initial);
        p.setRetryMaxBackoffMillis(max);
        assertThrows(IllegalStateException.class, p::requireValid);
    }

    @Test
    @DisplayName("V-7 执行记录账路径默认与台账路径不同（两账分文件是 §4 裁决三的落地前提）")
    void execRecordPathIsDistinctFromLedger() {
        ToolProperties p = base();
        assertFalse(p.getExecRecordPath().isBlank());
        assertFalse(p.getExecRecordPath().equals(p.getLedgerPath()));
        p.setExecRecordPath("");
        // 空串＝路径不可用：装配点会 Path.of("") → 记录账必然写失败并计数，
        // 本代刻意不在 requireValid 里加"非空"硬约束（避免给前代校验面新增失败门禁），
        // 改由 service 的写失败计数暴露（ToolExecRecordLedgerTest L-6/L-10c 取证）。
        assertDoesNotThrow(p::requireValid, "非空校验属新增门禁，本代禁擅自升级（规则§三.3）");
    }

    @ParameterizedTest(name = "V-8 既有预算/超时键越界仍拒（本代校验链未削弱既有门禁）")
    @CsvSource({
            "timeoutMillis,0",
            "timeoutMillis,12000",
            "timeoutMaxMillis,20000",
            "chainBudgetMillis,0",
            "chainBudgetMillis,20000",
            "maxItems,0",
            "maxItems,21",
            "maxConcurrentInvocations,0",
            "maxConcurrentInvocations,17",
            "maxInvocationsPerWindow,0",
            "invocationWindowMillis,999",
            "invocationAcquireWaitMillis,-1"
    })
    void existingGatesStillFail(String key, int value) {
        ToolProperties p = base();
        switch (key) {
            case "timeoutMillis" -> p.setTimeoutMillis(value);
            case "timeoutMaxMillis" -> p.setTimeoutMaxMillis(value);
            case "chainBudgetMillis" -> p.setChainBudgetMillis(value);
            case "maxItems" -> p.setMaxItems(value);
            case "maxConcurrentInvocations" -> p.setMaxConcurrentInvocations(value);
            case "maxInvocationsPerWindow" -> p.setMaxInvocationsPerWindow(value);
            case "invocationWindowMillis" -> p.setInvocationWindowMillis(value);
            case "invocationAcquireWaitMillis" -> p.setInvocationAcquireWaitMillis(value);
            default -> throw new IllegalArgumentException("未映射的键: " + key);
        }
        IllegalStateException e = assertThrows(IllegalStateException.class, p::requireValid);
        assertTrue(e.getMessage().startsWith("TOOL_CONFIG_INVALID"), "实际文案: " + e.getMessage());
    }

    @Test
    @DisplayName("V-9 写面白名单越权（含审批动词/不在 Java 权威集）仍拒——失败恢复禁给写面开后门")
    void writeWhitelistGatesUnchanged() {
        ToolProperties a = base();
        a.setAllowWrite(true);
        assertThrows(IllegalStateException.class, a::requireValid, "空白名单不得靠默认放行");

        ToolProperties b = base();
        b.setAllowWrite(true);
        b.setWriteAllowedTools(java.util.List.of("approve_ticket_draft"));
        IllegalStateException e = assertThrows(IllegalStateException.class, b::requireValid);
        assertTrue(e.getMessage().contains("审批动词"), "实际文案: " + e.getMessage());

        ToolProperties c = base();
        c.setAllowWrite(true);
        c.setWriteAllowedTools(java.util.List.of("drop_table"));
        IllegalStateException e2 = assertThrows(IllegalStateException.class, c::requireValid);
        assertTrue(e2.getMessage().contains("Java 权威白名单"), "实际文案: " + e2.getMessage());
    }

    @Test
    @DisplayName("V-10 策略快照与三键一致，且写面收敛在快照层已生效（不依赖 catalog 等级）")
    void snapshotCarriesKeysAndWriteCap() {
        ToolProperties p = base();
        p.setMaxAttempts(3);
        p.setRetryInitialBackoffMillis(0L);
        p.setRetryMaxBackoffMillis(0L);
        p.setChainBudgetMillis(10000);
        assertDoesNotThrow(p::requireValid);
        ToolRetryPolicy snap = p.retryPolicySnapshot();
        assertEquals(3, snap.maxAttempts());
        assertEquals(0L, snap.initialBackoffMillis());
        assertEquals(0L, snap.maxBackoffMillis());
        assertEquals(1, snap.effectiveMaxAttempts(com.zl.d53.tool.ToolSideEffect.DB_WRITE),
                "写面硬顶必须在策略层就成立，禁指望调用侧自觉");
        assertEquals(3, snap.effectiveMaxAttempts(com.zl.d53.tool.ToolSideEffect.NONE));
        assertFalse(snap.retryDisabled());
        assertTrue(snap.toString().contains("retryDisabled="), "toString 需含关键诊断字段: " + snap);
    }

    @Test
    @DisplayName("V-11 测试轨 yml 的 app.tool 键集必须覆盖四新键（配置面漏键＝生产能配、测试测不到）")
    void toolTrackYmlCarriesAllD53Keys() throws java.io.IOException {
        String track = java.nio.file.Files.readString(java.nio.file.Path.of("src", "test",
                "resources", "application-tool.yml"));
        for (String key : java.util.List.of("max-attempts:", "retry-initial-backoff-millis:",
                "retry-max-backoff-millis:", "exec-record-path:")) {
            assertTrue(track.contains(key), "测试轨缺键: " + key);
        }
        String main = java.nio.file.Files.readString(java.nio.file.Path.of("src", "main",
                "resources", "application.yml"));
        for (String key : java.util.List.of("max-attempts:", "retry-initial-backoff-millis:",
                "retry-max-backoff-millis:", "exec-record-path:")) {
            assertTrue(main.contains(key), "主配置缺键: " + key);
        }
        // 主配置默认值必须与 Java 常量同口径（n=1）
        assertTrue(main.contains("APP_TOOL_MAX_ATTEMPTS:1"),
                "主配置 max-attempts 默认必须是 1（在册「不重试」语义）");
    }

    @Test
    @DisplayName("V-12 挂载后的 service 快照与策略实例同源（禁装配读一套、运行用另一套）")
    void mountedSnapshotMatchesAttachedPolicy() {
        ToolProperties p = D53TestKit.writeProps(2);
        p.setRetryInitialBackoffMillis(0L);
        p.setRetryMaxBackoffMillis(0L);
        p.setChainBudgetMillis(10000);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(com.zl.d53.tool.D53TestKit.MANUAL,
                com.zl.d53.tool.fault.FaultInjectingToolPortExecutor
                        .stub(D53TestKit.rows(1), 0,
                                com.zl.d53.tool.fault.FaultInjectingToolPortExecutor.Fault.NONE),
                p, p.retryPolicySnapshot())) {
            assertEquals(2, h.service().retryPolicySnapshot().maxAttempts());
            assertEquals(2, h.service().effectiveMaxAttempts(com.zl.d53.tool.ToolSideEffect.NONE));
            assertEquals(1, h.service().effectiveMaxAttempts(com.zl.d53.tool.ToolSideEffect.DB_WRITE));
            assertTrue(h.service().execRecordSkippedTotal() == 0, "记录账已挂载，禁计 skip");
        }
    }
}
