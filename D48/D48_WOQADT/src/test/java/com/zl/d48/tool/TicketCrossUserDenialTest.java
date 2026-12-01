package com.zl.d48.tool;

import com.zl.d48.equipment.model.EquipmentTicketCandidate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 归属轴（T-P14，D-04/D-05）：get_ticket_detail 的跨身份拒绝必须①落 DENIED_SCOPE
 * （非 ROLE、非 UPSTREAM）②与不存在同数据面③本人对照必须放行（防"恒拒"假绿——
 * D47 教训：安全断言若无对照臂，恒拒绝测试与恒通过实现都能骗过单侧断言）。
 */
class TicketCrossUserDenialTest {

    @TempDir
    Path tmp;

    @AfterEach
    void tearDown() {
        TicketTestKit.signOut();
    }

    @Test
    @DisplayName("CU-1 A 派生的合法 ref，B 回读 → DENIED_SCOPE（default 映射，H3 名单未扩）")
    void crossUserRefDeniedScope() {
        // A（ADMIN）真实派生一条候选并拿到 ref
        TicketTestKit.signInAs("d48u-A", "ADMIN");
        TicketTestKit.Harness ha = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES));
        ToolExecutionResult qa = ha.query(Map.of("deviceIdentifier", "CNC-A7"));
        assertThat(qa.status()).isEqualTo(ToolStatus.OK);
        // items 元素为 TicketView record（service 原样透传），经 JSON 化取键，禁强转 Map
        String refA = new com.fasterxml.jackson.databind.ObjectMapper()
                .valueToTree(qa.items().get(0)).path("ticketId").asText();
        assertThat(refA).matches("^CAND-[0-9a-f]{12}$");

        // B 用 A 的 ref 回读 → 归属轴拒
        TicketTestKit.signInAs("d48u-B", "ADMIN");
        TicketTestKit.Harness hb = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES));
        ToolExecutionResult rb = hb.detail(Map.of("ticketRef", refA));

        assertThat(rb.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(rb.reasonCode()).as("跨 owner 落 SCOPE 非 ROLE/UPSTREAM（D-04）")
                .isEqualTo(ToolReasonCode.TOOL_DENIED_SCOPE);
        assertThat(rb.items()).isEmpty();
        assertThat(rb.totalCount()).isZero();
    }

    @Test
    @DisplayName("CU-2 对照臂：B 自己的 namespace 派生候选 → 本人回读 OK（防恒拒假绿）")
    void ownerThemselvesAllowed() {
        TicketTestKit.signInAs("d48u-B", "ADMIN");
        EquipmentTicketCandidate mine = TicketTestKit.syntheticCandidate(7);
        TicketTestKit.Harness hb = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(List.of()),
                TicketTestKit.providerOf(null),
                List.of(mine));
        String refB = TicketTestKit.refFor("d48u-B", mine);

        ToolExecutionResult rb = hb.detail(Map.of("ticketRef", refB));

        assertThat(rb.status()).isEqualTo(ToolStatus.OK);
        assertThat(rb.items()).hasSize(1);
        assertThat(new com.fasterxml.jackson.databind.ObjectMapper()
                .valueToTree(rb.items().get(0)).path("ticketRef").asText()).isEqualTo(refB);
    }

    @Test
    @DisplayName("CU-3 同一 foreign ref：拒绝响应与'本人不存在该 ref'响应数据面全等（不泄露存在性）")
    void denialIndistinguishableFromAbsent() {
        TicketTestKit.signInAs("d48u-A", "ADMIN");
        TicketTestKit.Harness ha = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES));

        // A 查他人 namespace 的合法形态 ref → DENIED
        String foreign = TicketTestKit.foreignRefLike("d48u-ghost");
        ToolExecutionResult denied = ha.detail(Map.of("ticketRef", foreign));

        // A 查自己 namespace 但内容哈希无候选 → EMPTY
        String ownAbsent = "CAND-" + com.zl.d48.tool.adapter.SessionDerivedTicketAdapter
                .ownerTag("d48u-A") + "deadbeef";
        ToolExecutionResult absent = ha.detail(Map.of("ticketRef", ownAbsent));

        assertThat(denied.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(absent.status()).isEqualTo(ToolStatus.EMPTY);
        // 数据面同型：调用方仅凭 items/totalCount 不可区分"被拒"与"没有"
        assertThat(denied.items()).isEqualTo(absent.items());
        assertThat(denied.totalCount()).isEqualTo(absent.totalCount());
        assertThat(denied.auditEntry().resultCount())
                .isEqualTo(absent.auditEntry().resultCount());
    }

    @Test
    @DisplayName("CU-4 LEAK 三面扫描：跨主调用后响应体/台账行零出现他人 userId 与消息原文")
    void noLeakAcrossThreeSurfaces() throws Exception {
        TicketTestKit.signInAs("d48u-A", "ADMIN");
        TicketTestKit.Harness ha = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES));

        String foreign = TicketTestKit.foreignRefLike("d48u-VICTIM-9527");
        ToolExecutionResult denied = ha.detail(Map.of("ticketRef", foreign));

        String responseJson = new com.fasterxml.jackson.databind.ObjectMapper()
                .writeValueAsString(java.util.Map.of(
                        "items", denied.items(), "total", denied.totalCount()));
        String ledger = String.join("\n", ha.ledgerLines());
        // 三面扫描：响应体与台账行均不得出现他人 userId / 消息原文（actor 列除外——
        // 台账 actorUserId=调用者本人属审计要求，非泄露）
        for (String surface : List.of(responseJson, ledger,
                String.valueOf(denied.auditEntry().toString()))) {
            assertThat(surface)
                    .doesNotContain("d48u-VICTIM-9527")
                    .doesNotContain("主轴持续过热");
        }
        assertThat(ledger).contains("d48u-A"); // 正向：调用者审计归属必须留痕
    }
}
