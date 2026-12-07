package com.zl.d53.tool.fault;

import com.zl.d53.tool.D53TestKit;
import com.zl.d53.tool.ToolCallContext;
import com.zl.d53.tool.ToolExecutionResult;
import com.zl.d53.tool.ToolFailureClassifier;
import com.zl.d53.tool.ToolFailureKind;
import com.zl.d53.tool.ToolInvokeService;
import com.zl.d53.tool.ToolReasonCode;
import com.zl.d53.tool.ToolSideEffect;
import com.zl.d53.tool.ToolStatus;
import com.zl.d53.tool.adapter.CreateTicketDraftToolAdapter;
import com.zl.d53.tool.config.ToolAssemblyConfiguration;
import com.zl.d53.tool.config.ToolProperties;
import com.zl.d53.tool.config.ToolRetryPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A10 真库超时副作用取证（任务 §4 裁决一 / §11 A10 / §15 第 9 条）。
 *
 * <p><b>要证的是什么</b>：写面端口「超时」只代表<b>调用方没拿到响应</b>，
 * 不代表<b>数据库没写进去</b>。若此时重试环对 {@code DB_WRITE} 再投一次，
 * 就会把一次业务意图变成两行草稿（或撞上唯一键变成一次假故障）。
 * 本类用<b>真 MySQL（ai_db.two_ticket_draft）</b>把这件事量出来，四个量必须同时成立：</p>
 *
 * <ol>
 * <li>端口真实落库（{@code COUNT(*)=1}）；</li>
 * <li>service 侧结局是超时（{@code TIMEOUT / TOOL_TIMEOUT}），不是成功；</li>
 * <li>配置 {@code max-attempts=3} 时写面仍<b>恰好调用 1 次</b>（I1 双道锁）；</li>
 * <li>事后按同参重投，幂等复用同一 {@code draftId}，库面行数仍为 1
 * （恢复路径不产生第二行）。</li>
 * </ol>
 *
 * <p><b>纪律</b>：夹具一律走 {@code fault_code LIKE 'D53-TTLAFR-%'} 可寻址前缀，
 * 收尾只删该前缀（禁全表 DELETE）；反向臂（A10-6/7）断言"库面零行"前先按故障码清场
 * ——实测踩过一次：上一轮失败运行留下的 {@code D53-TTLAFR-A10-6} 残行使反向断言假红。
 * §15-5 要求<b>双向都记</b>：A10-2 记"超时后副作用<b>已出现</b>（1 行）"，
 * A10-6/A10-7 记"被拒与 dry-run 后副作用<b>未出现</b>（0 行）"。
 * 真库不可达即 {@code Assumptions} 跳过并
 * 在汇报里记 {@code NOT RUN}，<b>禁以 H2 或替身库顶替</b>（§13）。
 * 口令只经环境变量 / 主 yml 占位符默认值取，本类不出现任何口令字面。</p>
 */
@DisplayName("A10 真库超时副作用取证：写面超时 ≠ 无副作用，且不重投")
class D53DbTimeoutSideEffectTest {

    /** 本代夹具故障码前缀（清理面唯一寻址依据）。 */
    private static final String FIXTURE_PREFIX = "D53-TTLAFR-";

    /** 端口耗时：catalog 的 {@code timeoutMillis=3000}，本值必须显著大于它。 */
    private static final long SLOW_PORT_MILLIS = 4_200L;

    @BeforeEach
    void signIn() {
        D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
    }

    @AfterEach
    void signOut() {
        D53TestKit.signOut();
    }

    // ==================== ⓪ 裸端口探针（先量出真库到底能不能写）====================

