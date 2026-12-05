package com.zl.d52.tool.approval;

import com.zl.d52.common.ResultCode;
import com.zl.d52.tool.config.ToolProperties;
import com.zl.d52.tool.draft.TicketDraftExpiryPolicy;
import com.zl.d52.tool.draft.TicketDraftStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * T8 过期视图态（任务书 §5.3/§9.1，I5/I6；<b>注入固定 Clock，边界可测</b>）。
 *
 * <p>A10 的「过期可测性验收」在本族兑现：库内零 EXPIRED 的前提下，
 * 恰等可审 / +1ms 不可审 两个边界必须都拿到确定答案——若实现偷用
 * Instant.now()（忽略注入时钟），两臂会随真实时间漂移，测不出来才算真缺陷。</p>
 */
@DisplayName("T8 过期：闭区间边界 + 视图态推导 + TTL 校验")
class TicketDraftExpiryTest {

    private static final Instant CREATED = Instant.parse("2026-12-05T09:17:42Z");
    private static final long TTL = TicketDraftExpiryPolicy.TTL_DEFAULT_MILLIS;
    private static final Instant DEADLINE = CREATED.plusMillis(TTL);

    @TempDir
    static Path tmp;

    @BeforeAll
    static void requireDb() {
        assumeTrue(ApprovalTestKit.dbAvailable(),
                "真库不可达：" + ApprovalTestKit.probeError());
    }

    @AfterAll
    static void cleanup() {
        if (ApprovalTestKit.dbAvailable()) {
            ApprovalTestKit.cleanupFixtures();
        }
    }

    @Test
    @DisplayName("T8-1 闭区间：now==deadline 恰等可审；deadline−1ms 亦可审（边界归可审侧，§5.3）")
    void deadlineInclusive() {
        assertThat(TicketDraftExpiryPolicy.approvable(
                TicketDraftStatus.PENDING_APPROVAL, DEADLINE, CREATED, TTL)).isTrue();
        assertThat(TicketDraftExpiryPolicy.approvable(
                TicketDraftStatus.PENDING_APPROVAL, DEADLINE.minusMillis(1), CREATED, TTL)).isTrue();
    }

    @Test
    @DisplayName("T8-2 越界一毫秒即不可审（边界两侧语义相反，禁两侧同判）")
    void oneMillisPastDeadlineNotApprovable() {
        assertThat(TicketDraftExpiryPolicy.approvable(
                TicketDraftStatus.PENDING_APPROVAL, DEADLINE.plusMillis(1), CREATED, TTL)).isFalse();
    }

    @Test
    @DisplayName("T8-3 终态恒不可再审：APPROVED/REJECTED/EXPIRED 入参一律 false（与时间无关）")
    void terminalNeverApprovable() {
        for (TicketDraftStatus stored : List.of(TicketDraftStatus.APPROVED,
                TicketDraftStatus.REJECTED, TicketDraftStatus.EXPIRED)) {
            assertThat(TicketDraftExpiryPolicy.approvable(stored, CREATED, CREATED, TTL))
                    .as("stored=%s 不该可审", stored).isFalse();
        }
    }

    @Test
    @DisplayName("T8-4 viewStatusOf 推导：PENDING 过期→EXPIRED；终态不受过期影响（视图态≠业务终态）")
    void viewStatusDerivation() {
        assertThat(TicketDraftExpiryPolicy.viewStatusOf(TicketDraftStatus.PENDING_APPROVAL,
                DEADLINE.minusMillis(1), CREATED, TTL)).isEqualTo(TicketDraftStatus.PENDING_APPROVAL);
        assertThat(TicketDraftExpiryPolicy.viewStatusOf(TicketDraftStatus.PENDING_APPROVAL,
                DEADLINE.plusMillis(1), CREATED, TTL)).isEqualTo(TicketDraftStatus.EXPIRED);
        assertThat(TicketDraftExpiryPolicy.viewStatusOf(TicketDraftStatus.APPROVED,
                DEADLINE.plusMillis(1), CREATED, TTL)).isEqualTo(TicketDraftStatus.APPROVED);
        assertThat(TicketDraftExpiryPolicy.viewStatusOf(TicketDraftStatus.REJECTED,
                Instant.EPOCH, CREATED, TTL)).isEqualTo(TicketDraftStatus.REJECTED);
    }

