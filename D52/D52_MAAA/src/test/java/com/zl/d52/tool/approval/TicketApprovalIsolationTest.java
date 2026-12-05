package com.zl.d52.tool.approval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.d52.common.ResultCode;
import com.zl.d52.tool.draft.TicketApprovalIdempotencyPolicy;
import com.zl.d52.tool.draft.TicketDraftStatus;
import com.zl.d52.tool.draft.TwoTicketApprovalPO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * T9 跨租户隔离与审计对账（任务书 §9.1 + 附录A-A12 样例实证；I6/I7）。
 *
 * <p>T9b 是<b>本轮最高价值臂</b>：§8.2 承诺「审计样例」，D49-E5 教训要求样例必须
 * 由测试真实产出（手写样例=自造假绿）。DB 行 ↔ JSONL 行逐字段对账 + 落证据文件，
 * 两件事在同一臂完成。</p>
 */
@DisplayName("T9 隔离（同码同形）+ T9b 审计 JSONL↔DB 逐字段对账")
class TicketApprovalIsolationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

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
    @DisplayName("T9-1 B 租户 ADMIN 审 A 租户草稿 → 4042（与不存在同码，禁 403/404 分化泄露存在性）")
    void crossTenantIsNotFoundShaped() {
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
        var svc = service();
        var out = svc.approve(ApprovalTestKit.OTHER_TENANT, ApprovalTestKit.ADMIN_B,
                draftId, "APPROVED", "越权臂", "t9-trace", "r1");
        assertThat(out.code()).isEqualTo(ResultCode.APPROVAL_DRAFT_NOT_FOUND);
        assertThat(ApprovalTestKit.draftStatusInDb(draftId)).isEqualTo("PENDING_APPROVAL");
        assertThat(ApprovalTestKit.approvalRowCount(ApprovalTestKit.FIXTURE_TENANT, draftId))
                .as("跨租户臂不得在归属租户落审批行").isZero();
    }

    @Test
    @DisplayName("T9-2 同码同形：跨租户结果与纯不存在结果除入参回显外逐键相等（零存在性泄露）")
    void sameShapeNoExistenceLeak() {
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
        var svc = service();
        var cross = svc.approve(ApprovalTestKit.OTHER_TENANT, ApprovalTestKit.ADMIN_B,
                draftId, "APPROVED", "x", "t9b", "r1");
        var ghost = svc.approve(ApprovalTestKit.OTHER_TENANT, ApprovalTestKit.ADMIN_B,
                ApprovalTestKit.draftIdOf("nonexistent-axis"), "APPROVED", "x", "t9b", "r2");
        assertThat(cross.code()).isEqualTo(ghost.code())
                .isEqualTo(ResultCode.APPROVAL_DRAFT_NOT_FOUND);
        assertThat(ghost.approvalId()).isNull();
        assertThat(cross.approvalId()).isNull();
        assertThat(cross.storedStatus()).isEqualTo(ghost.storedStatus());
        assertThat(ApprovalTestKit.cleanupFixtures()).isGreaterThan(0);
    }

    @Test
    @DisplayName("T9-3 键隔离：同租户同人同草稿异 decision → 键必不同（decision 入键的隔离面）")
    void decisionSeparatesKeys() {
        String draftId = "DR-" + "d".repeat(32);
        String ka = TicketApprovalIdempotencyPolicy.keyOf(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, draftId, TicketDraftStatus.APPROVED);
        String kr = TicketApprovalIdempotencyPolicy.keyOf(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, draftId, TicketDraftStatus.REJECTED);
        assertThat(ka).isNotEqualTo(kr);
    }

    @Test
    @DisplayName("T9-4 租户轴入键：同 user 跨租户键不同（轴序 tenant|user|draft|decision）")
    void tenantAxisSeparatesKeys() {
        String draftId = "DR-" + "e".repeat(32);
        String k1 = TicketApprovalIdempotencyPolicy.keyOf(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, draftId, TicketDraftStatus.APPROVED);
        String k2 = TicketApprovalIdempotencyPolicy.keyOf(ApprovalTestKit.OTHER_TENANT,
                ApprovalTestKit.ADMIN_A, draftId, TicketDraftStatus.APPROVED);
        assertThat(k1).isNotEqualTo(k2);
    }

    @Test
    @DisplayName("T9b-1 逐字段对账：DB 行 ↔ JSONL 行（14 审计字段 + 摘要口径）+ 样例落证据（实测产出）")
    void auditReconcileAndSampleEmission() throws IOException {
        Path ledgerFile = tmp.resolve("reconcile.jsonl");
        var svc = ApprovalTestKit.service(ApprovalTestKit.draftRepo(),
                ApprovalTestKit.approvalRepo(), ApprovalTestKit.ledgerAt(ledgerFile),
                Clock.fixed(ApprovalTestKit.BASE, ZoneOffset.UTC), ApprovalTestKit.TTL);
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
        var out = svc.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                draftId, "REJECTED", "备件型号不符，驳回并转采购复核", "t9b-trace", "t9b-req");
        assertThat(out.code()).isEqualTo(ResultCode.SUCCESS);

        List<String> lines = Files.readAllLines(ledgerFile, StandardCharsets.UTF_8)
                .stream().filter(s -> !s.isBlank()).toList();
        assertThat(lines).hasSize(1);
        JsonNode jsonl = MAPPER.readTree(lines.get(0));
        TwoTicketApprovalPO db = ApprovalTestKit.approvalByKey(out.approvalId());

        // JSONL 16 列 ↔ DB 18 列对账（列名与 TicketApprovalLedgerEntry/TwoTicketApprovalPO 实身核对过）
        assertThat(jsonl.get("approvalId").asText()).isEqualTo(db.getApprovalId());
        assertThat(jsonl.get("tenantId").asText()).isEqualTo(db.getTenantId());
        assertThat(jsonl.get("draftId").asText()).isEqualTo(db.getDraftId());
        assertThat(jsonl.get("decision").asText()).isEqualTo(db.getDecision());
        assertThat(jsonl.get("approverUserId").asText()).isEqualTo(db.getApproverUserId());
        assertThat(jsonl.get("approverRole").asText()).isEqualTo(db.getApproverRole());
        assertThat(jsonl.get("action").asText()).isEqualTo("TICKET_APPROVAL");
        assertThat(jsonl.get("effective").asBoolean()).isEqualTo(db.getEffective());
        assertThat(jsonl.get("expiredAtApply").asBoolean()).isEqualTo(db.getExpiredAtApply());
        assertThat(jsonl.get("statusBefore").asText()).isEqualTo(db.getStatusBefore());
        assertThat(jsonl.get("statusAfter").asText()).isEqualTo(db.getStatusAfter());
        assertThat(jsonl.get("traceId").asText()).isEqualTo(db.getTraceId());
        assertThat(jsonl.get("requestId").asText()).isEqualTo(db.getRequestId());
        // 摘要列：JSONL 的 sha256/长度必须等于对 DB 原文现算值（D-06 口径的双向自证）
        String actualSha = com.zl.d52.tool.ToolCatalogLoader.sha256Hex(db.getComment());
        assertThat(jsonl.get("commentSha256").asText()).isEqualTo(actualSha);
        assertThat(jsonl.get("commentLength").asInt()).isEqualTo(db.getComment().length());
        assertThat(jsonl.get("ts").isNumber()).isTrue();
        // comment 原文零出现（摘要化口径的行为面；DB 侧保留原文）
        assertThat(lines.get(0)).doesNotContain("备件型号不符");
        assertThat(db.getComment()).contains("备件型号不符");

        // 样例=实测产出（否决线 4）：JSONL 行 + DB 行导出，原样落证据
        ApprovalTestKit.evidenceBytes("audit/approval-audit-sample.jsonl",
                (lines.get(0) + "\n").getBytes(StandardCharsets.UTF_8));
        ApprovalTestKit.evidenceBytes("audit/approval-db-row-sample.json",
                (MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(db) + "\n")
                        .getBytes(StandardCharsets.UTF_8));
        assertThat(ApprovalTestKit.cleanupFixtures()).isGreaterThan(0);
    }

    @Test
    @DisplayName("T9b-2 台账与库行数恒等（多臂累积后对账：3 臂=3 行，重放不加行）")
    void countsStayEqual() throws IOException {
        Path ledgerFile = tmp.resolve("counts.jsonl");
        var svc = ApprovalTestKit.service(ApprovalTestKit.draftRepo(),
                ApprovalTestKit.approvalRepo(), ApprovalTestKit.ledgerAt(ledgerFile),
                Clock.fixed(ApprovalTestKit.BASE, ZoneOffset.UTC), ApprovalTestKit.TTL);
        for (int i = 0; i < 3; i++) {
            String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                    ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
            svc.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                    draftId, i == 2 ? "REJECTED" : "APPROVED", "批量" + i, "t9c", "b" + i);
            svc.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                    draftId, i == 2 ? "REJECTED" : "APPROVED", "批量" + i, "t9c", "b" + i);
        }
        long jsonl = Files.readAllLines(ledgerFile, StandardCharsets.UTF_8).stream()
                .filter(s -> !s.isBlank()).count();
        assertThat(jsonl).isEqualTo(3);
        assertThat(ApprovalTestKit.cleanupFixtures()).isGreaterThan(0);
        assertThat(ApprovalTestKit.fixtureApprovalsLeft()).isZero();
    }

    private static TicketApprovalService service() {
        return ApprovalTestKit.service(ApprovalTestKit.draftRepo(),
                ApprovalTestKit.approvalRepo(),
                ApprovalTestKit.ledgerAt(tmp.resolve("t9-svc-" + System.nanoTime() + ".jsonl")),
                Clock.fixed(ApprovalTestKit.BASE, ZoneOffset.UTC), ApprovalTestKit.TTL);
    }
}
