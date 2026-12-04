package com.zl.d51.tool.draft;

import com.zl.d51.tool.draft.mapper.TwoTicketDraftMapper;
import com.zl.d51.tool.port.DataUnavailableException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * T4/T5 幂等落库族（真库 MySQL + 真 MyBatis-Plus + 真 {@link MybatisTicketDraftRepository}）。
 *
 * <p>与库层探针（{@code docs/temp_docs/D51/D51DbUniqueProbe.java}）的分工：探针证明
 * 「库会挡」，本类证明「工程代码在库挡的时候走的是 read-back，而不是报错或返回 null」。</p>
 *
 * <p>不可达处理：库不可达时整类记 SKIPPED，<b>禁</b>在报告里写成 PASS（L0 红线：
 * 未执行只能标 NOT RUN）。</p>
 */
class TicketDraftIdempotencyDbTest {

    private static final long WINDOW = DraftTestKit.WINDOW_MILLIS;

    @BeforeAll
    static void requireDb() {
        Assumptions.assumeTrue(DraftDbKit.available(),
                "真库不可达（" + DraftDbKit.probeError() + "）→ 本臂 NOT RUN");
    }

    @AfterAll
    static void cleanFixtures() {
        if (DraftDbKit.available()) {
            DraftDbKit.deleteFixtures();
        }
    }

    private static TwoTicketDraftPO row(String tenant, String actor, String device, String fault,
                                        Instant occurredAt, String summary) {
        long bucket = TicketDraftIdempotencyPolicy.bucketOf(occurredAt, WINDOW);
        String key = TicketDraftIdempotencyPolicy.keyOf(tenant, actor, device, fault, bucket);
        TwoTicketDraftPO po = new TwoTicketDraftPO();
        po.setDraftId(TicketDraftIdempotencyPolicy.draftIdOf(key));
        po.setIdempotencyKey(key);
        po.setTenantId(tenant);
        po.setActorUserId(actor);
        po.setDeviceIdentifier(device);
        po.setFaultCode(fault);
        po.setFaultWindowBucket(bucket);
        po.setStatus(TwoTicketDraftPO.statusColumnValue());
        po.setSymptomSummary(summary);
        po.setSourceRef(null);
        po.setFaultOccurredAt(LocalDateTime.ofInstant(occurredAt, ZoneOffset.UTC));
        return po;
    }

    @Test
    @DisplayName("T4-1 串行同键两次：第二次 reused=true、draftId 全等、库中恰一行")
    void sequentialDuplicateReusesSameRow() {
        MybatisTicketDraftRepository repo = DraftDbKit.repository();
        Instant occurredAt = Instant.ofEpochMilli(1_764_830_000_000L);
        TwoTicketDraftPO first = row(DraftDbKit.FIXTURE_TENANT, DraftDbKit.FIXTURE_ACTOR,
                "DV-IDEM-1", "E0501", occurredAt, "第一次正文");
        TwoTicketDraftPO second = row(DraftDbKit.FIXTURE_TENANT, DraftDbKit.FIXTURE_ACTOR,
                "DV-IDEM-1", "E0501", occurredAt, "第二次正文不同也不产生新行");

        TicketDraftDecision d1 = repo.insertReturningExisting(first);
        TicketDraftDecision d2 = repo.insertReturningExisting(second);

        assertThat(d1.admitted()).isTrue();
        assertThat(d1.reused()).isFalse();
        assertThat(d2.admitted()).as("幂等命中不是失败").isTrue();
        assertThat(d2.reused()).isTrue();
        assertThat(d2.draftId()).isEqualTo(d1.draftId());
        assertThat(repo.countByKey(d1.draftId())).isEqualTo(1L);
        assertThat(DraftDbKit.rowCount(d1.draftId())).isEqualTo(1L);
        assertThat(repo.checkHitCount()).as("串行第二次走 check 命中路径").isGreaterThanOrEqualTo(1L);
        assertThat(repo.duplicateCaughtCount()).as("串行不应触发库层撞键").isZero();
    }

