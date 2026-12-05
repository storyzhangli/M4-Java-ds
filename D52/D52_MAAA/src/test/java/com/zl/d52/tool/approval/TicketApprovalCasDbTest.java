package com.zl.d52.tool.approval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zl.d52.common.ResultCode;
import com.zl.d52.tool.draft.MybatisTicketDraftRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T5 抢审 CAS（任务书 §4.4/§5.2 + 否决线 2：<b>必须真并发</b>）。
 *
 * <p>纪律：① 审批人身份必须<b>两个不同 ADMIN</b>——同人双请求只会撞 uk 幂等臂，
 * 结构上测不到 CAS 胜负（本轮最隐蔽的假绿通道，已写进测试 javadoc 而非只写文档）；
 * ② 每轮 fresh 草稿（终态后第二轮恒 4095，测的是终态守卫不是竞态）；
 * ③ 单轮可能因线程调度侥幸同输/同赢序，故 <b>5 轮重复</b>且每轮独立成立；
 * ④ 并发证据 JSON <b>由本测试实测生成</b>落 evidence（手写证据=自造假绿）。</p>
 */
@DisplayName("T5 抢审 CAS：两 ADMIN 真并发×5 轮 + 终态唯一对账")
class TicketApprovalCasDbTest {

    private static final int ROUNDS = 5;
    private static final ObjectMapper PRETTY = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    @TempDir
    static Path tmp;

    @BeforeAll
    static void requireDb() {
        Assumptions.assumeTrue(ApprovalTestKit.dbAvailable(),
                "真库不可达：" + ApprovalTestKit.probeError() + "（T5 属否决线 2 族，SKIPPED 须计入 BLOCKED）");
    }

    @AfterAll
    static void cleanup() {
        if (ApprovalTestKit.dbAvailable()) {
            ApprovalTestKit.cleanupFixtures();
        }
    }

    @Test
    @DisplayName("T5-1 双 ADMIN 并发终判：每轮恒恰 1 胜 1 败、败方 effective=false 留痕、态值∈{APPROVED,REJECTED}")
    void twoAdminsRaceExactlyOneWinner() throws Exception {
        ArrayNode rounds = PRETTY.createArrayNode();
        for (int round = 1; round <= ROUNDS; round++) {
            String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                    ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
            MybatisTicketDraftRepository drafts = ApprovalTestKit.draftRepo();
            long before = drafts.casWinCount();

            // 关键装配：两个 service 共享同一 drafts 仓储实例——casWinCount 是实例字段，
            // 各 new 各的会让读数恒 0（run1 实测教训：断言实例与执行实例必须同一个）。
            TicketApprovalService svcA = ApprovalTestKit.service(drafts,
                    ApprovalTestKit.approvalRepo(),
                    ApprovalTestKit.ledgerAt(tmp.resolve("t5-a-" + round + ".jsonl")),
                    Clock.fixed(ApprovalTestKit.BASE, ZoneOffset.UTC), ApprovalTestKit.TTL);
            TicketApprovalService svcB = ApprovalTestKit.service(drafts,
                    ApprovalTestKit.approvalRepo(),
                    ApprovalTestKit.ledgerAt(tmp.resolve("t5-b-" + round + ".jsonl")),
                    Clock.fixed(ApprovalTestKit.BASE, ZoneOffset.UTC), ApprovalTestKit.TTL);
            CyclicBarrier barrier = new CyclicBarrier(2);
            try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
                Future<ResultCode> fa = pool.submit(() -> {
                    awaitQuiet(barrier);
                    return svcA.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                            draftId, "APPROVED", "A胜者臂", "t5-trace", "ra").code();
                });
                Future<ResultCode> fb = pool.submit(() -> {
                    awaitQuiet(barrier);
                    return svcB.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_B,
                            draftId, "REJECTED", "B抢审臂", "t5-trace", "rb").code();
                });
                ResultCode ca = fa.get();
                ResultCode cb = fb.get();

