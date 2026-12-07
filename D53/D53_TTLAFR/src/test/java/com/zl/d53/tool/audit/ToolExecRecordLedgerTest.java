package com.zl.d53.tool.audit;

import com.zl.d53.tool.D53TestKit;
import com.zl.d53.tool.ToolExecutionResult;
import com.zl.d53.tool.ToolInvokeService;
import com.zl.d53.tool.ToolReasonCode;
import com.zl.d53.tool.ToolStatus;
import com.zl.d53.tool.config.ToolRetryPolicy;
import com.zl.d53.tool.fault.FaultInjectingToolPortExecutor;
import com.zl.d53.tool.fault.FaultInjectingToolPortExecutor.Fault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A9 族：工具执行记录账（D53 §4 裁决三、§5.2 列口径、§11 A9）。
 *
 * <p>本代最关键的设计取舍是<b>另立第 2 账而不是给 21 列权威台账扩列</b>
 * （D-02 甲案：扩列属 L1 硬熔断，未获授权）。因此本族必须证明两件事：</p>
 * <ol>
 * <li><b>两账同源可 JOIN</b>——{@code traceId/requestId/finalStatus/finalReasonCode}
 * 四列逐行相等（同源取值：{@code ToolInvokeService#writeExecutionRecord} 直接吃
 * 刚构造的 {@link ToolCallLedgerEntry}，非二次推导）；</li>
 * <li><b>权威台账零漂移</b>——重试把端口调用放大到 3 次，台账仍恰好 1 行、
 * 仍是 21 列、列序不变（I5）。</li>
 * </ol>
 */
class ToolExecRecordLedgerTest {

    private static final List<String> FROZEN_COLUMNS = List.of(
            "traceId", "requestId", "toolName", "sideEffect", "attemptCount", "firstAttemptAt",
            "lastAttemptEndAt", "elapsedMillis", "budgetGate", "admitted", "perTurn",
            "chainUsedMillis", "faultKind", "finalStatus", "finalReasonCode");

    @AfterEach
    void signOut() {
        D53TestKit.signOut();
    }

    private static ToolExecutionRecord record(String trace, String attempt, String faultKind) {
        return new ToolExecutionRecord(trace, "req-" + trace, "search_fault_manual", "NONE",
                Integer.parseInt(attempt), "2026-12-07T10:00:00Z", "2026-12-07T10:00:03Z",
                3001L, "NONE", true, 1, 3001L, faultKind, "TIMEOUT", "TOOL_TIMEOUT");
    }

    // ==================== 列口径冻结 ====================

    @Test
    @DisplayName("L-1 toOrderedMap 键序＝§5.2 冻结的 15 列顺序，多一列少一列都算失败")
    void columnOrderIsFrozen() {
        Map<String, Object> m = record("t1", "1", "TIMEOUT").toOrderedMap();
        assertEquals(FROZEN_COLUMNS, new ArrayList<>(m.keySet()),
                "记录账列序是跨账对账的契约面，禁随手增删或改序");
        assertEquals(15, m.size());
    }

    @Test
    @DisplayName("L-2 record 组件数 15 且与列名一一对应（防「加字段忘加列」）")
    void recordComponentCountMatchesColumns() {
        assertEquals(15, ToolExecutionRecord.class.getRecordComponents().length,
                "实际组件：" + java.util.Arrays.toString(
                        java.util.Arrays.stream(ToolExecutionRecord.class.getRecordComponents())
                                .map(java.lang.reflect.RecordComponent::getName).toArray()));
    }

    @Test
    @DisplayName("L-3 faultKind 为 null 时键仍在位（值为 JSON null，禁缺键造成列数漂移）")
    void nullFaultKindKeepsKey() throws IOException {
        Path dir = Files.createTempDirectory("d53-null-kinds");
        ToolExecutionRecordLedger sink = new ToolExecutionRecordLedger(dir.resolve("r.jsonl"));
        assertTrue(sink.write(record("t-null", "1", null)));
        String line = Files.readString(dir.resolve("r.jsonl"), StandardCharsets.UTF_8);
        assertTrue(line.contains("\"faultKind\""), "faultKind 键必须存在：" + line);
        assertTrue(line.contains("\"faultKind\":null"), "无故障结局必须记 null，禁记空串冒充");
    }

    @Test
    @DisplayName("L-4 admitted=false 序列化保持布尔原值（禁被 String.valueOf 吃成字符串）")
    void booleanFieldStaysBoolean() throws IOException {
        Path dir = Files.createTempDirectory("d53-bool");
        ToolExecutionRecordLedger sink = new ToolExecutionRecordLedger(dir.resolve("r.jsonl"));
        ToolExecutionRecord rejected = new ToolExecutionRecord("t-b", "req-b", "query_ticket",
                "NONE", 0, null, null, 12L, "INVOCATION_WINDOW", false, 16, 9000L,
                null, "DENIED", "TOOL_TIMEOUT");
        assertTrue(sink.write(rejected));
        Map<String, Object> row = D53TestKit.readJsonl(dir.resolve("r.jsonl")).get(0);
        assertEquals(Boolean.FALSE, row.get("admitted"), "实际类型：" + row.get("admitted").getClass());
        assertEquals(0, D53TestKit.intOf(row, "attemptCount"), "无尝试如实记 0");
        assertEquals("INVOCATION_WINDOW", row.get("budgetGate"));
    }

    // ==================== 写入语义 ====================

    @Test
    @DisplayName("L-5 追加语义：两次 write 得两行，禁覆盖首行")
    void appendNeverOverwrites() throws IOException {
        Path dir = Files.createTempDirectory("d53-append");
        Path file = dir.resolve("r.jsonl");
        ToolExecutionRecordLedger sink = new ToolExecutionRecordLedger(file);
        assertTrue(sink.write(record("t-a1", "1", "TIMEOUT")));
        assertTrue(sink.write(record("t-a2", "3", "RETRY_EXHAUSTED")));
        List<Map<String, Object>> rows = D53TestKit.readJsonl(file);
        assertEquals(2, rows.size());
        assertEquals("t-a1", rows.get(0).get("traceId"), "首行被覆盖＝观测账失去历史");
        assertEquals(3, D53TestKit.intOf(rows.get(1), "attemptCount"));
        assertEquals(file, sink.file(), "file() 必须回显真实落点（验收件取证源）");
    }

    @Test
    @DisplayName("L-6 写失败一律返回 false 且不抛（禁让观测账故障把业务调用变红）")
    void writeFailuresAreReportedNotThrown() throws IOException {
        Path dir = Files.createTempDirectory("d53-fail");
        assertFalse(new ToolExecutionRecordLedger(dir.resolve("ok.jsonl")).write(null),
                "null 记录应判写失败（禁抛 NPE）");
        assertFalse(new ToolExecutionRecordLedger(dir).write(record("t-x", "1", "TIMEOUT")),
                "落点指向目录本身＝必然失败，必须返回 false");
    }

    @Test
    @DisplayName("L-7 父目录不存在时自动建目录（沿用 ToolCallLedger 行为，禁首次调用即丢记录）")
    void parentDirectoriesAreCreated() throws IOException {
        Path base = Files.createTempDirectory("d53-mkdir");
        Path deep = base.resolve("a").resolve("b").resolve("r.jsonl");
        assertTrue(new ToolExecutionRecordLedger(deep).write(record("t-d", "2", "OFFLINE")));
        assertTrue(Files.exists(deep));
        assertEquals(1, D53TestKit.readJsonl(deep).size());
    }

    @Test
    @DisplayName("L-8 强类型读回逐字段一致（round-trip，防列名/类型漂移在下游才炸）")
    void roundTripIsFieldFaithful() throws IOException {
        Path dir = Files.createTempDirectory("d53-round");
        Path file = dir.resolve("r.jsonl");
        ToolExecutionRecord src = record("t-rt", "3", "RETRY_EXHAUSTED");
        assertTrue(new ToolExecutionRecordLedger(file).write(src));
        ToolExecutionRecord back = D53TestKit.readRecords(file).get(0);
        assertEquals(src, back, "读回必须与写入等值（record 逐组件 equals）");
        assertEquals(3, back.attemptCount());
        assertEquals("RETRY_EXHAUSTED", back.faultKind());
        assertEquals(3001L, back.elapsedMillis());
    }

    @Test
    @DisplayName("L-9 行分隔符随 System.lineSeparator（原始证据真实形态，禁为凑 LF 口径改写）")
    void lineSeparatorFollowsPlatform() throws IOException {
        Path dir = Files.createTempDirectory("d53-sep");
        Path file = dir.resolve("r.jsonl");
        ToolExecutionRecordLedger sink = new ToolExecutionRecordLedger(file);
        sink.write(record("t-s1", "1", "TIMEOUT"));
        sink.write(record("t-s2", "1", "TIMEOUT"));
        String raw = Files.readString(file, StandardCharsets.UTF_8);
        String sep = System.lineSeparator();
        assertEquals(1, java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(sep))
                .matcher(raw.substring(0, raw.length() - sep.length())).results().count(),
                "两行之间应恰好一个平台分隔符，实测 sep 字节数=" + sep.length());
    }

    // ==================== 并发完整性 ====================

    @Test
    @DisplayName("L-10 并发写 16×5 次：80 行全部可解析且无撕裂（synchronized 单点写入）")
    void concurrentWritesDoNotTear() throws Exception {
        Path dir = Files.createTempDirectory("d53-conc");
        Path file = dir.resolve("r.jsonl");
        ToolExecutionRecordLedger sink = new ToolExecutionRecordLedger(file);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch start = new CountDownLatch(1);
        List<java.util.concurrent.Future<Boolean>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < 16; t++) {
                final int tid = t;
                futures.add(pool.submit(() -> {
                    start.await();
                    int ok = 0;
                    for (int i = 0; i < 5; i++) {
                        ok += sink.write(record("ct" + tid + "-" + i, String.valueOf(i + 1),
                                i == 4 ? "RETRY_EXHAUSTED" : "OFFLINE")) ? 1 : 0;
                    }
                    return ok == 5;
                }));
            }
            start.countDown();
            for (var f : futures) {
                assertTrue(f.get(20, TimeUnit.SECONDS), "并发写出现失败行");
            }
        } finally {
            pool.shutdownNow();
        }
        List<Map<String, Object>> rows = D53TestKit.readJsonl(file);
        assertEquals(80, rows.size(), "行数不符即存在覆盖或撕裂");
        Set<String> traces = new LinkedHashSet<>();
        for (Map<String, Object> row : rows) {
            traces.add(String.valueOf(row.get("traceId")));
            assertNotNull(row.get("finalStatus"), "行内字段缺失＝半行写入");
        }
        assertEquals(80, traces.size(), "traceId 重复＝两线程串写同一行");
    }

    // ==================== 跨账对账（本代裁决三的核心验收）====================

    @Test
    @DisplayName("L-11 跨账对账：台账行数恒 1/调用，记录账 attemptCount 随重试放大，四键逐行相等")
    void twoAccountsReconcilePerCall() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        FaultInjectingToolPortExecutor alwaysFail =
                FaultInjectingToolPortExecutor.always(null, Fault.OFFLINE);
        FaultInjectingToolPortExecutor ok =
                FaultInjectingToolPortExecutor.stub(D53TestKit.rows(1), 0, Fault.NONE);
        java.util.Map<String, ToolInvokeService.ToolPortExecutor> executors = new java.util.LinkedHashMap<>();
        executors.put(D53TestKit.MANUAL, alwaysFail);
        executors.put(D53TestKit.DEVICE_STATUS, ok);
        try (D53TestKit.Harness h = D53TestKit.harness(D53TestKit.readOnlyProps(), executors,
                ToolRetryPolicy.of(3, 0L, 0L), null)) {

            h.service().invoke(D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));
            h.service().invoke(D53TestKit.request(D53TestKit.DEVICE_STATUS,
                    Map.of("deviceId", D53TestKit.DEVICE)));

            List<Map<String, Object>> ledger = h.ledgerLines();
            List<Map<String, Object>> records = h.recordLines();
            assertEquals(2, ledger.size(), "权威台账必须 1 行/调用（重试不得多记）");
            assertEquals(2, records.size(), "观测账同样 1 行/调用");
            assertEquals(3, alwaysFail.callCount(), "只读面离线应重投到上界 3");
            assertEquals(1, ok.callCount());

            for (int i = 0; i < 2; i++) {
                Map<String, Object> l = ledger.get(i);
                Map<String, Object> r = records.get(i);
                assertEquals(l.get("traceId"), r.get("traceId"), "第 " + i + " 行 traceId 不同源");
                assertEquals(l.get("requestId"), r.get("requestId"));
                assertEquals(l.get("status"), r.get("finalStatus"), "状态两账口径漂移");
                assertEquals(l.get("reasonCode"), r.get("finalReasonCode"), "码两账口径漂移");
                assertEquals(l.get("toolName"), r.get("toolName"));
                assertEquals(l.get("sideEffect"), r.get("sideEffect"));
            }
            assertEquals(3, D53TestKit.intOf(records.get(0), "attemptCount"));
            assertEquals("RETRY_EXHAUSTED", D53TestKit.str(records.get(0), "faultKind"));
            assertEquals(1, D53TestKit.intOf(records.get(1), "attemptCount"));
            assertFalse(records.get(0).get("traceId").equals(records.get(1).get("traceId")));
            assertEquals(21, ledger.get(0).keySet().size(),
                    "21 列权威台账列数漂移＝动了前代冻结件（I5）");
            assertEquals(FROZEN_COLUMNS.size(), records.get(0).keySet().size());
            assertFalse(ledger.get(0).keySet().contains("attemptCount"),
                    "重试轨迹禁混进权威台账（分账即分账）");
        }
    }

    @Test
    @DisplayName("L-12 两账落点必须分文件（同文件即「扩列」的等价违规）")
    void twoAccountsUseDifferentFiles() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL,
                FaultInjectingToolPortExecutor.stub(D53TestKit.rows(1), 0, Fault.NONE),
                D53TestKit.readOnlyProps(), ToolRetryPolicy.DEFAULT)) {
            h.service().invoke(D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));
            assertNotNull(h.service().execRecordFile());
            assertFalse(h.ledgerFile().equals(h.recordFile()), "两账同文件＝把观测列写进了权威账");
            assertTrue(Files.size(h.recordFile()) > 0, "记录账应已落盘");
            assertEquals(ToolStatus.OK, h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响"))).status());
            assertEquals(2, h.recordLines().size());
            assertEquals(2, h.ledgerLines().size());
        }
    }

    @Test
    @DisplayName("L-13 默认配置的记录账落点取自 app.tool.exec-record-path（非硬编码第二套口径）")
    void defaultRecordPathComesFromProperties() {
        com.zl.d53.tool.config.ToolProperties p = new com.zl.d53.tool.config.ToolProperties();
        assertEquals("docs/temp_docs/D53/tool-exec-record.jsonl", p.getExecRecordPath());
        assertFalse(p.getExecRecordPath().equals(p.getLedgerPath()),
                "默认路径必须与台账分文件（ledger-path 逐字不动，I5）");
        assertEquals("docs/temp_docs/D53/tool-ledger.jsonl", p.getLedgerPath());
    }

    @Test
    @DisplayName("L-14 结局码族：TIMEOUT 臂记录账 finalReasonCode 必为 TOOL_TIMEOUT 而非 TOOL_EMPTY")
    void timeoutIsNotWashedIntoEmpty() throws IOException {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.MANUAL,
                FaultInjectingToolPortExecutor.always(null, Fault.TIMEOUT),
                D53TestKit.readOnlyProps(), ToolRetryPolicy.DEFAULT)) {
            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.MANUAL, D53TestKit.manualArgs("异响")));
            assertEquals(ToolStatus.TIMEOUT, r.status());
            assertEquals(ToolReasonCode.TOOL_TIMEOUT, r.reasonCode());
            assertEquals("TOOL_TIMEOUT", D53TestKit.str(h.lastRecord(), "finalReasonCode"),
                    "超时禁被洗成 EMPTY（在册文案：超时记 TOOL_TIMEOUT，禁吞成 EMPTY）");
            assertEquals(0, r.items().size());
            assertEquals(0, r.totalCount());
        }
    }
}
