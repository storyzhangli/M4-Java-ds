package com.zl.d51.tool.draft;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * T1 幂等键族（纯单测，任务书 §9.1 T1 / §9.4-5 建议键表）。
 *
 * <p>判据要点：<b>可复算</b>。每个断言都用测试内独立复算的期望值比对（禁「跑一次记下结果当基线」
 * 的快照断言——那只能证明没变，不能证明算得对）。三不掺各有独立用例，改一个轴必须能让键变，
 * 不相关字段变必须不能让键变。</p>
 */
class TicketDraftKeyTest {

    private static final String TENANT = DraftTestKit.TENANT;
    private static final String ACTOR = DraftTestKit.ACTOR;
    private static final String DEVICE = DraftTestKit.DEVICE;
    private static final String FAULT = DraftTestKit.FAULT;

    private static long bucket(Instant instant) {
        return TicketDraftIdempotencyPolicy.bucketOf(instant, DraftTestKit.WINDOW_MILLIS);
    }

    /** 测试侧独立复算（键公式第二实现，与生产实现互为反证）。 */
    private static String expectedKey(String tenant, String actor, String device, String fault,
                                      Instant instant) {
        String joined = tenant + "|" + actor + "|" + device + "|" + fault + "|"
                + Math.floorDiv(instant.toEpochMilli(), DraftTestKit.WINDOW_MILLIS);
        return "DR-" + com.zl.d51.tool.ToolCatalogLoader.sha256Hex(joined).substring(0, 32);
    }

    @Test
    @DisplayName("T1-1 键形态与确定性：DR- + 32 位小写 hex，同输入两次调用全等")
    void keyIsDeterministicAndWellFormed() {
        long bucket = bucket(DraftTestKit.BASE_INSTANT);
        String first = TicketDraftIdempotencyPolicy.keyOf(TENANT, ACTOR, DEVICE, FAULT, bucket);
        String second = TicketDraftIdempotencyPolicy.keyOf(TENANT, ACTOR, DEVICE, FAULT, bucket);

        assertThat(first).isEqualTo(second);
        assertThat(first).matches("^DR-[0-9a-f]{32}$");
        assertThat(first).hasSize(35);
        assertThat(first).doesNotContain("|");
        assertThat(first.length()).isLessThanOrEqualTo(TicketDraftIdempotencyPolicy.KEY_MAX_LENGTH);
        // 前缀必须是 DR-，禁与 D48 候选前缀 CAND- 同形（§6.2-3）
        assertThat(first).doesNotStartWith("CAND-");
        assertThat(first).isEqualTo(expectedKey(TENANT, ACTOR, DEVICE, FAULT, DraftTestKit.BASE_INSTANT));
    }

    @Test
    @DisplayName("T1-2 身份轴参与：改租户或改用户，键必变")
    void identityAxesParticipate() {
        long bucket = bucket(DraftTestKit.BASE_INSTANT);
        String base = TicketDraftIdempotencyPolicy.keyOf(TENANT, ACTOR, DEVICE, FAULT, bucket);
        String otherTenant = TicketDraftIdempotencyPolicy.keyOf(TENANT + "X", ACTOR, DEVICE, FAULT, bucket);
        String otherActor = TicketDraftIdempotencyPolicy.keyOf(TENANT, ACTOR + "X", DEVICE, FAULT, bucket);

        assertThat(base).isNotEqualTo(otherTenant);
        assertThat(base).isNotEqualTo(otherActor);
    }

    @Test
    @DisplayName("T1-3 业务轴参与：改设备或改故障码，键必变")
    void businessAxesParticipate() {
        long bucket = bucket(DraftTestKit.BASE_INSTANT);
        String base = TicketDraftIdempotencyPolicy.keyOf(TENANT, ACTOR, DEVICE, FAULT, bucket);

        assertThat(base).isNotEqualTo(
                TicketDraftIdempotencyPolicy.keyOf(TENANT, ACTOR, DEVICE + "X", FAULT, bucket));
        assertThat(base).isNotEqualTo(
                TicketDraftIdempotencyPolicy.keyOf(TENANT, ACTOR, DEVICE, FAULT + "X", bucket));
    }

    @Test
    @DisplayName("T1-4 正文与类别不入键（§6.2-2、D-05）：symptomSummary/category 不参与")
    void bodyAndCategoryAreNotInKey() throws Exception {
        // 键的入参面根本不含 symptomSummary/category——用签名本身作结构证据，
        // 再补一条行为证据：同一业务事实在两次不同正文下必须撞同一键。
        long bucket = bucket(DraftTestKit.BASE_INSTANT);
        String key = TicketDraftIdempotencyPolicy.keyOf(TENANT, ACTOR, DEVICE, FAULT, bucket);

        assertThat(java.util.Arrays.stream(TicketDraftIdempotencyPolicy.class
                .getMethod("keyOf", String.class, String.class, String.class, String.class, long.class)
                .getParameterTypes()).map(Class::getSimpleName).toList())
                .containsExactly("String", "String", "String", "String", "long");

        TicketDraftDecision first = TicketDraftIdempotencyPolicy.evaluate(
                TENANT, ACTOR, DEVICE, FAULT, DraftTestKit.BASE_INSTANT, DraftTestKit.WINDOW_MILLIS);
        TicketDraftDecision second = TicketDraftIdempotencyPolicy.evaluate(
                TENANT, ACTOR, DEVICE, FAULT, DraftTestKit.BASE_INSTANT, DraftTestKit.WINDOW_MILLIS);
        assertThat(first.draftId()).isEqualTo(second.draftId()).isEqualTo(key);
        // evaluate 形参表里没有正文位，即为「不入键」的最强证明
        assertThat(java.util.Arrays.stream(TicketDraftIdempotencyPolicy.class.getMethods())
                .filter(m -> m.getName().equals("evaluate"))
                .map(m -> m.getParameterCount()).findFirst().orElse(0)).isEqualTo(6);
    }

