package com.zl.d48.tool;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static com.zl.d48.tool.TicketTestKit.DERIVABLE_MESSAGES;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 数据缺席面（T-P13 前置三态）：无消息 / 无派生线索 / 历史不可达 必须分码，
 * 且拒绝态与缺席态数据面同型（KP3/KP4，D47 假夹具教训的 D48 制度化）。
 */
class TicketNotFoundTest {

    @TempDir
    Path tmp;

    @AfterEach
    void tearDown() {
        TicketTestKit.signOut();
    }

    @Test
    @DisplayName("NF-1 会话无用户消息 → TOOL_EMPTY（诚实缺席，端口已执行）")
    void emptySessionYieldsEmpty() {
        TicketTestKit.signInAs("d48u-nf1", "ADMIN");
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(List.of()));

        ToolExecutionResult r = h.query(Map.of("faultCode", "E-102"));

        assertThat(r.status()).isEqualTo(ToolStatus.EMPTY);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_EMPTY);
        assertThat(r.items()).isEmpty();
        assertThat(r.totalCount()).isZero();
        assertThat(h.queryCalls()).hasValue(1); // 数据门已放行，缺席来自数据而非门
    }

    @Test
    @DisplayName("NF-2 消息无设备线索（不可派生语料）→ TOOL_EMPTY，禁造零候选行")
    void noClueYieldsEmpty() {
        TicketTestKit.signInAs("d48u-nf2", "ADMIN");
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(List.of("今天天气不错，帮我排个生产计划。")));

        ToolExecutionResult r = h.query(Map.of("deviceIdentifier", "CNC-A7"));

        assertThat(r.status()).isEqualTo(ToolStatus.EMPTY);
        assertThat(r.items()).isEmpty();
        assertThat(h.queryCalls()).hasValue(1);
    }

    @Test
    @DisplayName("NF-3 历史层不可达 → UNSUPPORTED/TOOL_DATA_UNAVAILABLE（KP4：禁吞成 EMPTY）")
    void unavailableIsNotEmpty() {
        TicketTestKit.signInAs("d48u-nf3", "ADMIN");
        TicketTestKit.Harness h = TicketTestKit.harness(tmp, TicketTestKit.readerUnavailable());

        ToolExecutionResult r = h.query(Map.of("deviceIdentifier", "CNC-A7"));

        assertThat(r.status()).isEqualTo(ToolStatus.UNSUPPORTED);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_DATA_UNAVAILABLE);
        assertThat(r.reasonCode()).isNotEqualTo(ToolReasonCode.TOOL_EMPTY);
        assertThat(r.items()).isEmpty(); // 数据面与缺席同型（不泄露探测面）
    }

    @Test
    @DisplayName("NF-4 IO 故障 → UPSTREAM_ERROR，禁降级 OK/EMPTY（T-P10 同族）")
    void ioFailureYieldsUpstream() {
        TicketTestKit.signInAs("d48u-nf4", "ADMIN");
        TicketTestKit.Harness h = TicketTestKit.harness(tmp, TicketTestKit.readerIo());

        ToolExecutionResult r = h.query(Map.of("deviceIdentifier", "CNC-A7"));

        assertThat(r.status()).isEqualTo(ToolStatus.ERROR);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_UPSTREAM_ERROR);
    }

    @Test
    @DisplayName("NF-5 EMPTY 与 DENIED 两态数据面同型（items/totalCount/resultCount 三字段相等，KP3）")
    void emptyAndDeniedSameDataShape() {
        TicketTestKit.signInAs("d48u-nf5", "ADMIN");
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(DERIVABLE_MESSAGES));

        ToolExecutionResult empty = h.query(Map.of("deviceIdentifier", "NO-SUCH-DEV"));
        // 合法形态、他人 namespace 的 ref（ownerTag=sha4 属 d48u-other-actor）→ DENIED_SCOPE
        String foreignRef = TicketTestKit.foreignRefLike("d48u-other-actor");
        ToolExecutionResult denied = h.detail(Map.of("ticketRef", foreignRef));

        assertThat(denied.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(denied.reasonCode()).isEqualTo(ToolReasonCode.TOOL_DENIED_SCOPE);
        assertThat(denied.items()).isEqualTo(empty.items());
        assertThat(denied.totalCount()).isEqualTo(empty.totalCount());
        assertThat(denied.auditEntry().resultCount()).isEqualTo(empty.auditEntry().resultCount());
    }
}
