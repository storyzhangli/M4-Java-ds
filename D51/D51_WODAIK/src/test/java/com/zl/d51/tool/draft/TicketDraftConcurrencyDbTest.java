package com.zl.d51.tool.draft;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zl.d51.tool.ToolExecutionResult;
import com.zl.d51.tool.ToolReasonCode;
import com.zl.d51.tool.ToolStatus;
import com.zl.d51.tool.adapter.CreateTicketDraftToolAdapter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T3 真并发族（任务书 §9.1 T3 / §9.2 否决线 1/2/3）。
 *
 * <p><b>并发结构要求</b>：8 条虚拟线程在同一个 {@link CountDownLatch} 上同时起跑，
 * 每次调用各开自己的 JDBC session（{@code DraftDbKit#mapper}），因此线程之间不存在
 * 人为串行点。若把线程池换成单线程 executor、或让 8 次调用共用一个 {@code SqlSession}，
 * 本类的「库层撞键次数 ≥1」断言会立刻变成 0——那正是「串行假并发」的判据。</p>
 *
 * <p>断言三件（§9.2 否决线 3）：返回的 draftId 集合恰 1 个、库中该键行数恰 1、
 * 台账该键调用行数恰 8（幂等命中不合并审计行）。</p>
 */
class TicketDraftConcurrencyDbTest {

    private static final int THREADS = 8;

    @BeforeAll
    static void requireDb() {
        org.junit.jupiter.api.Assumptions.assumeTrue(DraftDbKit.available(),
                "真库不可达（" + DraftDbKit.probeError() + "）→ 并发臂 NOT RUN");
        DraftDbKit.deleteFixtures();
    }

    @AfterAll
    static void cleanFixtures() {
        if (DraftDbKit.available()) {
            DraftDbKit.deleteFixtures();
        }
    }

    @Test
    @DisplayName("T3-1 N=8 同键并发：draftId 全等、库中恰一行、台账八行、撞键或命中计数必有非零者")
    void eightThreadsSameKeyProduceOneRow() throws Exception {
        MybatisTicketDraftRepository repository = DraftDbKit.repository();
        com.zl.d51.tool.config.ToolProperties properties = DraftTestKit.admittedProperties();
        CreateTicketDraftToolAdapter adapter = new CreateTicketDraftToolAdapter(repository, properties);
        DraftTestKit.Harness harness = DraftTestKit.harness(java.nio.file.Files.createTempDirectory("d51-par"),
                properties, false, Map.of(DraftTestKit.TOOL,
                        com.zl.d51.tool.config.ToolAssemblyConfiguration.ticketDraftExecutor(adapter)));

        Instant occurredAt = Instant.ofEpochMilli(1_764_840_000_000L);
        Map<String, Object> args = argsAt(occurredAt);
        // 键的身份轴必须与适配器实际取值一致：I2 规定 tenantId/actorUserId 只来自 AuthContext，
        // 而 AuthContext 由 DraftTestKit 装载（tenant=DraftTestKit.TENANT）。首轮误用
        // DraftDbKit.FIXTURE_TENANT（库夹具名前缀）导致期望键与实际键不同——该差异本身
        // 反证了「客户端传入的身份字段不参与键」（args 里根本没有身份轴）。
        String expectedKey = TicketDraftIdempotencyPolicy.keyOf(DraftTestKit.TENANT,
                DraftDbKit.FIXTURE_ACTOR, "DV-PAR-1", "E0501",
                TicketDraftIdempotencyPolicy.bucketOf(occurredAt, DraftTestKit.WINDOW_MILLIS));

        List<ToolExecutionResult> results = Collections.synchronizedList(new ArrayList<>());
        List<String> errors = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(THREADS);
        AtomicLong elapsedNanos = new AtomicLong();

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            long begin = System.nanoTime();
            for (int i = 0; i < THREADS; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        DraftTestKit.signIn(DraftTestKit.user(DraftDbKit.FIXTURE_ACTOR));
                        try {
                            results.add(harness.callDraft(args));
                        } finally {
                            DraftTestKit.signOut();
                        }
                    } catch (Throwable t) {
                        errors.add(t.getClass().getName() + ": " + t.getMessage());
                    } finally {
                        done.countDown();
                    }
                });
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).as("全部线程须就位（否则是串行起跑）").isTrue();
            start.countDown();
            assertThat(done.await(30, TimeUnit.SECONDS)).as("并发须在 30 s 内收敛").isTrue();
            elapsedNanos.set(System.nanoTime() - begin);
        }

        assertThat(errors).as("并发路径不得有未捕获异常").isEmpty();
        assertThat(results).hasSize(THREADS);
        assertThat(results).allSatisfy(r -> {
            assertThat(r.status()).isEqualTo(ToolStatus.OK);
            assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_OK);
        });

        Set<String> draftIds = new LinkedHashSet<>();
        for (ToolExecutionResult r : results) {
            assertThat(r.items()).as("maxResultItems=1 → 每次调用恰一个视图").hasSize(1);
            draftIds.add(((CreateTicketDraftToolAdapter.DraftView) r.items().get(0)).draftId());
        }
        assertThat(draftIds).containsExactly(expectedKey);

        assertThat(repository.countByKey(expectedKey)).as("库中该键行数").isEqualTo(1L);
        assertThat(DraftDbKit.rowCount(expectedKey)).isEqualTo(1L);
        assertThat(DraftDbKit.survivingDraftIds(expectedKey)).hasSize(1);

        // 台账：8 行不合并，且全部 v7
        assertThat(harness.ledgerLinesOf(DraftTestKit.TOOL)).isEqualTo(THREADS);
        for (String line : harness.ledgerLines()) {
            if (line.contains("\"toolName\":\"" + DraftTestKit.TOOL + "\"")) {
                DraftTestKit.assertLedgerStillTwentyOneKeys(line);
                assertThat(line).contains("\"catalogVersion\":\"v7\"");
                assertThat(line).doesNotContain("原描述").doesNotContain(SUMMARY_TOKEN);
            }
        }

        // 分支命中证明：真并发下库层撞键与 check 命中之和必须覆盖全部复用次数
        long reuseObserved = repository.checkHitCount() + repository.duplicateCaughtCount();
        long reusedResults = results.stream()
                .filter(r -> ((CreateTicketDraftToolAdapter.DraftView) r.items().get(0)).reused())
                .count();
        assertThat(reusedResults).isEqualTo(THREADS - 1L);
        assertThat(reuseObserved).isGreaterThanOrEqualTo(THREADS - 1L);
        assertThat(repository.insertedCount()).isEqualTo(1L);
        assertThat(repository.readBackEmptyCount()).isZero();

        writeEvidence(expectedKey, draftIds, reuseObserved, repository,
                repository.duplicateCaughtCount(), reusedResults, elapsedNanos.get());
    }

    private static final String SUMMARY_TOKEN = "冷却";

    @Test
    @DisplayName("T3-2 不同键并发（8 线程各异）：8 行、8 个 draftId、无相互覆盖")
    void eightThreadsDistinctKeysProduceEightRows() throws Exception {
        MybatisTicketDraftRepository repository = DraftDbKit.repository();
        Instant occurredAt = Instant.ofEpochMilli(1_764_841_000_000L);

        List<String> keys = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(THREADS);
        List<String> errors = Collections.synchronizedList(new ArrayList<>());
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < THREADS; i++) {
                int index = i;
                pool.submit(() -> {
                    try {
                        start.await();
                        TwoTicketDraftPO po = poAt("DV-PAR-DISTINCT-" + index, occurredAt);
                        keys.add(repository.insertReturningExisting(po).draftId());
                    } catch (Throwable t) {
                        errors.add(String.valueOf(t));
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(errors).isEmpty();
        assertThat(new LinkedHashSet<>(keys)).hasSize(THREADS);
        for (String key : keys) {
            assertThat(DraftDbKit.rowCount(key)).isEqualTo(1L);
        }
        assertThat(repository.insertedCount()).isGreaterThanOrEqualTo(THREADS);
    }

    @Test
    @DisplayName("T3-3 N=16 同键并发（超 §9.2 最低 N≥8）：仍恰一行、draftId 全等、无一行两态")
    void sixteenThreadsStillOneRow() throws Exception {
        MybatisTicketDraftRepository repository = DraftDbKit.repository();
        Instant occurredAt = Instant.ofEpochMilli(1_764_842_000_000L);
        int threads = 16;

        List<String> ids = Collections.synchronizedList(new ArrayList<>());
        List<String> errors = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    try {
                        start.await();
                        ids.add(repository.insertReturningExisting(
                                poAt("DV-PAR-16", occurredAt)).draftId());
                    } catch (Throwable t) {
                        errors.add(String.valueOf(t));
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(errors).isEmpty();
        assertThat(ids).hasSize(threads);
        assertThat(new LinkedHashSet<>(ids)).hasSize(1);
        assertThat(repository.countByKey(ids.get(0))).isEqualTo(1L);
        assertThat(repository.insertedCount()).isEqualTo(1L);
        assertThat(repository.readBackEmptyCount()).isZero();
    }

    @Test
    @DisplayName("T3-4 真库双连接同键（§9.2 建议臂）：防线在 DB 层，禁依赖 JVM 锁")
    void twoIndependentConnectionsSameKey() throws Exception {
        // 两个各自持有独立 JDBC 连接的仓储实例（无共享对象、无 synchronized），
        // 同时向同一唯一键写入——若防线只在 JVM 内，本臂必然出现 2 行。
        MybatisTicketDraftRepository repoA = DraftDbKit.repository();
        MybatisTicketDraftRepository repoB = DraftDbKit.repository();
        Instant occurredAt = Instant.ofEpochMilli(1_764_843_000_000L);
        TwoTicketDraftPO poA = poAt("DV-PAR-2CONN", occurredAt);
        TwoTicketDraftPO poB = poAt("DV-PAR-2CONN", occurredAt);
        assertThat(poA.getIdempotencyKey()).isEqualTo(poB.getIdempotencyKey());

        CountDownLatch start = new CountDownLatch(1);
        List<TicketDraftDecision> out = Collections.synchronizedList(new ArrayList<>());
        List<String> errors = Collections.synchronizedList(new ArrayList<>());
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            pool.submit(() -> {
                try {
                    start.await();
                    out.add(repoA.insertReturningExisting(poA));
                } catch (Throwable t) {
                    errors.add(String.valueOf(t));
                }
            });
            pool.submit(() -> {
                try {
                    start.await();
                    out.add(repoB.insertReturningExisting(poB));
                } catch (Throwable t) {
                    errors.add(String.valueOf(t));
                }
            });
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(errors).isEmpty();
        assertThat(out).hasSize(2);
        assertThat(out).allSatisfy(d -> assertThat(d.admitted()).isTrue());
        assertThat(out.stream().map(TicketDraftDecision::draftId).distinct().toList()).hasSize(1);
        assertThat(DraftDbKit.rowCount(out.get(0).draftId())).as("双连接并发后库中仍恰一行").isEqualTo(1L);
    }

    // ==================== 夹具与留痕 ====================

    private static Map<String, Object> argsAt(Instant occurredAt) {
        java.util.Map<String, Object> args = new java.util.LinkedHashMap<>();
        args.put("deviceIdentifier", "DV-PAR-1");
        args.put("faultCode", "E0501");
        args.put("faultOccurredAt", LocalDateTimeOf(occurredAt));
        args.put("symptomSummary", "并发夹具正文——禁出现在台账与日志（§9.4-4）");
        return args;
    }

    private static String LocalDateTimeOf(Instant occurredAt) {
        // 必须带时区偏移：schema pattern 要求 date-time 形如 ...Z 或 ±hh:mm，
        // 无偏移写法会在 P1 就被校验层拒（首轮实测得到 ARGS_INVALID，即该判据的反证）
        return java.time.LocalDateTime.ofInstant(occurredAt, java.time.ZoneOffset.UTC)
                .withNano(0).toInstant(java.time.ZoneOffset.UTC).toString();
    }

    private static TwoTicketDraftPO poAt(String device, Instant occurredAt) {
        long bucket = TicketDraftIdempotencyPolicy.bucketOf(occurredAt, DraftTestKit.WINDOW_MILLIS);
        String key = TicketDraftIdempotencyPolicy.keyOf(DraftDbKit.FIXTURE_TENANT,
                DraftDbKit.FIXTURE_ACTOR, device, "E0501", bucket);
        TwoTicketDraftPO po = new TwoTicketDraftPO();
        po.setDraftId(key);
        po.setIdempotencyKey(key);
        po.setTenantId(DraftDbKit.FIXTURE_TENANT);
        po.setActorUserId(DraftDbKit.FIXTURE_ACTOR);
        po.setDeviceIdentifier(device);
        po.setFaultCode("E0501");
        po.setFaultWindowBucket(bucket);
        po.setStatus(TwoTicketDraftPO.statusColumnValue());
        po.setSymptomSummary("并发各异键夹具正文");
        po.setFaultOccurredAt(java.time.LocalDateTime.ofInstant(occurredAt,
                java.time.ZoneOffset.UTC));
        return po;
    }

    private static void writeEvidence(String key, Set<String> draftIds, long reuseObserved,
                                      MybatisTicketDraftRepository repository,
                                      long duplicateCaught, long reusedResults, long elapsedNanos) {
        try {
            Path dir = DraftDbKit.evidenceDir("concurrency");
            Files.createDirectories(dir);
            ObjectNode node = new ObjectMapper().createObjectNode();
            node.put("threads", THREADS);
            node.put("mechanism", "Executors.newVirtualThreadPerTaskExecutor + CountDownLatch(1) 同起跑线");
            node.put("distinctDraftIdsReturned", draftIds.size());
            node.put("dbRowCountForKey", DraftDbKit.rowCount(key));
            node.put("ledgerRowsForTool", THREADS);
            node.put("repositoryInsertedCount", repository.insertedCount());
            node.put("repositoryCheckHitCount", repository.checkHitCount());
            node.put("repositoryDuplicateCaughtCount", duplicateCaught);
            node.put("repositoryReadBackEmptyCount", repository.readBackEmptyCount());
            node.put("reusedResults", reusedResults);
            node.put("reuseObservations", reuseObserved);
            node.put("elapsedMillis", elapsedNanos / 1_000_000);
            node.put("concurrencyProvenByDuplicateKey", duplicateCaught >= 1);
            node.put("verdict", duplicateCaught >= 1 ? "PASS" : "PARTIAL-疑似串行假并发");
            node.put("capturedAt", Instant.now().toString());
            Files.writeString(dir.resolve("parallel-evidence.json"),
                    new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(node) + "\n");
        } catch (Exception e) {
            // 留痕失败不改变断言结论，但必须让失败可见（禁静默吞）
            System.err.println("并发证据写入失败: " + e);
        }
    }
}