    @Test
    @DisplayName("T4-2 跨窗口允许两行（设计选择 D-04）：同业务轴不同窗口 → 两个键两行")
    void differentWindowYieldsTwoRows() {
        MybatisTicketDraftRepository repo = DraftDbKit.repository();
        long base = 1_764_830_500_000L;

        TicketDraftDecision a = repo.insertReturningExisting(row(DraftDbKit.FIXTURE_TENANT,
                DraftDbKit.FIXTURE_ACTOR, "DV-WIN-1", "E0501",
                Instant.ofEpochMilli(base), "窗口一"));
        TicketDraftDecision b = repo.insertReturningExisting(row(DraftDbKit.FIXTURE_TENANT,
                DraftDbKit.FIXTURE_ACTOR, "DV-WIN-1", "E0501",
                Instant.ofEpochMilli(base + WINDOW), "窗口二"));

        assertThat(a.draftId()).isNotEqualTo(b.draftId());
        assertThat(a.reused()).isFalse();
        assertThat(b.reused()).isFalse();
        assertThat(DraftDbKit.rowCount(a.draftId())).isEqualTo(1L);
        assertThat(DraftDbKit.rowCount(b.draftId())).isEqualTo(1L);
    }

    @Test
    @DisplayName("T4-3 跨租户同业务轴：键不同、各一行、互不覆盖")
    void differentTenantYieldsDistinctKeys() {
        MybatisTicketDraftRepository repo = DraftDbKit.repository();
        Instant occurredAt = Instant.ofEpochMilli(1_764_831_000_000L);

        TicketDraftDecision tenantA = repo.insertReturningExisting(row("two-fixture-tenant-a",
                "two-fixture-user-a", "DV-X-1", "E0501", occurredAt, "A 租户"));
        TicketDraftDecision tenantB = repo.insertReturningExisting(row("two-fixture-tenant-b",
                "two-fixture-user-a", "DV-X-1", "E0501", occurredAt, "B 租户"));

        assertThat(tenantA.draftId()).isNotEqualTo(tenantB.draftId());
        assertThat(DraftDbKit.survivingDraftIds(tenantA.draftId())).hasSize(1);
        assertThat(DraftDbKit.survivingDraftIds(tenantB.draftId())).hasSize(1);
    }

    @Test
    @DisplayName("T4-4 正文不参与键（D-05）：只改 symptomSummary 必须撞回同一行且不改写既有正文")
    void summaryChangeDoesNotCreateSecondRow() {
        MybatisTicketDraftRepository repo = DraftDbKit.repository();
        Instant occurredAt = Instant.ofEpochMilli(1_764_832_000_000L);

        TicketDraftDecision first = repo.insertReturningExisting(row(DraftDbKit.FIXTURE_TENANT,
                DraftDbKit.FIXTURE_ACTOR, "DV-SUM-1", "E0501", occurredAt, "原描述"));
        TicketDraftDecision second = repo.insertReturningExisting(row(DraftDbKit.FIXTURE_TENANT,
                DraftDbKit.FIXTURE_ACTOR, "DV-SUM-1", "E0501", occurredAt, "改了字的描述"));

        assertThat(second.draftId()).isEqualTo(first.draftId());
        assertThat(second.reused()).isTrue();
        assertThat(DraftDbKit.rowCount(first.draftId())).isEqualTo(1L);
        // I3 的直接体现：库中仍是第一行的状态列值，且没有第二次写入的痕迹
        assertThat(DraftDbKit.survivingDraftIds(first.draftId()).get(0)).contains("PENDING_APPROVAL");
    }

    @Test
    @DisplayName("T4-5 draftId 与 idempotency_key 同值（D-08 前提），第二唯一列同样生效")
    void draftIdEqualsKeyAndSecondUniqueKeyHolds() {
        MybatisTicketDraftRepository repo = DraftDbKit.repository();
        Instant occurredAt = Instant.ofEpochMilli(1_764_833_000_000L);
        TwoTicketDraftPO po = row(DraftDbKit.FIXTURE_TENANT, DraftDbKit.FIXTURE_ACTOR,
                "DV-DUP-1", "E0501", occurredAt, "同值校验");

        TicketDraftDecision decision = repo.insertReturningExisting(po);
        assertThat(decision.draftId()).isEqualTo(po.getIdempotencyKey());
        assertThat(DraftDbKit.survivingDraftIds(po.getIdempotencyKey()).get(0).split("\\|")[0])
                .isEqualTo(po.getIdempotencyKey());

        // 反证：同 draft_id、不同 idempotency_key → 必须撞 uk_two_ticket_draft_id
        TwoTicketDraftPO forged = row(DraftDbKit.FIXTURE_TENANT, DraftDbKit.FIXTURE_ACTOR,
                "DV-DUP-1", "E0501", occurredAt, "伪造键");
        forged.setIdempotencyKey("DR-" + "f".repeat(32));
        forged.setDraftId(po.getDraftId());
        // 仓储层已先拦（键与 draftId 必须同源），故库层反证直接经 Mapper 下发
        assertThrows(IllegalArgumentException.class, () -> repo.insertReturningExisting(forged));
        assertThrows(DuplicateKeyException.class, () -> DraftDbKit.mapper().insert(forged));
    }