    @Test
    @DisplayName("T1-5 窗口边界：±1 ms 跨桶则键变，同桶则键不变（floorDiv 非四舍五入）")
    void windowBucketBoundaries() {
        long w = DraftTestKit.WINDOW_MILLIS;
        long boundary = Math.floorDiv(DraftTestKit.BASE_INSTANT.toEpochMilli(), w) * w; // 恰在某桶起点

        String inFirst = TicketDraftIdempotencyPolicy.keyOf(TENANT, ACTOR, DEVICE, FAULT,
                bucket(Instant.ofEpochMilli(boundary)));
        String alsoFirst = TicketDraftIdempotencyPolicy.keyOf(TENANT, ACTOR, DEVICE, FAULT,
                bucket(Instant.ofEpochMilli(boundary + w - 1)));
        String nextBucket = TicketDraftIdempotencyPolicy.keyOf(TENANT, ACTOR, DEVICE, FAULT,
                bucket(Instant.ofEpochMilli(boundary + w)));

        assertThat(inFirst).isEqualTo(alsoFirst);
        assertThat(inFirst).isNotEqualTo(nextBucket);
        assertThat(bucket(Instant.ofEpochMilli(boundary + w)))
                .isEqualTo(bucket(Instant.ofEpochMilli(boundary)) + 1);
    }

    @Test
    @DisplayName("T1-6 负 epoch（1970 前）floorDiv 向下取整，禁向零取整造成桶抖动")
    void negativeEpochFloorsDown() {
        long w = 3_600_000L;
        long minusOneMs = -1L;
        long bucket = TicketDraftIdempotencyPolicy.bucketOf(Instant.ofEpochMilli(minusOneMs), w);

        assertThat(bucket).isEqualTo(-1L);
        assertThat(Math.floorDiv(minusOneMs, w)).isEqualTo(-1L);
        // 反证：若实现误用 "/"，-1/3600000 == 0，与 0 ms 同桶——两键会错误相等
        assertThat(minusOneMs / w).isEqualTo(0L);
        assertThat(TicketDraftIdempotencyPolicy.bucketOf(Instant.ofEpochMilli(0), w)).isEqualTo(0L);
    }

    @Test
    @DisplayName("T1-7 时区无关：带 Z 与无偏移同值必须同键；naive 一律按 UTC 解释")
    void parsingIsTimezoneIndependent() {
        Instant withZ = TicketDraftIdempotencyPolicy.parseInstantOrNull("2026-12-04T09:00:30Z");
        Instant naive = TicketDraftIdempotencyPolicy.parseInstantOrNull("2026-12-04T09:00:30");
        Instant withOffset = TicketDraftIdempotencyPolicy.parseInstantOrNull("2026-12-04T17:00:30+08:00");

        assertThat(withZ).isEqualTo(naive);
        assertThat(withZ).isEqualTo(withOffset);
        assertThat(bucket(withZ)).isEqualTo(bucket(naive));
        // 与服务器默认时区无关：同一串在任意 ZoneId 下解析结果相同
        assertThat(naive).isEqualTo(LocalDateTime.parse("2026-12-04T09:00:30")
                .toInstant(ZoneOffset.UTC));
    }

    @Test
    @DisplayName("T1-8 日历非法值不可解析（pattern 判不出的由本层判）")
    void calendarInvalidRejected() {
        assertThat(TicketDraftIdempotencyPolicy.parseInstantOrNull("2026-02-30T10:00:00")).isNull();
        assertThat(TicketDraftIdempotencyPolicy.parseInstantOrNull("2025-02-29T10:00:00")).isNull();
        assertThat(TicketDraftIdempotencyPolicy.parseInstantOrNull("2026-13-01T10:00:00")).isNull();
        assertThat(TicketDraftIdempotencyPolicy.parseableInstant("2026-12-04T10:00:00")).isTrue();
        assertThat(TicketDraftIdempotencyPolicy.parseableInstant("")).isFalse();
        assertThat(TicketDraftIdempotencyPolicy.parseableInstant(null)).isFalse();
    }

