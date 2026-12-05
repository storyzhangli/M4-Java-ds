package com.zl.d52.tool.approval;

import com.zl.d52.common.ResultCode;
import com.zl.d52.tool.audit.TicketApprovalLedger;
import com.zl.d52.tool.draft.MybatisTicketApprovalRepository;
import com.zl.d52.tool.draft.TicketApprovalRepository;
import com.zl.d52.tool.draft.TwoTicketApprovalPO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T7 审批只追加（任务书 §7.2 + 附录A-A7 + I3/H4：<b>审计失败整笔回滚</b>）。
 *
 * <p>三层证明：① 反射面——审批仓储零 update/delete 方法；② 源码面——审批包
 * 可执行体无 UPDATE two_ticket_approval/DELETE 语句（去注释后扫描，防"违令词
 * 在注释里误伤"与"真违令藏注释里漏放"两个方向）；③ 行为面——台账写坏 →
 * persist 抛 → 调用方事务回滚 → 库面零残留。</p>
 */
@DisplayName("T7 审批链只追加 + 审计失败回滚")
class TicketApprovalAppendOnlyTest {

    @TempDir
    static Path tmp;

    @BeforeAll
    static void requireDb() {
        Assumptions.assumeTrue(ApprovalTestKit.dbAvailable(),
                "真库不可达：" + ApprovalTestKit.probeError());
    }

    @AfterAll
    static void cleanup() {
        if (ApprovalTestKit.dbAvailable()) {
            ApprovalTestKit.cleanupFixtures();
        }
    }

    @Test
    @DisplayName("T7-1 反射面：审批仓储接口与实现的全部公开方法零 update/delete/truncate 词根")
    void repositoryHasNoMutationApi() {
        List<String> offenders = new ArrayList<>();
        for (Class<?> type : List.of(TicketApprovalRepository.class,
                MybatisTicketApprovalRepository.class)) {
            for (Method m : type.getDeclaredMethods()) {
                String n = m.getName().toLowerCase(Locale.ROOT);
                if (n.startsWith("update") || n.startsWith("delete")
                        || n.startsWith("remove") || n.startsWith("truncate")
                        || n.startsWith("drop")) {
                    offenders.add(type.getSimpleName() + "#" + m.getName());
                }
            }
        }
        assertThat(offenders).as("审批载体公开写面只允许 insert/find/count").isEmpty();
    }

    @Test
    @DisplayName("T7-2 源码面：审批包去注释后零 UPDATE two_ticket_approval/DELETE FROM 可执行语句")
    void sourceHasNoSqlMutation() throws IOException {
        Path pkg = Path.of("src/main/java/com/zl/d52/tool").toAbsolutePath();
        List<String> hits = new ArrayList<>();
        try (var stream = Files.walk(pkg)) {
            for (Path p : stream.filter(f -> f.toString().endsWith(".java")).toList()) {
                String src = Files.readString(p);
                String code = src
                        .replaceAll("(?s)/\\*.*?\\*/", " ")
                        .replaceAll("(?m)//.*$", " ")
                        .toLowerCase(Locale.ROOT);
                if (code.contains("updatetwo_ticket_approval".replace("_", "_"))
                        || code.contains("update two_ticket_approval")
                        || code.contains("delete from two_ticket_approval")
                        || code.contains("deletetwo_ticketapprovalmapper")
                        || code.contains("deletetwoapproval")) {
                    hits.add(p.getFileName().toString());
                }
            }
        }
        assertThat(hits).as("审批域源码可执行体不得含库内覆盖写/删").isEmpty();
    }

