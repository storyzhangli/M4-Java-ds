package com.zl.d52.tool.approval;

import com.zl.d52.common.ResultCode;
import com.zl.d52.tool.draft.TicketApprovalIdempotencyPolicy;
import com.zl.d52.tool.draft.TicketDraftStatus;
import com.zl.d52.tool.draft.TwoTicketApprovalPO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DuplicateKeyException;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T4 幂等重放（任务书 §9.1，I4；<b>真库</b>——§9.2 禁内存替身、禁记 NOT RUN）。
 *
 * <p>uk_two_ticket_approval_key 的正确性必须落在库层真实 1062 上（应用层先查后插
 * 不是并发保护——D51 §6.1 同型纪律的本代镜像：重放判定查回不是防线，uk 才是）。</p>
 */
@DisplayName("T4 审批幂等重放（真库 uk + 键确定性）")
class TicketApprovalIdempotencyDbTest {

    @TempDir
    static Path tmp;

    private static boolean dbReady() {
        return ApprovalTestKit.dbAvailable();
    }

    @BeforeAll
    static void requireDb() {
        Assumptions.assumeTrue(dbReady(),
                "真库不可达：" + ApprovalTestKit.probeError() + "（T4 属 §9.2 库面族，SKIPPED 须计入 BLOCKED 申报）");
    }

    @AfterAll
    static void cleanup() {
        if (dbReady()) {
            ApprovalTestKit.cleanupFixtures();
        }
    }

    @Test
    @DisplayName("T4-1 键构造确定性：同入参两次 keyOf 逐字相等（AP- + 32hex）")
    void keyDeterministic() {
        String k1 = TicketApprovalIdempotencyPolicy.keyOf(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, "DR-" + "a".repeat(32), TicketDraftStatus.APPROVED);
        String k2 = TicketApprovalIdempotencyPolicy.keyOf(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, "DR-" + "a".repeat(32), TicketDraftStatus.APPROVED);
        assertThat(k1).isEqualTo(k2).matches("^AP-[0-9a-f]{32}$");
    }

    @Test
    @DisplayName("T4-2 首次批准：SUCCESS + 库中恰 1 行 effective=true + 草稿 APPROVED")
    void firstApprovePersists() {
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
        var outcome = service().approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                draftId, "APPROVED", "", "t4-trace", "t4-req");
        assertThat(outcome.code()).isEqualTo(ResultCode.SUCCESS);
        assertThat(ApprovalTestKit.approvalRowCount(ApprovalTestKit.FIXTURE_TENANT, draftId))
                .isEqualTo(1);
        assertThat(ApprovalTestKit.draftStatusInDb(draftId)).isEqualTo("APPROVED");
    }

    @Test
    @DisplayName("T4-3 同人同动作重放：201 IDEMPOTENT_REPLAY + 库仍 1 行 + 态不变（L0：重复≠失败）")
    void replayIsSuccessNotConflict() {
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
        var first = service().approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                draftId, "REJECTED", "首轮驳回理由", "t4-trace", "r1");
        assertThat(first.code()).isEqualTo(ResultCode.SUCCESS);
        var replay = service().approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                draftId, "REJECTED", "首轮驳回理由", "t4-trace", "r2");
        assertThat(replay.code()).isEqualTo(ResultCode.APPROVAL_IDEMPOTENT_REPLAY);
        assertThat(replay.effective()).isTrue();
        assertThat(ApprovalTestKit.approvalRowCount(ApprovalTestKit.FIXTURE_TENANT, draftId))
                .as("重放不产生第二行（uk+回读双证）").isEqualTo(1);
        assertThat(ApprovalTestKit.draftStatusInDb(draftId)).isEqualTo("REJECTED");
    }

    @Test
    @DisplayName("T4-4 comment 不入键：改一个字的重放命中同键（对称 D51 symptomSummary 不入键）")
    void commentNeverEntersKey() {
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
        service().approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                draftId, "APPROVED", "理由甲", "t4-trace", "c1");
        var replay = service().approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                draftId, "APPROVED", "理由乙改了一字", "t4-trace", "c2");
        assertThat(replay.code()).isEqualTo(ResultCode.APPROVAL_IDEMPOTENT_REPLAY);
        assertThat(ApprovalTestKit.approvalRowCount(ApprovalTestKit.FIXTURE_TENANT, draftId))
                .isEqualTo(1);
        // 库中保留的是首轮 comment（重放不改写既有行——只追加无 UPDATE 的行为面反证）
        TwoTicketApprovalPO row = ApprovalTestKit.approvalByKey(
                TicketApprovalIdempotencyPolicy.keyOf(ApprovalTestKit.FIXTURE_TENANT,
                        ApprovalTestKit.ADMIN_A, draftId, TicketDraftStatus.APPROVED));
        assertThat(row.getComment()).isEqualTo("理由甲");
    }

    @Test
    @DisplayName("T4-5 库层防线：直插同键第二行 → 真 1062 DuplicateKeyException（非应用层假挡）")
    void ukActuallyGuards() {
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
        service().approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                draftId, "APPROVED", "", "t4-trace", "u1");
        String key = TicketApprovalIdempotencyPolicy.keyOf(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, draftId, TicketDraftStatus.APPROVED);
        TwoTicketApprovalPO dup = ApprovalTestKit.approvalByKey(key);
        assertThatThrownBy(() -> ApprovalTestKit.insertApprovalRow(dup))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate entry");
    }

    @Test
    @DisplayName("T4-6 approvalId 与键同值且形态封闭（§7.2 注；approvalIdOf 拒绝非法形）")
    void approvalIdDerivedFromKeyOnly() {
        String key = TicketApprovalIdempotencyPolicy.keyOf(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, "DR-" + "b".repeat(32), TicketDraftStatus.REJECTED);
        assertThat(TicketApprovalIdempotencyPolicy.approvalIdOf(key)).isEqualTo(key);
        assertThatThrownBy(() -> TicketApprovalIdempotencyPolicy.approvalIdOf("AP-short"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TicketApprovalIdempotencyPolicy.approvalIdOf(
                "DR-" + "c".repeat(32)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("形态");
    }

    private static TicketApprovalService service() {
        return ApprovalTestKit.service(ApprovalTestKit.draftRepo(),
                ApprovalTestKit.approvalRepo(),
                ApprovalTestKit.ledgerAt(tmp.resolve("t4-ledger.jsonl")),
                Clock.fixed(ApprovalTestKit.BASE, ZoneOffset.UTC), ApprovalTestKit.TTL);
    }

    static Map<String, String> unused() {
        return Map.of();
    }
}