    @Test
    @DisplayName("T8-5 deadlineOf 单一权威：createdAt+ttl 逐毫秒可复算（无隐藏时区/取整）")
    void deadlinePureArithmetic() {
        assertThat(TicketDraftExpiryPolicy.deadlineOf(CREATED, TTL)).isEqualTo(DEADLINE);
        assertThat(TicketDraftExpiryPolicy.deadlineOf(CREATED, 3_600_000L))
                .isEqualTo(CREATED.plusSeconds(3600));
        assertThatThrownBy(() -> TicketDraftExpiryPolicy.deadlineOf(null, TTL))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("T8-6 过期决策：4096 + 库内仍 PENDING（I5）+ 行 expired_at_apply=1·effective=0")
    void expiredDecisionRejectedWithoutMutation() {
        Instant oldCreated = Instant.now().minusMillis(TTL + 60_000L);
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, oldCreated);
        TicketApprovalService svc = ApprovalTestKit.service(ApprovalTestKit.draftRepo(),
                ApprovalTestKit.approvalRepo(),
                ApprovalTestKit.ledgerAt(tmp.resolve("t8.jsonl")),
                Clock.systemUTC(), TTL);
        var out = svc.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                draftId, "APPROVED", "过期臂", "t8-trace", "r1");
        assertThat(out.code()).isEqualTo(ResultCode.APPROVAL_TICKET_EXPIRED);
        assertThat(out.viewStatus()).isEqualTo("EXPIRED");
        assertThat(out.storedStatus()).isEqualTo("PENDING_APPROVAL");
        assertThat(ApprovalTestKit.draftStatusInDb(draftId))
                .as("I5：库内永不为 EXPIRED").isEqualTo("PENDING_APPROVAL");
        var row = ApprovalTestKit.approvalByKey(out.approvalId());
        assertThat(row.getExpiredAtApply()).isTrue();
        assertThat(row.getEffective()).isFalse();
        assertThat(ApprovalTestKit.cleanupFixtures()).isGreaterThan(0);
    }

    @Test
    @DisplayName("T8-7 视图 API：过期草稿 view 面 viewStatus=EXPIRED 而 storedStatus=PENDING_APPROVAL（分列展示）")
    void viewFaceShowsExpired() {
        Instant oldCreated = Instant.now().minusMillis(TTL + 1);
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, oldCreated);
        TicketApprovalService svc = ApprovalTestKit.service(ApprovalTestKit.draftRepo(),
                ApprovalTestKit.approvalRepo(),
                ApprovalTestKit.ledgerAt(tmp.resolve("t8v.jsonl")),
                Clock.systemUTC(), TTL);
        var view = svc.view(ApprovalTestKit.FIXTURE_TENANT, draftId, "t8-trace", "v1");
        assertThat(view.code()).isEqualTo(ResultCode.SUCCESS);
        assertThat(view.viewStatus()).isEqualTo("EXPIRED");
        assertThat(view.storedStatus()).isEqualTo("PENDING_APPROVAL");
        assertThat(ApprovalTestKit.cleanupFixtures()).isGreaterThan(0);
    }

    @Test
    @DisplayName("T8-8 TTL 校验双读单源：Properties 与 Service 同认 [1h, 7d]，越界即 fail-fast")
    void ttlRangeBothSides() {
        ToolProperties tooShort = new ToolProperties();
        tooShort.setTicketApprovalTtlMillis(TicketDraftExpiryPolicy.TTL_MIN_MILLIS - 1);
        assertThatThrownBy(tooShort::requireValid)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TOOL_CONFIG_INVALID");
        ToolProperties tooLong = new ToolProperties();
        tooLong.setTicketApprovalTtlMillis(TicketDraftExpiryPolicy.TTL_MAX_MILLIS + 1);
        assertThatThrownBy(tooLong::requireValid)
                .isInstanceOf(IllegalStateException.class);
        ToolProperties ok = new ToolProperties();
        ok.setTicketApprovalTtlMillis(TicketDraftExpiryPolicy.TTL_DEFAULT_MILLIS);
        assertThatCode(ok::requireValid).doesNotThrowAnyException();
        // Service 侧同判据（装配面第二闸）：validateTtl 是 @PostConstruct 生命周期件，
        // 手工装配不经 Spring 容器 → 显式调用复现容器启动行为（run1 校准）。
        var tooSmallSvc = ApprovalTestKit.service(ApprovalTestKit.draftRepo(),
                ApprovalTestKit.approvalRepo(),
                ApprovalTestKit.ledgerAt(tmp.resolve("t8t.jsonl")),
                Clock.systemUTC(), 1000L);
        assertThatThrownBy(tooSmallSvc::validateTtl)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TOOL_CONFIG_INVALID");
    }

    @Test
    @DisplayName("T8-9 时区无关性：同 instant 经 UTC 与 UTC+8 两钟取值，deadline/可审判定逐字一致（D10）")
    void timezoneIndependent() {
        Instant now = DEADLINE.minusMillis(1);
        Clock utc = Clock.fixed(now, ZoneOffset.UTC);
        Clock cn = Clock.fixed(now, ZoneId.of("Asia/Shanghai"));
        assertThat(TicketDraftExpiryPolicy.deadlineOf(CREATED, TTL))
                .isEqualTo(CREATED.plusMillis(TTL));
        assertThat(TicketDraftExpiryPolicy.approvable(
                TicketDraftStatus.PENDING_APPROVAL, utc.instant(), CREATED, TTL))
                .isEqualTo(TicketDraftExpiryPolicy.approvable(
                        TicketDraftStatus.PENDING_APPROVAL, cn.instant(), CREATED, TTL))
                .isTrue();
    }
}