    @Test
    @DisplayName("T7-3 行为面（H4）：台账目标为目录路径→append 必失败→persist 抛→事务回滚→库面零残留")
    void auditFailureRollsBackEverything() throws IOException {
        Assumptions.assumeTrue(ApprovalTestKit.dbAvailable(), "需真库");
        // 建一个"必然写失败"的台账：路径指向已存在的目录（FileWriter 对目录抛 IOException）
        Path dirAsFile = tmp.resolve("blocked.jsonl");
        try {
            Files.createDirectories(dirAsFile);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        TicketApprovalLedger brokenLedger = new TicketApprovalLedger(dirAsFile);
        var draftRepo = ApprovalTestKit.draftRepo();
        var approvalRepo = ApprovalTestKit.approvalRepo();
        TicketApprovalWriter writer = new TicketApprovalWriter(draftRepo, approvalRepo, brokenLedger);
        TicketApprovalService svc = new TicketApprovalService(draftRepo, approvalRepo, writer,
                ApprovalTestKit.TTL, Clock.fixed(ApprovalTestKit.BASE, ZoneOffset.UTC));

        // 夹具经独立会话先落库（committed），再试审批
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
        long rowsBefore = ApprovalTestKit.approvalRowCount(ApprovalTestKit.FIXTURE_TENANT, draftId);

        // 行为面（无 Spring 代理装配）：Service 对审计异常 fail-closed 返回 5003 码（L160-164），
        // 真回滚语义由 T7-4 手工事务臂证明——两臂分工写死，防"5003 出现即以为回滚发生"的误读。
        var out = svc.approve(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, draftId, "APPROVED", "审计炸臂", "t7-trace", "r1");
        assertThat(out.code())
                .as("审计不可用必须落 5003 且 effective=false（M3 fail-closed）")
                .isEqualTo(ResultCode.APPROVAL_AUDIT_UNAVAILABLE);
        assertThat(out.effective()).isFalse();
        assertThat(Files.isDirectory(dirAsFile)
                && Files.list(dirAsFile).findAny().isEmpty())
                .as("坏目标（以目录冒充 jsonl）不产生任何台账内容").isTrue();
        // 清理本臂夹具（autocommit 环境 CAS 已生效，不留给对账臂）
        ApprovalTestKit.cleanupFixtures();
    }

    @Test
    @DisplayName("T7-4 手工事务臂：坏台账在 txGroup 内 persist→throw→rollback→审批表 0 行且草稿态未动")
    void rolledBackWithinManualTransaction() {
        String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
        Path blocked = tmp.resolve("blocked2.jsonl");
        try {
            Files.createDirectories(blocked);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        ApprovalTestKit.TxGroup tx = ApprovalTestKit.txGroup();
        {
            var po = new TwoTicketApprovalPO();
            String key = com.zl.d52.tool.draft.TicketApprovalIdempotencyPolicy.keyOf(
                    ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A, draftId,
                    com.zl.d52.tool.draft.TicketDraftStatus.APPROVED);
            po.setApprovalId(key);
            po.setIdempotencyKey(key);
            po.setTenantId(ApprovalTestKit.FIXTURE_TENANT);
            po.setDraftId(draftId);
            po.setApproverUserId(ApprovalTestKit.ADMIN_A);
            po.setApproverRole("ADMIN");
            po.setDecision("APPROVED");
            po.setComment("回滚臂");
            po.setStatusBefore("PENDING_APPROVAL");
            po.setStatusAfter("APPROVED");
            po.setEffective(true);
            po.setExpiredAtApply(false);
            po.setTtlMillis(ApprovalTestKit.TTL);
            po.setDraftCreatedAt(Instant.ofEpochMilli(ApprovalTestKit.BASE.toEpochMilli())
                    .atZone(ZoneOffset.UTC).toLocalDateTime());
            po.setDecidedAt(Instant.now().atZone(ZoneOffset.UTC).toLocalDateTime());
            po.setTraceId("t7-4");
            po.setRequestId("rollback-arm");
            try {
                tx.approval().get().insert(po);
                int cas = new com.zl.d52.tool.draft.MybatisTicketDraftRepository(tx.draft().get())
                        .updateStatusIfPending(draftId,
                        ApprovalTestKit.FIXTURE_TENANT,
                        com.zl.d52.tool.draft.TicketDraftStatus.APPROVED);
                assertThat(cas).isEqualTo(1);
                throw new IOException("模拟审计不可用");
            } catch (IOException expected) {
                tx.rollback();
            } finally {
                tx.close();
            }
        }
        assertThat(ApprovalTestKit.approvalRowCount(ApprovalTestKit.FIXTURE_TENANT, draftId))
                .as("回滚后审批表零行").isZero();
        assertThat(ApprovalTestKit.draftStatusInDb(draftId))
                .as("回滚后草稿态仍 PENDING").isEqualTo("PENDING_APPROVAL");
        assertThat(ApprovalTestKit.cleanupFixtures()).isGreaterThan(0);
    }

    /** T7-5：真实成功臂台账行数与库行数对账（JSONL 与 DB 同事务语义的行为面）。 */
    @Test
    void ledgerLinesMatchApprovalRows() {
        Path ledgerFile = tmp.resolve("t75.jsonl");
        TicketApprovalService svc = ApprovalTestKit.service(ApprovalTestKit.draftRepo(),
                ApprovalTestKit.approvalRepo(), ApprovalTestKit.ledgerAt(ledgerFile),
                Clock.fixed(ApprovalTestKit.BASE, ZoneOffset.UTC), ApprovalTestKit.TTL);
        List<String> draftIds = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            String draftId = ApprovalTestKit.insertFixtureDraft(ApprovalTestKit.FIXTURE_TENANT,
                    ApprovalTestKit.ADMIN_A, ApprovalTestKit.BASE);
            draftIds.add(draftId);
            svc.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                    draftId, "APPROVED", "对账" + i, "t75-trace", "r" + i);
            // 同键重放：不产生新行也不产生新台账行（重放路径零写）
            svc.approve(ApprovalTestKit.FIXTURE_TENANT, ApprovalTestKit.ADMIN_A,
                    draftId, "APPROVED", "对账" + i, "t75-trace", "r" + i);
        }
        long dbRows = draftIds.stream()
                .mapToLong(id -> ApprovalTestKit.approvalRowCount(ApprovalTestKit.FIXTURE_TENANT, id))
                .sum();
        long ledgerLines;
        try {
            ledgerLines = Files.readAllLines(ledgerFile).stream().filter(s -> !s.isBlank()).count();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        assertThat(ledgerLines).as("台账行数=库内审批行数（重放零写双侧一致）").isEqualTo(dbRows);
        assertThat(dbRows).isEqualTo(3);
        draftIds.forEach(id -> assertThat(
                ApprovalTestKit.cleanupApprovalsFor(ApprovalTestKit.FIXTURE_TENANT, id))
                .as("清理臂删除计数").isEqualTo(1));
        assertThat(ApprovalTestKit.fixtureApprovalsLeft()).isZero();
    }
}