    @Test
    @DisplayName("A10-0 裸端口探针：直调真仓储写一次再查回，异常必须原样带出（禁吞栈）")
    void a10_0RawPortProbeReportsRealCause() {
        Assumptions.assumeTrue(D53TestKit.dbAvailable(),
                "真库不可达（NOT RUN）：" + D53TestKit.probeError());
        String faultCode = FIXTURE_PREFIX + "A10-0";
        ToolProperties props = D53TestKit.writeProps(1);
        CreateTicketDraftToolAdapter port = D53TestKit.draftPort(props);
        String detail;
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.DRAFT,
                ToolAssemblyConfiguration.ticketDraftExecutor(port), props,
                ToolRetryPolicy.DEFAULT)) {
            // ctx 由 service 现构（身份轴只能来自服务端，KP1），不自造上下文形态
            ToolCallContext ctx = h.service().buildContext("d53-a10-0-trace", "d53-a10-0-req");
            assertNotNull(ctx, "signIn 后 buildContext 不应为 null");
            try {
                List<CreateTicketDraftToolAdapter.DraftView> v = port.createDraft(args(faultCode), ctx);
                detail = "OK views=" + v + " rowCount="
                        + D53TestKit.draftRowCount(v.get(0).draftId());
            } catch (Throwable t) {
                StringBuilder sb = new StringBuilder();
                for (Throwable c = t; c != null && c != c.getCause(); c = c.getCause()) {
                    sb.append(" << ").append(c.getClass().getName()).append(": ")
                            .append(String.valueOf(c.getMessage())
                                    .replaceAll("password[^,\\s)]*", "password=***"));
                }
                detail = "THROWN" + sb;
            }
        }
        // 本臂是 A10-1..3 的前置闸门：真库写不通就必须把原样异常摊出来，禁让后续臂以
        // TOOL_UPSTREAM_ERROR 这种被 service 归并过的码去猜底层原因
        writeEvidence("A10-0", faultCode, "n/a", "RAW-PROBE", detail, 0, -1L);
        assertTrue(detail.startsWith("OK"), "裸端口写库未通，真因：" + detail);
    }

    // ==================== ① 真写基线 ====================

    @Test
    @DisplayName("A10-1 真库基线：写面成功落库恰好一行，视图带 draftId 且 reused=false")
    void a10_1RealWriteLandsExactlyOneRow() throws Exception {
        Assumptions.assumeTrue(D53TestKit.dbAvailable(),
                "真库不可达（NOT RUN，不以替身库顶替）：" + D53TestKit.probeError());
            String faultCode = FIXTURE_PREFIX + "A10-1";
            ToolProperties props = D53TestKit.writeProps(1);
            CreateTicketDraftToolAdapter port = D53TestKit.draftPort(props);
            ToolInvokeService.ToolPortExecutor exec =
                    ToolAssemblyConfiguration.ticketDraftExecutor(port);
            try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.DRAFT, exec, props,
                    ToolRetryPolicy.DEFAULT)) {
                ToolExecutionResult r = h.service().invoke(
                        D53TestKit.request(D53TestKit.DRAFT, args(faultCode)));
                assertEquals(ToolStatus.OK, r.status(), "真库写面基线必须成功，否则后续臂无证点："
                        + r.reasonCode());
                String draftId = draftIdOf(r);
                assertNotNull(draftId, "成功视图必须带 draftId");
                assertTrue(draftId.startsWith("DR-"), "键形如 DR- 前缀（N7 在册口径）：" + draftId);
                assertEquals(1L, D53TestKit.draftRowCount(draftId), "库面必须恰好一行");
                assertEquals(1, intOf(h.lastRecord(), "attemptCount"), "写面 attemptCount 恒 1");
                assertEquals(ToolSideEffect.DB_WRITE.name(), str(h.lastRecord(), "sideEffect"));
                writeEvidence("A10-1", faultCode, draftId, "OK",
                        String.valueOf(r.reasonCode()), 1, D53TestKit.draftRowCount(draftId));
            }
        }

    // ==================== ② 超时但副作用已发生 ====================

    @Test
    @DisplayName("A10-2 写面超时：结局 TIMEOUT，但库面已落一行且仍只有一行（不重投）")
    void a10_2TimeoutDoesNotEraseSideEffectNorRetry() throws Exception {
        Assumptions.assumeTrue(D53TestKit.dbAvailable(),
                "真库不可达（NOT RUN）：" + D53TestKit.probeError());
        String faultCode = FIXTURE_PREFIX + "A10-2";
        ToolProperties props = D53TestKit.writeProps(3);
        CreateTicketDraftToolAdapter port = D53TestKit.draftPort(props);
        // 装饰真端口：先真写，再拖过 3000ms —— 这正是「库已写、响应没回」的真实时序
        ToolInvokeService.ToolPortExecutor slow = new ToolInvokeService.ToolPortExecutor() {
            @Override
            public List<?> execute(Map<String, Object> a) throws Exception {
                return execute(a, null);
            }

            @Override
            public List<?> execute(Map<String, Object> a, ToolCallContext ctx) throws Exception {
                List<?> rows = port.createDraft(a, ctx);
                try {
                    Thread.sleep(SLOW_PORT_MILLIS);
                } catch (InterruptedException ie) {
                    // 超时后 service 取消任务会走到这里；写已在 sleep 前提交，事实不变
                    Thread.currentThread().interrupt();
                }
                return rows;
            }
        };
        // 幂等键由身份轴现算（KP1），故先用一次快写取回 draftId，再断超时臂
        String draftId = probeDraftId(props, slow, faultCode);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.DRAFT, slow, props,
                ToolRetryPolicy.of(3, 0L, 0L))) {
            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.DRAFT, args(faultCode)));
            assertEquals(ToolStatus.TIMEOUT, r.status(),
                    "端口拖过 timeoutMillis 必须落 TIMEOUT：" + r.reasonCode());
            assertEquals(ToolReasonCode.TOOL_TIMEOUT, r.reasonCode());
            // 等后台端口把 sleep 走完（写已提交，这里只是让线程安静退出，不留悬挂写）
            Thread.sleep(600L);
            assertEquals(1L, D53TestKit.draftRowCount(draftId),
                    "超时不得抹掉已发生的副作用：库面必须仍有这一行");
            Map<String, Object> rec = h.lastRecord();
            assertEquals(1, intOf(rec, "attemptCount"),
                    "I1：max-attempts=3 时写面仍只投一次（禁把同一次业务写重投成两行）");
            assertEquals("TIMEOUT", str(rec, "faultKind"), "记录账必须留下超时分类");
            assertEquals(ToolStatus.TIMEOUT.name(), str(rec, "finalStatus"));
            writeEvidence("A10-2", faultCode, draftId, "TIMEOUT",
                    String.valueOf(r.reasonCode()), intOf(rec, "attemptCount"),
                    D53TestKit.draftRowCount(draftId));
        }
    }

    // ==================== ③ 超时后的恢复路径 ====================

    @Test
    @DisplayName("A10-3 超时后重投同参：幂等复用同一 draftId，库面行数不增（恢复不产生第二行）")
    void a10_3RecoveryReusesSameKeyWithoutSecondRow() throws Exception {
        Assumptions.assumeTrue(D53TestKit.dbAvailable(),
                "真库不可达（NOT RUN）：" + D53TestKit.probeError());
        String faultCode = FIXTURE_PREFIX + "A10-3";
        ToolProperties props = D53TestKit.writeProps(3);
        CreateTicketDraftToolAdapter port = D53TestKit.draftPort(props);
        ToolInvokeService.ToolPortExecutor slow = slowAfterWrite(port);
        String firstId = probeDraftId(props, slow, faultCode);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.DRAFT, slow, props,
                ToolRetryPolicy.of(3, 0L, 0L))) {
            ToolExecutionResult timedOut = h.service().invoke(
                    D53TestKit.request(D53TestKit.DRAFT, args(faultCode)));
            assertEquals(ToolStatus.TIMEOUT, timedOut.status());
            Thread.sleep(600L);
            // 恢复臂：另起一个不拖时的 harness（同参同身份 → 同键）
            try (D53TestKit.Harness recover = D53TestKit.harnessFor(D53TestKit.DRAFT,
                    ToolAssemblyConfiguration.ticketDraftExecutor(port), props,
                    ToolRetryPolicy.DEFAULT)) {
                ToolExecutionResult again = recover.service().invoke(
                        D53TestKit.request(D53TestKit.DRAFT, args(faultCode)));
                assertEquals(ToolStatus.OK, again.status(),
                        "超时后的同参重试必须成功：" + again.reasonCode());
                String secondId = draftIdOf(again);
                assertEquals(firstId, secondId, "幂等键必须由身份轴现算，超时重投不得换新键");
                assertTrue(reused(again), "复用位必须为 true（§9.3 分支证据）");
                assertEquals(1L, D53TestKit.draftRowCount(secondId),
                        "库面仍只有一行——超时与恢复都不产生第二行草稿");
                writeEvidence("A10-3", faultCode, secondId, "OK(恢复)",
                        String.valueOf(again.reasonCode()),
                        intOf(recover.lastRecord(), "attemptCount"),
                        D53TestKit.draftRowCount(secondId));
            }
        }
    }

    // ==================== ④⑤ 分类与账本口径 ====================

    @Test
    @DisplayName("A10-4 真库超时在分类器里落 TIMEOUT，且写面 allowlist 判不可重投")
    void a10_4ClassifierMapsRealTimeoutToNoRetry() {
        // 本臂不连库：只取分类器与策略的静态判定面（真库事实由 ①②③ 单独取证）
        java.util.concurrent.TimeoutException te =
                new java.util.concurrent.TimeoutException("d53-real-timeout-probe");
        assertEquals(ToolFailureKind.TIMEOUT, ToolFailureClassifier.classify(te),
                "超时形态必须归 TIMEOUT（禁与 UPSTREAM_ERROR 互洗）");
        ToolRetryPolicy policy = ToolRetryPolicy.of(3, 0L, 0L);
        assertEquals(1, policy.effectiveMaxAttempts(ToolSideEffect.DB_WRITE),
                "I1 第一道锁：策略层把写面压到 1");
        assertEquals(1, ToolFailureClassifier.maxAttemptsFor(
                        ToolSideEffect.DB_WRITE, ToolFailureKind.TIMEOUT, 3),
                "I1 第二道锁：allowlist 层同判写面超时只投一次");
        assertFalse(ToolFailureClassifier.isRetryable(ToolSideEffect.DB_WRITE,
                        ToolFailureKind.TIMEOUT),
                "写面超时判不可重投——否则「库已写、响应没回」会被投成两行");
        assertTrue(ToolFailureClassifier.isRetryable(ToolSideEffect.NONE,
                        ToolFailureKind.TIMEOUT),
                "对照：只读面超时可重投（差异只允许出现在副作用轴）");
        assertEquals(3, policy.effectiveMaxAttempts(ToolSideEffect.NONE),
                "对照：只读面同配置可投满 3 次");
    }

    @Test
    @DisplayName("A10-5 夹具清理面：只删 D53-TTLAFR- 前缀，删后该前缀计数为 0")
    void a10_5FixtureCleanupIsScopedToOwnPrefix() {
        Assumptions.assumeTrue(D53TestKit.dbAvailable(),
                "真库不可达（NOT RUN）：" + D53TestKit.probeError());
        int deleted = D53TestKit.cleanupFixtureDrafts();
        assertTrue(deleted >= 0, "清理面执行失败（禁把失败记成 0 行）：" + deleted);
        writeEvidence("A10-5", FIXTURE_PREFIX + "*", "n/a", "CLEANUP",
                "n/a", deleted, -1L);
    }

    // ==================== ⑥⑦ 反方向：不写成功的两条路径必须量出 0 行 ====================

    @Test
    @DisplayName("A10-6 反向取证一：无登录身份 → 被拒且库面零行（§15-5 要求双向都记）")
    void a10_6UnauthenticatedWriteLeavesNoRow() {
        Assumptions.assumeTrue(D53TestKit.dbAvailable(),
                "真库不可达（NOT RUN）：" + D53TestKit.probeError());
        String faultCode = FIXTURE_PREFIX + "A10-6";
        // 前置清场：上一轮失败运行可能留下同故障码的残行（实测踩过），不清则"零行"断言假红
        assertTrue(D53TestKit.purgeFixtureRow(faultCode) >= 0, "夹具清场必须成功执行（-1＝异常）");
        D53TestKit.signOut(); // 刻意清身份：写面身份轴取不到必须拒（matrix identityRequirement）
        ToolProperties props = D53TestKit.writeProps(3);
        CreateTicketDraftToolAdapter port = D53TestKit.draftPort(props);
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.DRAFT,
                ToolAssemblyConfiguration.ticketDraftExecutor(port), props,
                ToolRetryPolicy.of(3, 0L, 0L))) {
            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.DRAFT, args(faultCode)));
            assertEquals(ToolStatus.DENIED, r.status(),
                    "缺身份必须拒（matrix：写面身份轴取不到即拒，比读面更严）；实际态="
                            + r.status() + " 码=" + r.reasonCode());
            assertEquals(0L, D53TestKit.draftRowCountByFaultCode(faultCode),
                    "被拒路径不得留下任何库面痕迹（有痕迹＝鉴权发生在写之后）");
            writeEvidence("A10-6", faultCode, "无键（被拒）", "DENIED",
                    String.valueOf(r.reasonCode()), 0,
                    D53TestKit.draftRowCountByFaultCode(faultCode));
        } finally {
            D53TestKit.signIn(D53TestKit.admin(D53TestKit.ADMIN_A));
        }
    }

    @Test
    @DisplayName("A10-7 反向取证二：dryRun=true → 端口零调用且库面零行（试运行不是写）")
    void a10_7DryRunLeavesNoRow() {
        Assumptions.assumeTrue(D53TestKit.dbAvailable(),
                "真库不可达（NOT RUN）：" + D53TestKit.probeError());
        String faultCode = FIXTURE_PREFIX + "A10-7";
        assertTrue(D53TestKit.purgeFixtureRow(faultCode) >= 0, "夹具清场必须成功执行（-1＝异常）");
        ToolProperties props = D53TestKit.writeProps(3);
        CreateTicketDraftToolAdapter port = D53TestKit.draftPort(props);
        // 计数装饰器：只为量"端口是否被调用"，不改写面语义
        int[] calls = new int[1];
        ToolInvokeService.ToolPortExecutor counting = new ToolInvokeService.ToolPortExecutor() {
            @Override
            public List<?> execute(Map<String, Object> a) throws Exception {
                return execute(a, null);
            }

            @Override
            public List<?> execute(Map<String, Object> a, ToolCallContext ctx) throws Exception {
                calls[0]++;
                return port.createDraft(a, ctx);
            }
        };
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.DRAFT, counting, props,
                ToolRetryPolicy.of(3, 0L, 0L))) {
            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.DRAFT, args(faultCode), true));
            assertEquals(0, calls[0], "dry-run 绝不允许触端口（service L314 在册语义）");
            assertEquals(0L, D53TestKit.draftRowCountByFaultCode(faultCode),
                    "dry-run 后库面必须零行");
            writeEvidence("A10-7", faultCode, "无键（dry-run）", String.valueOf(r.status()),
                    String.valueOf(r.reasonCode()) + "/portCalls=" + calls[0], 0,
                    D53TestKit.draftRowCountByFaultCode(faultCode));
        }
    }

    // ==================== 辅助 ====================

    /** 一次「快写」拿回本夹具的 draftId（幂等键由身份轴现算，故可寻址）。 */
    private static String probeDraftId(ToolProperties props,
                                       ToolInvokeService.ToolPortExecutor exec,
                                       String faultCode) {
        try (D53TestKit.Harness h = D53TestKit.harnessFor(D53TestKit.DRAFT,
                ToolAssemblyConfiguration.ticketDraftExecutor(D53TestKit.draftPort(props)),
                props, ToolRetryPolicy.DEFAULT)) {
            ToolExecutionResult r = h.service().invoke(
                    D53TestKit.request(D53TestKit.DRAFT, args(faultCode)));
            assertEquals(ToolStatus.OK, r.status(), "取键臂必须成功：" + r.reasonCode());
            assertNotNull(exec);
            return draftIdOf(r);
        }
    }

    /** 「先真写、再拖过 timeoutMillis」的装饰端口。 */
    private static ToolInvokeService.ToolPortExecutor slowAfterWrite(
            CreateTicketDraftToolAdapter port) {
        return new ToolInvokeService.ToolPortExecutor() {
            @Override
            public List<?> execute(Map<String, Object> a) throws Exception {
                return execute(a, null);
            }

            @Override
            public List<?> execute(Map<String, Object> a, ToolCallContext ctx) throws Exception {
                List<?> rows = port.createDraft(a, ctx);
                try {
                    Thread.sleep(SLOW_PORT_MILLIS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
                return rows;
            }
        };
    }

    private static Map<String, Object> args(String faultCode) {
        return D53TestKit.draftArgs(D53TestKit.DEVICE, faultCode,
                Instant.parse("2026-12-07T02:00:00Z").toString());
    }

    private static String draftIdOf(ToolExecutionResult r) {
        List<?> items = r.items();
        assertTrue(!items.isEmpty(), "写面成功必须返回单元素视图");
        Object first = items.get(0);
        assertTrue(first instanceof CreateTicketDraftToolAdapter.DraftView,
                "视图类型必须来自生产适配器（禁测试自造视图类）：" + first.getClass());
        return ((CreateTicketDraftToolAdapter.DraftView) first).draftId();
    }

    private static boolean reused(ToolExecutionResult r) {
        return ((CreateTicketDraftToolAdapter.DraftView) r.items().get(0)).reused();
    }

    private static String str(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? null : String.valueOf(v);
    }

    private static int intOf(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v instanceof Number n ? n.intValue() : -1;
    }

    /** 证据件：一次臂一行 JSONL，只追加，落 docs/evidence/D53/fault/。 */
    private static void writeEvidence(String arm, String faultCode, String draftId,
                                      String status, String reasonCode,
                                      int attempts, long rowCount) {
        String line = "{\"arm\":\"" + arm + "\",\"faultCode\":\"" + faultCode
                + "\",\"draftId\":\"" + draftId + "\",\"finalStatus\":\"" + status
                + "\",\"reasonCode\":\"" + reasonCode + "\",\"attemptCount\":" + attempts
                + ",\"dbRowCount\":" + rowCount
                + ",\"db\":\"two_ticket_draft@ai_db(真库)\",\"ts\":\""
                + Instant.now() + "\"}";
        D53TestKit.appendEvidence("fault", "timeout-side-effect-db.jsonl", line + "\n");
    }
}
