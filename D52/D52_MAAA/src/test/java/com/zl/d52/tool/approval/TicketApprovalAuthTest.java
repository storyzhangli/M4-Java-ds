package com.zl.d52.tool.approval;

import com.zl.d52.access.AccessGuard;
import com.zl.d52.access.AccessPolicyService;
import com.zl.d52.common.Result;
import com.zl.d52.common.ResultCode;
import com.zl.d52.tool.audit.TicketApprovalLedger;
import com.zl.d52.tool.draft.TicketApprovalRepository;
import com.zl.d52.tool.draft.TicketDraftRepository;
import com.zl.d52.tool.draft.TicketDraftStatus;
import com.zl.d52.tool.draft.TwoTicketApprovalPO;
import com.zl.d52.tool.draft.TwoTicketDraftPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T3 鉴权面（任务书 §9.1，I2；需求①「审批入口由经过认证的用户触发」）。
 *
 * <p>本族<b>不需要真库</b>：鉴权必须发生在任何业务读之前（门禁顺序本身即断言对象），
 * 空仓储 stub 把「不该触达」的方法设为抛违令——被拒路径测试绿即结构性证明
 * 「4031 前零数据接触」；ADMIN 臂走到 4042 证明两码不互洗。</p>
 */
@DisplayName("T3 鉴权面：认证前置于业务 + 自报身份零参与")
class TicketApprovalAuthTest {

    private static final String DRAFT = "DR-0123456789abcdef0123456789abcdef";

    @TempDir
    Path tmp;

    @AfterEach
    void signOut() {
        ApprovalTestKit.signOut();
    }

    /** 空草稿仓储 stub：读恒 null；写面违令方法抛（证明被拒路径没碰数据层）。 */
    private static final class EmptyDraftRepo implements TicketDraftRepository {
        @Override
        public TwoTicketDraftPO findByKey(String idempotencyKey) {
            return null;
        }

        @Override
        public com.zl.d52.tool.draft.TicketDraftDecision insertReturningExisting(TwoTicketDraftPO po) {
            throw new UnsupportedOperationException("T3 不需要写草稿");
        }

        @Override
        public long countByKey(String idempotencyKey) {
            return 0;
        }

        @Override
        public int updateStatusIfPending(String draftId, String tenantId, TicketDraftStatus target) {
            throw new UnsupportedOperationException("鉴权被拒时绝不该走到 CAS");
        }
    }

    private static final class EmptyApprovalRepo implements TicketApprovalRepository {
        @Override
        public int insert(TwoTicketApprovalPO po) {
            throw new UnsupportedOperationException("鉴权被拒时绝不该走到审批落行");
        }

        @Override
        public TwoTicketApprovalPO findByKey(String idempotencyKey) {
            return null;
        }

        @Override
        public long countByKey(String idempotencyKey) {
            return 0;
        }

        @Override
        public List<TwoTicketApprovalPO> findByDraftId(String tenantId, String draftId) {
            return List.of();
        }

        @Override
        public TwoTicketApprovalPO findLatestEffectiveByDraft(String tenantId, String draftId) {
            return null;
        }
    }

    private TicketApprovalController controller(AccessGuard guardOrNull, EmptyDraftRepo drafts) {
        TicketApprovalLedger ledger = new TicketApprovalLedger(tmp.resolve("t3.jsonl"));
        TicketApprovalWriter writer = new TicketApprovalWriter(drafts, new EmptyApprovalRepo(), ledger);
        TicketApprovalService service = new TicketApprovalService(drafts, new EmptyApprovalRepo(),
                writer, ApprovalTestKit.TTL, Clock.fixed(ApprovalTestKit.BASE, ZoneOffset.UTC));
        return new TicketApprovalController(service, ApprovalTestKit.providerOf(guardOrNull));
    }