    @Test
    @DisplayName("T4-6 撞键后回读为空：禁返回 null、禁伪装命中，必须上抛 DataUnavailable")
    void readBackEmptyIsNotSilentlyOk() {
        // 病态库面（insert 撞键而 select 查不到）在真库上无法稳定制造，而这段代码的语义恰恰是
        // 「万一发生时必须怎样」——负向臂允许替身，正向臂（T4-1~T4-5）全部真库无替身。
        AtomicInteger inserts = new AtomicInteger();
        AtomicInteger selects = new AtomicInteger();
        TwoTicketDraftMapper mapper = (TwoTicketDraftMapper) Proxy.newProxyInstance(
                DraftDbKit.class.getClassLoader(), new Class<?>[]{TwoTicketDraftMapper.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "insert" -> {
                            inserts.incrementAndGet();
                            throw new DuplicateKeyException(
                                    "Duplicate entry for key 'two_ticket_draft.uk_two_ticket_draft_key'");
                        }
                        case "selectList" -> {
                            selects.incrementAndGet();
                            return List.of();
                        }
                        case "selectCount" -> {
                            return 0L;
                        }
                        default -> {
                            return null;
                        }
                    }
                });
        MybatisTicketDraftRepository repo = new MybatisTicketDraftRepository(mapper);

        TwoTicketDraftPO po = row(DraftDbKit.FIXTURE_TENANT, DraftDbKit.FIXTURE_ACTOR,
                "DV-RB-1", "E0501", Instant.ofEpochMilli(1_764_834_000_000L), "回读为空");

        assertThrows(DataUnavailableException.class, () -> repo.insertReturningExisting(po));
        assertThat(inserts).hasValue(1);
        assertThat(selects.get()).as("撞键后必须真的回读，禁直接返回").isGreaterThanOrEqualTo(2);
        assertThat(repo.duplicateCaughtCount()).isEqualTo(1L);
        assertThat(repo.readBackEmptyCount()).isEqualTo(1L);
    }

    @Test
    @DisplayName("T4-7 空键/派生不一致入参一律拒（禁把 NULL 键写进唯一列）")
    void blankOrInconsistentKeyRejected() {
        MybatisTicketDraftRepository repo = DraftDbKit.repository();
        Instant occurredAt = Instant.ofEpochMilli(1_764_835_000_000L);
        TwoTicketDraftPO po = row(DraftDbKit.FIXTURE_TENANT, DraftDbKit.FIXTURE_ACTOR,
                "DV-BLK-1", "E0501", occurredAt, "键一致性");

        po.setIdempotencyKey("  ");
        assertThrows(IllegalArgumentException.class, () -> repo.insertReturningExisting(po));

        TwoTicketDraftPO mismatched = row(DraftDbKit.FIXTURE_TENANT, DraftDbKit.FIXTURE_ACTOR,
                "DV-BLK-1", "E0501", occurredAt, "键一致性");
        mismatched.setDraftId("DR-" + "a".repeat(32));
        assertThrows(IllegalArgumentException.class, () -> repo.insertReturningExisting(mismatched));

        assertThrows(IllegalArgumentException.class, () -> repo.findByKey("  "));
        assertThrows(IllegalArgumentException.class, () -> repo.countByKey(null));
        assertThat(repo.findByKey("DR-" + "0".repeat(32))).isNull();
    }

    @Test
    @DisplayName("T4-8 夹具归零：本类所有 two-fixture- 行清理后计数为 0")
    void fixturesCleanedToBaseline() {
        MybatisTicketDraftRepository repo = DraftDbKit.repository();
        repo.insertReturningExisting(row(DraftDbKit.FIXTURE_TENANT, DraftDbKit.FIXTURE_ACTOR,
                "DV-CLN-1", "E0501", Instant.ofEpochMilli(1_764_836_000_000L), "清理臂"));
        assertThat(DraftDbKit.totalFixtureRows()).isGreaterThanOrEqualTo(1L);

        int deleted = DraftDbKit.deleteFixtures();
        assertThat(deleted).isGreaterThanOrEqualTo(1);
        assertThat(DraftDbKit.totalFixtureRows()).isZero();
    }
}
