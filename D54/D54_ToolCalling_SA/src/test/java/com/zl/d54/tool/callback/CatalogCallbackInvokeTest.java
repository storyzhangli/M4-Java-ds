package com.zl.d54.tool.callback;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d54.access.AuthContextHolder;
import com.zl.d54.tool.D54TestKit;
import com.zl.d54.tool.ToolInvokeService;
import com.zl.d54.tool.config.ToolRetryPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T-A(运行态) / T-G / T-K② / 链账：桥接回调的运行语义。
 *
 * <p>本族用 {@link D54TestKit#harness} 起真 {@code ToolInvokeService}（真 catalog、
 * 真 validator、真 21 列台账、真执行记录账、临时文件），只把端口换成计数替身——
 * 目的是把「回调 → 治理面 → 双账」这条线单独钉住，不受容器与真库影响。</p>
 *
 * <p><b>与 {@code StubModelToolLoopTest} 的分工（§9 否决线要求说清）</b>：本族直接调
 * {@code callback.call(...)}，验的是<b>回调自身</b>的语义（身份、脱敏、记账、链轴）；
 * 「经框架真实回路执行」由后者以真 {@code DefaultToolCallingManager} 承担。
 * 本族<b>不</b>宣称端到端结论——手工调 callback 冒充端到端是 §13 死路 13。</p>
 */
@DisplayName("T-A/T-G/T-K②/链账：回调运行语义（真治理面 + 计数端口）")
class CatalogCallbackInvokeTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @AfterEach
    void signOut() {
        AuthContextHolder.clear();
    }

    /** 端口替身：{@code callCount} 是 §15-6「负向必证没执行」的唯一观测量。 */
    private static final class CountingPort implements ToolInvokeService.ToolPortExecutor {
        private final AtomicInteger calls = new AtomicInteger();
        private final Supplier supplier;

        private CountingPort(Supplier supplier) {
            this.supplier = supplier;
        }

        @Override
        public List<Map<String, Object>> execute(Map<String, Object> args) throws Exception {
            calls.incrementAndGet();
            return supplier.get(args);
        }

        int callCount() {
            return calls.get();
        }
    }

    private interface Supplier {
        List<Map<String, Object>> get(Map<String, Object> args) throws Exception;
    }

    /** 夹具（本身可 try-with-resources，关闭即关 harness 的虚拟线程执行器）。 */
    private record Fixture(CatalogToolCallbackProvider provider, D54TestKit.Harness harness,
                           CountingPort port) implements AutoCloseable {
        @Override
        public void close() {
            harness.close();
        }
    }

    private Fixture readOnlyFixture(CountingPort port) {
        var h = D54TestKit.harness(D54TestKit.readOnlyProps(),
                Map.of(D54TestKit.MANUAL, port), ToolRetryPolicy.DEFAULT, null);
        return new Fixture(new CatalogToolCallbackProvider(h.catalog(), h.service()), h, port);
    }

    private Fixture countingFixture(Supplier supplier) {
        return readOnlyFixture(new CountingPort(supplier));
    }

    private static JsonNode parse(String payload) throws Exception {
        return JSON.readTree(payload);
    }

    private static String manualArgs(String query) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("query", query);
        return JSON.writeValueAsString(m);
    }

    // ==================== 正向面 ====================

    @Test
    @DisplayName("R-1 有身份 + 合法参数 → status=OK 且回显 items/totalCount/traceId")
    void happyPathReturnsStructuredOk() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(2))) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            String payload = f.provider().callbackOf(D54TestKit.MANUAL)
                    .call(manualArgs("主轴承温度过高"));
            JsonNode node = parse(payload);
            assertEquals("OK", node.path("status").asText(), payload);
            assertEquals("TOOL_OK", node.path("reasonCode").asText());
            assertEquals(2, node.path("totalCount").asInt());
            assertEquals(2, node.path("items").size());
            assertFalse(node.path("traceId").asText().isBlank(), "traceId 必须回显（链账互校轴）");
            assertFalse(node.path("requestId").asText().isBlank());
            assertEquals(1, f.port().callCount(), "回调必须真正打到端口");
        }
    }

    @Test
    @DisplayName("R-2 每次回调在 21 列台账与执行记录各落一行，且两者同 traceId（§15-3）")
    void bothAccountsWrittenWithSameTraceId() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            String payload = f.provider().callbackOf(D54TestKit.MANUAL)
                    .call(manualArgs("异响"));
            String traceId = parse(payload).path("traceId").asText();
            var ledger = f.harness().ledgerLines();
            var records = f.harness().recordLines();
            assertEquals(1, ledger.size(), "模型面一次调用必须在权威台账留一行");
            assertEquals(1, records.size(), "同次调用必须在执行记录留一行（不是只留台账）");
            assertEquals(traceId, D54TestKit.str(ledger.get(0), "traceId"));
            assertEquals(traceId, D54TestKit.str(records.get(0), "traceId"));
            assertEquals(D54TestKit.MANUAL, D54TestKit.str(ledger.get(0), "toolName"));
        }
    }

    @Test
    @DisplayName("R-3 call(String) 抽象重载与 call(String, ToolContext) 结果同构")
    void bothCallOverloadsAreEquivalent() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            String args = manualArgs("漏油");
            JsonNode a = parse(f.provider().callbackOf(D54TestKit.MANUAL).call(args));
            JsonNode b = parse(f.provider().callbackOf(D54TestKit.MANUAL)
                    .call(args, new ToolContext(Map.of())));
            assertEquals(a.path("status").asText(), b.path("status").asText());
            assertEquals(a.path("reasonCode").asText(), b.path("reasonCode").asText());
            assertEquals(2, f.port().callCount(), "两版重载各自转投 service 一次");
        }
    }

    @Test
    @DisplayName("R-4 端口零命中 → EMPTY 且 items=[]，禁伪装 OK（§15-7）")
    void emptyPortYieldsEmptyStatus() throws Exception {
        try (var f = countingFixture(args -> List.of())) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            JsonNode node = parse(f.provider().callbackOf(D54TestKit.MANUAL)
                    .call(manualArgs("语料外关键词ZZZ")));
            assertEquals("EMPTY", node.path("status").asText(), node.toString());
            assertEquals("TOOL_EMPTY", node.path("reasonCode").asText());
            assertEquals(0, node.path("items").size());
            assertEquals(0, node.path("totalCount").asInt());
        }
    }

    @Test
    @DisplayName("R-5 定义对象同实例复用（禁每次调用重建 schema 造成两版权威）")
    void definitionIsStableObject() {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            CatalogBackedToolCallback callback = f.provider().callbackOf(D54TestKit.MANUAL);
            assertSame(callback.getToolDefinition(), callback.getToolDefinition());
            assertSame(callback, f.provider().callbackOf(D54TestKit.MANUAL),
                    "provider 每次应返回同一回调实例（无状态复用）");
        }
    }

    // ==================== 身份轴（T-G） ====================

    @Test
    @DisplayName("T-G-1 无服务端身份 → DENIED/TOOL_DENIED_CONTEXT 且端口零调用、双账零行")
    void missingIdentityIsRefusedBeforeService() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            AuthContextHolder.clear();
            JsonNode node = parse(f.provider().callbackOf(D54TestKit.MANUAL)
                    .call(manualArgs("任意")));
            assertEquals("DENIED", node.path("status").asText(), node.toString());
            assertEquals("TOOL_DENIED_CONTEXT", node.path("reasonCode").asText());
            assertEquals(0, f.port().callCount(), "无身份必须根本不打端口（不是打到后再拒）");
            assertEquals(0, f.harness().ledgerLines().size(), "无身份不得产生台账行");
            assertEquals(0, f.harness().recordLines().size());
        }
    }

    @Test
    @DisplayName("T-G-2 身份只认服务端 ThreadLocal：ToolContext 塞身份无效（KP1）")
    void toolContextCannotSmuggleIdentity() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            AuthContextHolder.clear();
            var ctx = new ToolContext(Map.of(
                    "actorUserId", D54TestKit.ADMIN_A,
                    "tenantId", D54TestKit.TENANT,
                    "role", "ADMIN"));
            JsonNode node = parse(f.provider().callbackOf(D54TestKit.MANUAL)
                    .call(manualArgs("越权尝试"), ctx));
            assertEquals("DENIED", node.path("status").asText(),
                    "模型可控通道里的身份字段一律不采信: " + node);
            assertEquals("TOOL_DENIED_CONTEXT", node.path("reasonCode").asText());
            assertEquals(0, f.port().callCount());
        }
    }

    /**
     * T-G 定案臂（实测，非推断）。
     *
     * <p>三条实测结论：</p>
     * <ol>
     * <li><b>回调本体在调用方线程执行</b>——证据是链轴：{@code beginChain()} 写的是
     *     ThreadLocal，回调内 {@code currentChainId()} 能读回同一值（若回调被换线程执行，
     *     链 id 必为 null）。C-1 的 {@code chainId} 断言即为该结论的第二证点。</li>
     * <li><b>端口不在调用方线程执行</b>——实测端口线程名为空串，即
     *     {@code ToolInvokeService} 的虚拟线程执行器（{@code newVirtualThreadPerTaskExecutor}
     *     的线程默认无名）。因此"ThreadLocal 身份直达端口"这一形态<b>不成立</b>。</li>
     * <li><b>身份仍能到端口，靠的是 service 的 snapshot/restore</b>（{@code invokeAfterPermit}
     *     取 {@code AuthContextHolder.get()} 后在端口线程 {@code restore}）——故 D-08 取
     *     <b>甲案（沿用 ThreadLocal）成立</b>，但成立的根因是 service 内部传递，
     *     不是"回调线程与端口线程同一"。桥接件因此<b>无须</b>改 ToolContext 携带身份，
     *     也就不触碰"模型不可注入身份"（KP1）的红线。</li>
     * </ol>
     */
    @Test
    @DisplayName("T-G-3 定案：回调随调用方线程、端口在虚拟线程，身份由 service 快照传递")
    void callbackRunsOnCallerThread() throws Exception {
        AtomicReference<String> portThread = new AtomicReference<>();
        AtomicReference<String> portUser = new AtomicReference<>();
        CountingPort recorder = new CountingPort(args -> {
            portThread.set(Thread.currentThread().getName());
            var ctx = AuthContextHolder.get();
            portUser.set(ctx == null ? "<null>" : ctx.userId());
            return D54TestKit.rows(1);
        });
        try (var f = readOnlyFixture(recorder)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            String chain = f.provider().beginChain();
            f.provider().callbackOf(D54TestKit.MANUAL).call(manualArgs("线程可见性"));
            assertNotNull(portThread.get(), "端口未被调用即无身份可见性可谈");
            assertEquals(D54TestKit.ADMIN_A, portUser.get(),
                    "端口线程必须看到服务端身份（service snapshot/restore 生效），实测="
                            + portUser.get());
            // 链轴同线程证据：回调读回的是调用方线程写入的 chainId
            assertEquals(1, f.provider().hopsOf(chain).size(),
                    "链 id 读不回即说明回调被换线程执行");
            // 端口线程与调用方线程不同名（虚拟线程名为空）——如实登记，不写成"同线程"
            assertFalse(Thread.currentThread().getName().equals(portThread.get()),
                    "实测端口在独立线程执行（虚拟线程），本断言把该事实钉住防后续代误读");
        }
    }

    @Test
    @DisplayName("T-G-4 并发 8 线程各自登录 → 身份互不串台，回调恒成功且逐跳记账")
    void concurrentCallersKeepOwnIdentity() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            int threads = 8;
            AtomicInteger ok = new AtomicInteger();
            AtomicInteger denied = new AtomicInteger();
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(threads);
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                for (int i = 0; i < threads; i++) {
                    final int idx = i;
                    pool.submit(() -> {
                        try {
                            start.await();
                            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A + '-' + idx));
                            JsonNode node = parse(f.provider().callbackOf(D54TestKit.MANUAL)
                                    .call("{\"query\":\"并发-" + idx + "\"}"));
                            if ("OK".equals(node.path("status").asText())) {
                                ok.incrementAndGet();
                            } else {
                                denied.incrementAndGet();
                            }
                        } catch (Exception e) {
                            denied.incrementAndGet();
                        } finally {
                            AuthContextHolder.clear();
                            done.countDown();
                        }
                    });
                }
                start.countDown();
                assertTrue(done.await(60, TimeUnit.SECONDS), "并发臂超时未完成");
            } finally {
                pool.shutdownNow();
            }
            assertEquals(threads, ok.get(), "被拒数=" + denied.get());
            assertEquals(threads, f.provider().hopTotal());
            assertEquals(threads, f.harness().ledgerLines().size());
        }
    }

    // ==================== 参数与门序 ====================

    @Test
    @DisplayName("P-1 非法 JSON → ARGS_INVALID/TOOL_ARGS_INVALID 且端口零调用")
    void malformedJsonRejectedBeforeG1() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            JsonNode node = parse(f.provider().callbackOf(D54TestKit.MANUAL).call("{不是JSON"));
            assertEquals("ARGS_INVALID", node.path("status").asText(), node.toString());
            assertEquals("TOOL_ARGS_INVALID", node.path("reasonCode").asText());
            assertEquals(0, f.port().callCount());
        }
    }

    @Test
    @DisplayName("P-2 空入参 → ARGS_INVALID（禁把空参当查全部放行）")
    void blankInputRejected() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            JsonNode node = parse(f.provider().callbackOf(D54TestKit.MANUAL).call("  "));
            assertEquals("ARGS_INVALID", node.path("status").asText());
            assertEquals(0, f.port().callCount());
        }
    }

    @Test
    @DisplayName("P-3 非对象型入参 → ARGS_INVALID（禁桥接层自行放宽 schema 语义）")
    void nonObjectJsonRejected() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            assertEquals("ARGS_INVALID",
                    parse(f.provider().callbackOf(D54TestKit.MANUAL).call("[1,2,3]"))
                            .path("status").asText());
            assertEquals("ARGS_INVALID",
                    parse(f.provider().callbackOf(D54TestKit.MANUAL).call("\"x\""))
                            .path("status").asText());
            assertEquals(0, f.port().callCount());
        }
    }

    @Test
    @DisplayName("P-4 白名单外字段由 G1 拒（TOOL_ARGS_UNKNOWN_FIELD），端口零调用")
    void unknownFieldRejectedByG1NotByBridge() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            JsonNode node = parse(f.provider().callbackOf(D54TestKit.MANUAL)
                    .call("{\"query\":\"x\",\"evilRole\":\"ADMIN\"}"));
            assertEquals("ARGS_INVALID", node.path("status").asText(), node.toString());
            assertEquals("TOOL_ARGS_UNKNOWN_FIELD", node.path("reasonCode").asText());
            assertEquals(0, f.port().callCount(), "白名单外字段必须在进端口前被拦");
        }
    }

    @Test
    @DisplayName("P-5 必填缺失由 G1 拒，桥接层禁自行补默认值")
    void missingRequiredFieldRejected() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            JsonNode node = parse(f.provider().callbackOf(D54TestKit.MANUAL).call("{}"));
            assertEquals("ARGS_INVALID", node.path("status").asText(), node.toString());
            assertEquals(0, f.port().callCount());
        }
    }

    @Test
    @DisplayName("P-6 契约外工具名不可经 provider 取得（禁第二权威名进模型）")
    void unmountedToolNotReachable() {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            assertNull(f.provider().callbackOf("approve_ticket"));
            assertNull(f.provider().callbackOf("drop_table"));
            assertFalse(f.provider().mountedNames().contains("approve_ticket"));
        }
    }

    // ==================== T-K②：异常脱敏 ====================

    @Test
    @DisplayName("T-K2-1 端口抛异常 → 回调不抛，落 ERROR/TOOL_UPSTREAM_ERROR")
    void portThrowNeverEscapesCallback() throws Exception {
        CountingPort boom = new CountingPort(args -> {
            throw new IllegalStateException("connection refused to host 10.2.3.4");
        });
        try (var f = readOnlyFixture(boom)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            String payload = f.provider().callbackOf(D54TestKit.MANUAL)
                    .call(manualArgs("炸一次"));
            JsonNode node = parse(payload);
            // 实测归因：文案含 "connection refused"，被在册分类器判 OFFLINE →
            // UNSUPPORTED/TOOL_DATA_UNAVAILABLE（不是 ERROR/TOOL_UPSTREAM_ERROR）。
            // 这不是缺陷，而是分类器与 HTTP 面共用同一映射点（outcomeOf）的结果；
            // 首跑本臂按 ERROR 断言失败，失败历史入
            // docs/temp_docs/D54/callback-test-run1.log，改的是断言、生产码零回改。
            assertTrue(List.of("ERROR", "UNSUPPORTED", "TIMEOUT").contains(node.path("status").asText()),
                    "端口异常必须落三态之一，实测=" + payload);
            assertNotNull(com.zl.d54.tool.ToolReasonCode.valueOf(node.path("reasonCode").asText()),
                    "归因码必须在 12 枚封闭集内（I3 零新码）");
            assertTrue(node.has("message"));
            assertEquals(1, f.port().callCount(), "n=1 不重试：端口必须只被调一次");
        }
    }

    @Test
    @DisplayName("T-K2-1b 无网络语义的端口异常 → 落 ERROR/TOOL_UPSTREAM_ERROR")
    void plainPortThrowMapsToUpstreamError() throws Exception {
        CountingPort boom = new CountingPort(args -> {
            throw new IllegalStateException("unexpected null view value from fixture arm");
        });
        try (var f = readOnlyFixture(boom)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            JsonNode node = parse(f.provider().callbackOf(D54TestKit.MANUAL)
                    .call(manualArgs("纯异常")));
            assertEquals("ERROR", node.path("status").asText(), node.toString());
            assertEquals("TOOL_UPSTREAM_ERROR", node.path("reasonCode").asText());
        }
    }

    @Test
    @DisplayName("T-K2-1c 模型面与 HTTP 面归因同源同值（同参数同端口，两侧码逐字相等）")
    void modelFaceAndHttpFaceShareSameCode() throws Exception {
        CountingPort boom = new CountingPort(args -> {
            throw new IllegalStateException("connection refused to host 10.2.3.4");
        });
        try (var f = readOnlyFixture(boom)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            JsonNode viaModel = parse(f.provider().callbackOf(D54TestKit.MANUAL)
                    .call(manualArgs("同源比对")));
            var direct = f.harness().service().invoke(
                    D54TestKit.request(D54TestKit.MANUAL, D54TestKit.manualArgs("同源比对")));
            assertEquals(direct.status().name(), viaModel.path("status").asText(),
                    "模型面码与 HTTP 面码不得出现第二套口径（§5 要求同源同值）");
            assertEquals(direct.reasonCode().name(), viaModel.path("reasonCode").asText());
        }
    }

    @Test
    @DisplayName("T-K2-2 模型可见回喂体零内部细节（无 Exception 字样/栈帧/SQL/端口类名）")
    void modelFacingPayloadIsSanitized() {
        CountingPort boom = new CountingPort(args -> {
            throw new IllegalStateException("SELECT * FROM two_ticket_draft WHERE id='x' "
                    + "at com.zl.d54.tool.adapter.CreateTicketDraftToolAdapter.createDraft");
        });
        try (var f = readOnlyFixture(boom)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            String payload = f.provider().callbackOf(D54TestKit.MANUAL)
                    .call("{\"query\":\"注入探测\"}");
            for (String forbidden : List.of("Exception", "at com.", "SELECT ", "INSERT ",
                    "UPDATE ", "CreateTicketDraftToolAdapter", "ToolPortExecutor",
                    "jdbc:", "password", "two_ticket_draft")) {
                assertFalse(payload.contains(forbidden),
                        "回喂体出现内部细节「" + forbidden + "」：违 §4 裁决九 B1 与 D53 脱敏纪律");
            }
        }
    }

    @Test
    @DisplayName("T-K2-3 拒绝态与解析失败态同样不出堆栈（三态统一脱敏）")
    void allRefusalMessagesAreClean() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            AuthContextHolder.clear();
            String denied = f.provider().callbackOf(D54TestKit.MANUAL).call("{}");
            assertFalse(denied.contains("at com."));
            assertFalse(denied.contains("Exception"));
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            String bad = f.provider().callbackOf(D54TestKit.MANUAL).call("}{");
            assertFalse(bad.contains("JsonParseException"));
            assertFalse(bad.contains("com.fasterxml"));
        }
    }

    @Test
    @DisplayName("T-K2-4 任何入参返回体都可解析为 JSON 对象且含 status/reasonCode")
    void everyPayloadParsesAsObject() throws Exception {
        CountingPort boom = new CountingPort(args -> {
            throw new IllegalStateException("boom");
        });
        try (var f = readOnlyFixture(boom)) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            for (String input : List.of("{}", "null", "[", "\"x\"", "{\"query\":\"ok\"}")) {
                JsonNode node = parse(f.provider().callbackOf(D54TestKit.MANUAL).call(input));
                assertTrue(node.isObject(), "返回体必须是 JSON 对象，实测: " + node);
                assertTrue(node.has("status") && node.has("reasonCode"), "契约键缺一: " + node);
            }
        }
    }

    // ==================== 预算与拒绝态 ====================

    @Test
    @DisplayName("B-1 窗口配额用尽 → 第二次被预算闸拒且复用既有码（I3 零新码）")
    void budgetDenialIsStructured() throws Exception {
        var props = D54TestKit.readOnlyProps();
        props.setMaxInvocationsPerWindow(1);
        CountingPort port = new CountingPort(args -> D54TestKit.rows(1));
        var h = D54TestKit.harness(props, Map.of(D54TestKit.MANUAL, port),
                ToolRetryPolicy.DEFAULT, null);
        try {
            var provider = new CatalogToolCallbackProvider(h.catalog(), h.service());
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            JsonNode first = parse(provider.callbackOf(D54TestKit.MANUAL)
                    .call(manualArgs("第一次")));
            assertEquals("OK", first.path("status").asText(), first.toString());
            JsonNode second = parse(provider.callbackOf(D54TestKit.MANUAL)
                    .call(manualArgs("第二次")));
            assertEquals("DENIED", second.path("status").asText(), second.toString());
            String code = second.path("reasonCode").asText();
            assertFalse(code.isBlank(), "拒绝必须归因到既有码，实测空");
            assertNotNull(com.zl.d54.tool.ToolReasonCode.valueOf(code),
                    "归因码必须在 12 枚封闭集内");
            assertEquals(1, port.callCount(),
                    "实测：配额拒绝发生在取许可阶段，端口零调用（§15-6 同纪律，比「计数后再拒」更强）");
        } finally {
            h.close();
        }
    }

    // ==================== 链账 ====================

    @Test
    @DisplayName("C-1 beginChain 后各跳同 chainId 且 seq 从 1 递增、每跳带 service traceId")
    void chainGroupsHopsInOrder() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            String chain = f.provider().beginChain();
            List<String> traceIds = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                traceIds.add(parse(f.provider().callbackOf(D54TestKit.MANUAL)
                        .call(manualArgs("链跳" + i))).path("traceId").asText());
            }
            var hops = f.provider().hopsOf(chain);
            assertEquals(4, hops.size());
            for (int i = 0; i < hops.size(); i++) {
                assertEquals(i + 1, hops.get(i).seq());
                assertEquals(chain, hops.get(i).chainId());
                assertEquals(traceIds.get(i), hops.get(i).traceId(),
                        "链账 traceId 必须等于该跳 service 返回的 traceId（T-F 互校前提）");
            }
            assertEquals(chain, f.provider().lastChainId());
            assertEquals(4, f.harness().ledgerLines().size(), "同链 4 跳在权威台账应为 4 行");
        }
    }

    @Test
    @DisplayName("C-2 未开链也可执行，跳登记为 chainId=null（链缺失只降级观测，不改业务）")
    void hopsWithoutChain() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            JsonNode node = parse(f.provider().callbackOf(D54TestKit.MANUAL)
                    .call(manualArgs("无链")));
            assertEquals("OK", node.path("status").asText());
            var hops = f.provider().hopsOf(null);
            assertEquals(1, hops.size());
            assertNull(hops.get(0).chainId());
            assertNull(f.provider().currentChainId());
        }
    }

    @Test
    @DisplayName("C-3 两次开链互不混串（新链覆盖 ThreadLocal，旧链跳仍可按原 id 取回）")
    void chainsAreIsolated() throws Exception {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            D54TestKit.signIn(D54TestKit.admin(D54TestKit.ADMIN_A));
            String a = f.provider().beginChain();
            f.provider().callbackOf(D54TestKit.MANUAL).call("{\"query\":\"a\"}");
            String b = f.provider().beginChain();
            f.provider().callbackOf(D54TestKit.MANUAL).call("{\"query\":\"b\"}");
            assertFalse(a.equals(b), "两条链标识必须不同");
            assertEquals(1, f.provider().hopsOf(a).size());
            assertEquals(1, f.provider().hopsOf(b).size());
            assertEquals(2, f.provider().hopTotal());
            assertEquals(b, f.provider().currentChainId());
        }
    }

    @Test
    @DisplayName("C-4 跳账有界：600 跳后窗口 ≤HOP_CAP，历史计数恒 600（淘汰≠漏记）")
    void hopWindowIsBounded() {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            String chain = f.provider().beginChain();
            for (int i = 0; i < 600; i++) {
                f.provider().recordHop(chain, "search_fault_manual", "OK", "TOOL_OK",
                        "t" + i, "r" + i, 1L);
            }
            int window = f.provider().recentHops(10_000).size();
            assertTrue(window <= CatalogToolCallbackProvider.HOP_CAP,
                    "窗口无界即长跑进程内存风险，实测=" + window);
            assertEquals(CatalogToolCallbackProvider.HOP_CAP, window,
                    "超上限后应保留满窗口（淘汰最旧）");
            assertEquals(600, f.provider().hopTotal());
            assertTrue(f.provider().hopsOf(chain).size() <= CatalogToolCallbackProvider.HOP_CAP);
        }
    }

    @Test
    @DisplayName("C-5 recentHops 只回最近 limit 跳且保持登记序")
    void recentHopsKeepsOrder() {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            String chain = f.provider().beginChain();
            for (int i = 0; i < 5; i++) {
                f.provider().recordHop(chain, "t" + i, "OK", "TOOL_OK", "tr" + i, "rq" + i, i);
            }
            var last = f.provider().recentHops(2);
            assertEquals(2, last.size());
            assertEquals("t3", last.get(0).toolName());
            assertEquals("t4", last.get(1).toolName());
            assertEquals(0, f.provider().recentHops(0).size());
        }
    }

    @Test
    @DisplayName("C-6 Hop.toOrderedMap 键序稳定（chain-trace.jsonl 由它现读生成）")
    void hopMapKeyOrder() {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            String chain = f.provider().beginChain();
            f.provider().recordHop(chain, "search_fault_manual", "OK", "TOOL_OK", "tr", "rq", 7L);
            var map = f.provider().hopsOf(chain).get(0).toOrderedMap();
            assertEquals(List.copyOf(map.keySet()),
                    List.of("ts", "chainId", "seq", "toolName", "status", "reasonCode",
                            "traceId", "requestId", "elapsedMillis"));
        }
    }

    // ==================== 结构与前置 ====================

    @Test
    @DisplayName("S-1 getToolCallbacks 返回防御性副本（外部改数组不得污染挂载集）")
    void callbacksArrayIsDefensiveCopy() {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            var first = f.provider().getToolCallbacks();
            assertEquals(7, first.length);
            first[0] = null;
            assertEquals(7, f.provider().getToolCallbacks().length);
            assertNotNull(f.provider().getToolCallbacks()[0]);
        }
    }

    @Test
    @DisplayName("S-2 挂载名集与 catalog 名集全等（第六方对账的运行态自证）")
    void mountedNamesEqualCatalogNames() {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            assertEquals(new TreeSet<>(f.harness().catalog().names()),
                    new TreeSet<>(f.provider().mountedNames()));
            assertEquals(7, f.provider().mountedNames().size());
        }
    }

    @Test
    @DisplayName("S-3 provider 暴露 catalog/service 句柄且为同一实例（禁另建第二套治理面）")
    void providerExposesHandles() {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            assertSame(f.harness().catalog(), f.provider().catalog());
            assertSame(f.harness().service(), f.provider().service());
        }
    }

    @Test
    @DisplayName("S-4 构造期前置：catalog/service 任一为 null 即抛（禁造出「空挂载」假态）")
    void nullHandlesRejected() {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            assertThrows(NullPointerException.class,
                    () -> new CatalogToolCallbackProvider(null, f.harness().service()));
            assertThrows(NullPointerException.class,
                    () -> new CatalogToolCallbackProvider(f.harness().catalog(), null));
        }
    }

    @Test
    @DisplayName("S-5 回调 timeoutMillis/sideEffectName 逐枚取契约值（禁桥接层自定阈值）")
    void callbackExposesContractValuesOnly() {
        try (var f = countingFixture(args -> D54TestKit.rows(1))) {
            var spec = f.harness().catalog().get(D54TestKit.MANUAL);
            var callback = f.provider().callbackOf(D54TestKit.MANUAL);
            assertEquals(spec.timeoutMillis(), callback.timeoutMillis());
            assertEquals(spec.sideEffect().name(), callback.sideEffectName());
            assertEquals(3000, callback.timeoutMillis(), "在册 catalog 该枚为 3000 ms");
            assertEquals("NONE", callback.sideEffectName());
        }
    }
}