    private static Map<String, Object> body(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    @DisplayName("T3-1 AccessGuard 未装配（access 关闭态）→ 4031 fail-closed（M-A：不照搬前代开发放行）")
    void missingGuardFailsClosed() {
        Result<Map<String, Object>> out = controller(null, new EmptyDraftRepo())
                .approve(DRAFT, body("decision", "APPROVED"));
        assertThat(out.getCode()).isEqualTo(ResultCode.APPROVAL_FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("T3-2 无身份（holder 空）→ 4031；stub 写面抛违令而测试未绿转红=业务层零触达")
    void anonymousRejectedBeforeBusiness() {
        ApprovalTestKit.signOut();
        Result<Map<String, Object>> out = controller(ApprovalTestKit.realGuard(), new EmptyDraftRepo())
                .approve(DRAFT, body("decision", "APPROVED"));
        assertThat(out.getCode()).isEqualTo(ResultCode.APPROVAL_FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("T3-3 USER 角色（非 ADMIN）→ 4031，门禁在任何业务读之前")
    void userRoleRejected() {
        ApprovalTestKit.signIn(ApprovalTestKit.user(ApprovalTestKit.USER_U));
        Result<Map<String, Object>> out = controller(ApprovalTestKit.realGuard(), new EmptyDraftRepo())
                .approve(DRAFT, body("decision", "APPROVED"));
        assertThat(out.getCode()).isEqualTo(ResultCode.APPROVAL_FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("T3-4 ADMIN 通过门禁进入业务层：得到数据层答案 4042 而非 4031（两码不互洗）")
    void adminPassesGateIntoBusiness() {
        ApprovalTestKit.signIn(ApprovalTestKit.admin(ApprovalTestKit.ADMIN_A));
        Result<Map<String, Object>> out = controller(ApprovalTestKit.realGuard(), new EmptyDraftRepo())
                .approve(DRAFT, body("decision", "APPROVED"));
        assertThat(out.getCode()).isEqualTo(ResultCode.APPROVAL_DRAFT_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("T3-5 USER 真身份 + body 自报 role/approverUserId → 仍 4031（判定取 AuthContext）")
    void selfReportedRoleHasZeroParticipation() {
        ApprovalTestKit.signIn(ApprovalTestKit.user(ApprovalTestKit.USER_U));
        Result<Map<String, Object>> out = controller(ApprovalTestKit.realGuard(), new EmptyDraftRepo())
                .approve(DRAFT, body("decision", "APPROVED", "role", "ADMIN",
                        "approverUserId", ApprovalTestKit.ADMIN_A));
        assertThat(out.getCode()).isEqualTo(ResultCode.APPROVAL_FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("T3-6 ADMIN 真身份 + 自报身份键：身份键在场仍 4031（I2 拒绝面前置于 decision 校验）")
    void identityKeyRejectedEvenForAdmin() {
        ApprovalTestKit.signIn(ApprovalTestKit.admin(ApprovalTestKit.ADMIN_A));
        Result<Map<String, Object>> out = controller(ApprovalTestKit.realGuard(), new EmptyDraftRepo())
                .approve(DRAFT, body("decision", "APPROVED", "tenantId", ApprovalTestKit.OTHER_TENANT));
        assertThat(out.getCode()).isEqualTo(ResultCode.APPROVAL_FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("T3-7 未知键（非身份类）→ 4003；与 4031 分级（§6.2 表第 8 行 vs 第 4 行）")
    void unknownKeyIsArgsInvalidNotForbidden() {
        ApprovalTestKit.signIn(ApprovalTestKit.admin(ApprovalTestKit.ADMIN_A));
        Result<Map<String, Object>> out = controller(ApprovalTestKit.realGuard(), new EmptyDraftRepo())
                .approve(DRAFT, body("decision", "APPROVED", "someRandomField", 1));
        assertThat(out.getCode()).isEqualTo(ResultCode.APPROVAL_ARGS_INVALID.getCode());
    }

    @Test
    @DisplayName("T3-8 GET 两端点同门禁：无身份视图/审批链同样 4031（读面不开例外）")
    void readEndpointsSameGate() {
        ApprovalTestKit.signOut();
        TicketApprovalController controller = controller(ApprovalTestKit.realGuard(),
                new EmptyDraftRepo());
        assertThat(controller.view(DRAFT).getCode())
                .isEqualTo(ResultCode.APPROVAL_FORBIDDEN.getCode());
        assertThat(controller.trail(DRAFT).getCode())
                .isEqualTo(ResultCode.APPROVAL_FORBIDDEN.getCode());
    }

    /** 观测辅助：基准时点（时钟注入臂共用，避免魔法值漂移）。 */
    static Instant base() {
        return ApprovalTestKit.BASE;
    }

    /** 防「AccessPolicyService 装配形态漂移」：guard 真件即由它构建。 */
    static AccessGuard freshGuard() {
        return new AccessGuard(new AccessPolicyService());
    }
}
