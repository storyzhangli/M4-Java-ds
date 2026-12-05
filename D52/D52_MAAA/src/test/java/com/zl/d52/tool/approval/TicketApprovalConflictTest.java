package com.zl.d52.tool.approval;

import com.zl.d52.common.ResultCode;
import com.zl.d52.tool.draft.TicketApprovalIdempotencyPolicy;
import com.zl.d52.tool.draft.TicketDraftStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T6 幂等 vs 冲突语义分离（任务书 §9.1 + 否决线 3：<b>显式对比臂</b>）。
 *
 * <p>否决线 3 原文：重放臂只断"没报错"、不区分 201 与 4095。本族的核心断言不是
 * 各自码值，而是<b>同场景下 201 与 4095 必须不同码、且各自的行语义不同</b>
 * （201 命中既有 effective=true 行；4095 新落 effective=false 行）——
 * 若实现把两者合并成一个码，本族必红。</p>
 */
@DisplayName("T6 重放(201) vs 冲突(4095) 显式对比")
class TicketApprovalConflictTest {

    @TempDir
    static Path tmp;

    @BeforeAll
    static void requireDb() {
        Assumptions.assumeTrue(ApprovalTestKit.dbAvailable(),
                "真库不可达：" + ApprovalTestKit.probeError());
    }

    @AfterEach
    void sweep() {
        if (ApprovalTestKit.dbAvailable()) {
            ApprovalTestKit.cleanupFixtures();
        }
        ApprovalTestKit.signOut();
    }

    @AfterAll
    static void lastCleanup() {
        if (ApprovalTestKit.dbAvailable()) {
            ApprovalTestKit.cleanupFixtures();
        }
    }

    @Test
    @DisplayName("T6-1 同键同人重放=201；另一 ADMIN 终判后决策=4095——同草稿同值对象两码并存")
    void replayAndConflictCoexist() {
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
        TicketApprovalService svcA = service();
        TicketApprovalService svcB = service();

        var first = svcA.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                draftId, "APPROVED", "甲批准", "t6-trace", "1");
        var replay = svcA.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                draftId, "APPROVED", "甲批准", "t6-trace", "2");
        var conflict = svcB.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_B,
                draftId, "REJECTED", "乙抢判", "t6-trace", "3");

        assertThat(first.code()).isEqualTo(ResultCode.SUCCESS);
        assertThat(replay.code()).isEqualTo(ResultCode.APPROVAL_IDEMPOTENT_REPLAY);
        assertThat(conflict.code()).isEqualTo(ResultCode.APPROVAL_ALREADY_DECIDED);
        assertThat(replay.code())
                .as("否决线 3：201 与 4095 必须不同码（同码即判语义合并）")
                .isNotEqualTo(conflict.code());
    }

    @Test
    @DisplayName("T6-2 行级差异：201 复用既有 effective=true 行；4095 新落 effective=false 行")
    void rowSemanticsDiffer() {
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
        TicketApprovalService svc = service();
        svc.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                draftId, "APPROVED", "甲", "t6b-trace", "1");
        svc.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                draftId, "APPROVED", "甲", "t6b-trace", "2");
        svc.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_B,
                draftId, "APPROVED", "乙", "t6b-trace", "3");

        var rows = ApprovalTestKit.approvalRows(ApprovalTestKit.FIXTURE_TENANT, draftId);
        assertThat(rows).hasSize(2);
        long effective = rows.stream().filter(r -> Boolean.TRUE.equals(r.getEffective())).count();
        long replayed = rows.stream()
                .filter(r -> r.getIdempotencyKey().equals(TicketApprovalIdempotencyPolicy.keyOf(
                        ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A, draftId,
                        TicketDraftStatus.APPROVED)))
                .count();
        assertThat(effective).as("同人双臂恰 1 条生效").isEqualTo(1);
        assertThat(replayed).as("重放臂不新增行").isEqualTo(1);
        assertThat(ApprovalTestKit.draftStatusInDb(draftId)).isEqualTo("APPROVED");
    }

    @Test
    @DisplayName("T6-3 冲突不改终态也不动时间：败者写后胜者 decided_at 逐字不变（只追加无覆盖）")
    void conflictNeverMutatesWinnerRow() {
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
        TicketApprovalService svc = service();
        var win = svc.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                draftId, "APPROVED", "首判", "t6c-trace", "1");
        var winnerRow = ApprovalTestKit.approvalByKey(win.approvalId());
        java.time.LocalDateTime decidedAt = winnerRow.getDecidedAt();
        svc.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_B,
                draftId, "REJECTED", "败者", "t6c-trace", "2");
        var after = ApprovalTestKit.approvalByKey(win.approvalId());
        assertThat(after.getDecidedAt())
                .as("败者臂不得改写胜者行时间戳（无 UPDATE 路径）").isEqualTo(decidedAt);
        assertThat(after.getEffective()).isTrue();
    }

    private static TicketApprovalService service() {
        return ApprovalTestKit.service(ApprovalTestKit.draftRepo(),
                ApprovalTestKit.approvalRepo(),
                ApprovalTestKit.ledgerAt(tmp.resolve("t6-ledger-" + System.nanoTime() + ".jsonl")),
                Clock.fixed(ApprovalTestKit.BASE, ZoneOffset.UTC), ApprovalTestKit.TTL);
    }
}