                long won = drafts.casWinCount() - before;
                String finalStatus = ApprovalTestKit.draftStatusInDb(draftId);
                long effectiveRows = ApprovalTestKit.approvalRows(ApprovalTestKit.FIXTURE_TENANT, draftId)
                        .stream().filter(r -> Boolean.TRUE.equals(r.getEffective())).count();
                long allRows = ApprovalTestKit.approvalRowCount(ApprovalTestKit.FIXTURE_TENANT, draftId);
                long pending = ApprovalTestKit.countPendingFixtures();

                ObjectNode evidence = rounds.addObject();
                evidence.put("round", round);
                evidence.put("draftId", draftId);
                evidence.put("codeA", ca.name());
                evidence.put("codeB", cb.name());
                evidence.put("casWinDelta", won);
                evidence.put("approvalRows", allRows);
                evidence.put("effectiveRows", effectiveRows);
                evidence.put("finalStatus", finalStatus);
                evidence.put("pendingLeft", pending);

                assertThat(won).as("第 %d 轮 CAS 恰一胜（affected 1↔0 分界）", round).isEqualTo(1);
                assertThat(effectiveRows).as("第 %d 轮 effective=true 审批行恒 1", round).isEqualTo(1);
                assertThat(finalStatus).as("第 %d 轮终态唯一", round)
                        .isIn("APPROVED", "REJECTED");
                assertThat(allRows).as("两键不同→2 行（败者留痕，不静默丢弃）", round).isEqualTo(2);
                assertThat(pending).as("本轮草稿不得残留 PENDING", round).isZero();
                // 败者必落在 4095（重放码 201 只能来自同键，双人双键不可能互撞）
                List<ResultCode> codes = List.of(ca, cb);
                assertThat(codes).as("恰一 SUCCESS 一 ALREADY_DECIDED：%s", codes)
                        .containsExactlyInAnyOrder(ResultCode.SUCCESS, ResultCode.APPROVAL_ALREADY_DECIDED);
            }
        }
        ObjectNode root = PRETTY.createObjectNode();
        root.put("generatedAtUtc", Instant.now().toString());
        root.put("mechanism", "two distinct ADMIN users racing on one fresh draft per round; "
                + "CAS via UPDATE ... WHERE status='PENDING_APPROVAL' affected-rows");
        root.set("rounds", rounds);
        byte[] json = (PRETTY.writeValueAsString(root) + "\n").getBytes(StandardCharsets.UTF_8);
        ApprovalTestKit.evidenceBytes("concurrency/cas-race-evidence.json", json);
    }

    @Test
    @DisplayName("T5-2 败者不覆盖胜者：败者臂之后胜者终态逐字保持（库面对账）")
    void loserNeverOverwritesWinner() {
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
        var win = service().approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                draftId, "APPROVED", "首判", "t5b-trace", "w");
        assertThat(win.code()).isEqualTo(ResultCode.SUCCESS);
        var lose = service().approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_B,
                draftId, "REJECTED", "抢审失败者", "t5b-trace", "l");
        assertThat(lose.code()).isEqualTo(ResultCode.APPROVAL_ALREADY_DECIDED);
        assertThat(ApprovalTestKit.draftStatusInDb(draftId))
                .as("败者 4095 后库内态必须仍是胜者写的 APPROVED").isEqualTo("APPROVED");
    }

    private static TicketApprovalService service() {
        return ApprovalTestKit.service(ApprovalTestKit.draftRepo(),
                ApprovalTestKit.approvalRepo(),
                ApprovalTestKit.ledgerAt(tmp.resolve("t5-ledger-" + System.nanoTime() + ".jsonl")),
                Clock.fixed(ApprovalTestKit.BASE, ZoneOffset.UTC), ApprovalTestKit.TTL);
    }

    private static void awaitQuiet(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (Exception e) {
            throw new IllegalStateException("并发起跑失败", e);
        }
    }

    static Map<String, String> unused() {
        return Map.of();
    }
}