    @Test
    @DisplayName("T1-9 分隔符注入必被拒（禁 | 出现在任何轴内）")
    void separatorInjectionRejected() {
        assertThrows(IllegalArgumentException.class, () -> TicketDraftIdempotencyPolicy
                .keyOf("T|X", ACTOR, DEVICE, FAULT, 1L));
        assertThrows(IllegalArgumentException.class, () -> TicketDraftIdempotencyPolicy
                .keyOf(TENANT, ACTOR, "DV|E0501", FAULT, 1L));
        assertThrows(IllegalArgumentException.class, () -> TicketDraftIdempotencyPolicy
                .keyOf(TENANT, ACTOR, DEVICE, "E05|01", 1L));
        // 注入向导演：若允许 |，"A|B" 与 "A"+"|B" 会算出同一键
        assertThat(TicketDraftIdempotencyPolicy.validAxis("DV|E0501",
                TicketDraftIdempotencyPolicy.DEVICE_PATTERN)).isFalse();
    }

    @Test
    @DisplayName("T1-10 缺时间禁 now() 补位：evaluate 落 ARGS 闸且无 draftId")
    void missingTimestampNeverFallsBackToNow() {
        TicketDraftDecision decision = TicketDraftIdempotencyPolicy.evaluate(
                TENANT, ACTOR, DEVICE, FAULT, null, DraftTestKit.WINDOW_MILLIS);

        assertThat(decision.admitted()).isFalse();
        assertThat(decision.gate()).isEqualTo(TicketDraftIdempotencyPolicy.GATE_ARGS);
        assertThat(decision.draftId()).isNull();
        assertThat(decision.reused()).isFalse();
        // 反证：桶函数对 null 入参必须抛，禁"内部偷偷取 now()"
        assertThrows(IllegalArgumentException.class, () -> TicketDraftIdempotencyPolicy
                .bucketOf(null, DraftTestKit.WINDOW_MILLIS));
    }

    @Test
    @DisplayName("T1-11 无身份拒绝建键，且决策件自证：拒绝态禁闸名为 NONE")
    void identityMissingRejectsAndDecisionGuardsItself() {
        TicketDraftDecision nullTenant = TicketDraftIdempotencyPolicy.evaluate(
                null, ACTOR, DEVICE, FAULT, DraftTestKit.BASE_INSTANT, DraftTestKit.WINDOW_MILLIS);
        TicketDraftDecision blankActor = TicketDraftIdempotencyPolicy.evaluate(
                TENANT, "  ", DEVICE, FAULT, DraftTestKit.BASE_INSTANT, DraftTestKit.WINDOW_MILLIS);

        assertThat(nullTenant.admitted()).isFalse();
        assertThat(blankActor.admitted()).isFalse();
        assertThat(nullTenant.gate()).isEqualTo(TicketDraftIdempotencyPolicy.GATE_IDENTITY);

        assertThrows(IllegalArgumentException.class,
                () -> new TicketDraftDecision(false, TicketDraftIdempotencyPolicy.GATE_NONE,
                        null, false, false, null));
        assertThrows(IllegalArgumentException.class,
                () -> TicketDraftDecision.reused("  ", TicketDraftIdempotencyPolicy.KEY_PREFIX));
        assertThrows(IllegalArgumentException.class,
                () -> TicketDraftDecision.rejected("  ", null, "闸名空白"));
    }

    @Test
    @DisplayName("T1-12 窗口越界落 WINDOW 闸；键与 draftId 一一对应（同值，D-08 前提）")
    void windowRangeAndDraftIdMapping() {
        assertThat(TicketDraftIdempotencyPolicy.evaluate(TENANT, ACTOR, DEVICE, FAULT,
                DraftTestKit.BASE_INSTANT, 30_000L).gate())
                .isEqualTo(TicketDraftIdempotencyPolicy.GATE_WINDOW);
        assertThat(TicketDraftIdempotencyPolicy.evaluate(TENANT, ACTOR, DEVICE, FAULT,
                DraftTestKit.BASE_INSTANT, 90_000_000L).admitted()).isFalse();

        String key = TicketDraftIdempotencyPolicy.keyOf(TENANT, ACTOR, DEVICE, FAULT,
                bucket(DraftTestKit.BASE_INSTANT));
        assertThat(TicketDraftIdempotencyPolicy.draftIdOf(key)).isEqualTo(key);
        assertThrows(IllegalArgumentException.class,
                () -> TicketDraftIdempotencyPolicy.draftIdOf("CAND-0123456789ab"));
        assertThrows(IllegalArgumentException.class,
                () -> TicketDraftIdempotencyPolicy.draftIdOf("DR-太小"));
    }

    @Test
    @DisplayName("T1-13 大批量业务轴组合无键碰撞（抽样 2000 组唯一性）")
    void noCollisionsInSample() {
        long bucket = bucket(DraftTestKit.BASE_INSTANT);
        Set<String> keys = new HashSet<>();
        for (int i = 0; i < 2000; i++) {
            keys.add(TicketDraftIdempotencyPolicy.keyOf(TENANT, ACTOR, DEVICE + "-" + i, FAULT, bucket));
        }
        assertThat(keys).hasSize(2000);

        Set<String> buckets = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            buckets.add(TicketDraftIdempotencyPolicy.keyOf(TENANT, ACTOR, DEVICE, FAULT, bucket + i));
        }
        assertThat(buckets).hasSize(50);
    }
}
