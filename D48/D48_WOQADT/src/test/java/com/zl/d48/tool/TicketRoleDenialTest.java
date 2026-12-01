package com.zl.d48.tool;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 角色轴（T-P15，D-05）：query_ticket 的 requireAdmin 硬编码门（H3 禁改）必须
 * ①先于数据端口（denial 时端口计数=0，可证序）②拒绝码落 DENIED_ROLE（非 SCOPE）
 * ③ADMIN 对照臂放行——三件事缺一即 G-3 不过。
 */
class TicketRoleDenialTest {

    @TempDir
    Path tmp;

    @AfterEach
    void tearDown() {
        TicketTestKit.signOut();
    }

    @Test
    @DisplayName("RD-1 USER 调 query_ticket → DENIED_ROLE 且数据端口零调用（角色先于数据）")
    void userDeniedRoleWithZeroPortCalls() throws Exception {
        TicketTestKit.signInAs("d48u-user01", "USER");
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES));

        ToolExecutionResult r = h.query(Map.of("deviceIdentifier", "CNC-A7"));

        assertThat(r.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_DENIED_ROLE);
        assertThat(h.queryCalls()).as("requireAdmin 先于端口——拒绝时数据面未被触碰")
                .hasValue(0);
        // 台账留痕完整：一行、权限判定列拒绝、零结果
        assertThat(h.ledgerLines()).hasSize(1);
        assertThat(h.ledgerLines().get(0))
                .contains("TOOL_DENIED_ROLE")
                .contains("\"resultCount\":0");
    }

    @Test
    @DisplayName("RD-2 ADMIN 对照臂：同参放行（防恒拒假绿），走真实派生链")
    void adminPassesSameArgs() {
        TicketTestKit.signInAs("d48u-admin01", "ADMIN");
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES));

        ToolExecutionResult r = h.query(Map.of("deviceIdentifier", "CNC-A7"));

        assertThat(r.status()).isNotEqualTo(ToolStatus.DENIED);
        assertThat(r.status()).isEqualTo(ToolStatus.OK); // 可派生语料 → 真实候选
        assertThat(h.queryCalls()).hasValue(1); // 数据门此时才生效
    }

    @Test
    @DisplayName("RD-3 无身份上下文 → DENIED_CONTEXT，角色门与数据门均未触达")
    void missingContextDeniedFirst() {
        TicketTestKit.signOut(); // 显式无身份
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES));

        ToolExecutionResult r = h.query(Map.of("deviceIdentifier", "CNC-A7"));

        assertThat(r.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_DENIED_CONTEXT);
        assertThat(h.queryCalls()).hasValue(0);
        assertThat(h.detailCalls()).hasValue(0);
    }

    @Test
    @DisplayName("RD-4 详情面无 admin 门（D-05 裁决）：USER 本人候选可回读，跨主仍 SCOPE")
    void detailHasNoRoleGateButKeepsOwnership() {
        TicketTestKit.signInAs("d48u-user02", "USER");
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(java.util.List.of()));

        // 本人 namespace 合法 ref（override 无候选 → EMPTY 非 ROLE：证明无角色门）
        String ownAbsent = "CAND-" + com.zl.d48.tool.adapter.SessionDerivedTicketAdapter
                .ownerTag("d48u-user02") + "0000abcd";
        ToolExecutionResult r = h.detail(Map.of("ticketRef", ownAbsent));

        assertThat(r.reasonCode()).isNotEqualTo(ToolReasonCode.TOOL_DENIED_ROLE);
        assertThat(r.status()).isEqualTo(ToolStatus.EMPTY);
        // 跨主 ref 对 USER 同样走归属轴（SCOPE）而非角色轴
        ToolExecutionResult foreign = h.detail(
                Map.of("ticketRef", TicketTestKit.foreignRefLike("d48u-someone-else")));
        assertThat(foreign.reasonCode()).isEqualTo(ToolReasonCode.TOOL_DENIED_SCOPE);
    }

    @Test
    @DisplayName("RD-5 干跑（dryRun）不落执行：query_ticket USER 干跑仍先过角色门")
    void dryRunStillRoleCheckedFirst() {
        TicketTestKit.signInAs("d48u-user03", "USER");
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES));

        ToolExecutionResult r = h.service().invoke(new ToolInvocationRequest(
                "query_ticket", "v5", Map.of("deviceIdentifier", "CNC-A7"), true));

        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_DENIED_ROLE);
        assertThat(h.queryCalls()).hasValue(0);
    }
}
