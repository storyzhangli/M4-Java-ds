package com.zl.d48.tool;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * G1 参数前移面（T-P16，H2/H8）：非法入参必须在 service 校验层拒绝——
 * <b>每一例都断言端口调用计数=0</b>，杜绝"校验形同虚设，端口裸奔"。
 */
class IllegalTicketRefTest {

    @TempDir
    Path tmp;

    @AfterEach
    void tearDown() {
        TicketTestKit.signOut();
    }

    private TicketTestKit.Harness signedInHarness() {
        TicketTestKit.signInAs("d48u-illegal", "ADMIN");
        return TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES));
    }

    private void assertRejectedBeforePort(TicketTestKit.Harness h, ToolExecutionResult r) {
        assertThat(r.status()).isEqualTo(ToolStatus.ARGS_INVALID);
        assertThat(h.detailCalls()).as("非法参数不得触达详情端口").hasValue(0);
        assertThat(h.queryCalls()).as("非法参数不得触达查询端口").hasValue(0);
    }

    @Test
    @DisplayName("IR-1 业务工单号形态 TK-20261201-001 冒充派生 ref → pattern 拒（H2）")
    void businessTicketNumberRejected() {
        TicketTestKit.Harness h = signedInHarness();
        assertRejectedBeforePort(h, h.detail(Map.of("ticketRef", "TK-20261201-001")));
    }

    @Test
    @DisplayName("IR-2 大写十六进制 CAND-ABCD12345678 → pattern 拒（小写锁）")
    void uppercaseHexRejected() {
        TicketTestKit.Harness h = signedInHarness();
        assertRejectedBeforePort(h, h.detail(Map.of("ticketRef", "CAND-ABCD12345678")));
    }

    @Test
    @DisplayName("IR-3 过短 CAND-abc123（12 位不足）→ 拒")
    void tooShortRejected() {
        TicketTestKit.Harness h = signedInHarness();
        assertRejectedBeforePort(h, h.detail(Map.of("ticketRef", "CAND-abc123")));
    }

    @Test
    @DisplayName("IR-4 非十六进制 CAND-zzzzzzzzzzzz → 拒")
    void nonHexRejected() {
        TicketTestKit.Harness h = signedInHarness();
        assertRejectedBeforePort(h, h.detail(Map.of("ticketRef", "CAND-zzzzzzzzzzzz")));
    }

    @Test
    @DisplayName("IR-5 ticketRef 缺失 → required 违反，拒")
    void missingRefRejected() {
        TicketTestKit.Harness h = signedInHarness();
        assertRejectedBeforePort(h, h.detail(Map.of()));
    }

    @Test
    @DisplayName("IR-6 ticketRef 空串 → pattern 拒，禁空值走查询分支")
    void emptyRefRejected() {
        TicketTestKit.Harness h = signedInHarness();
        assertRejectedBeforePort(h, h.detail(Map.of("ticketRef", "")));
    }

    @Test
    @DisplayName("IR-7 白名单外字段 userId 夹带 → ARGS_UNKNOWN_FIELD（additionalProperties=false）")
    void unknownFieldRejected() {
        TicketTestKit.Harness h = signedInHarness();
        ToolExecutionResult r = h.detail(Map.of("ticketRef", TicketTestKit.foreignRefLike("x"),
                "userId", "victim-001"));
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_ARGS_UNKNOWN_FIELD);
        assertRejectedBeforePort(h, r);
    }

    @Test
    @DisplayName("IR-8 query deviceIdentifier 129 字符越界（maxArgLength=128）→ 拒（契约/校验口径已统一 v5）")
    void overlongQueryArgRejected() {
        TicketTestKit.Harness h = signedInHarness();
        assertRejectedBeforePort(h, h.query(Map.of("deviceIdentifier", "D".repeat(129))));
    }

    @Test
    @DisplayName("IR-9 category 越枚举域 → schema enum 拒，禁透传进派生链")
    void categoryOutOfDomainRejected() {
        TicketTestKit.Harness h = signedInHarness();
        assertRejectedBeforePort(h, h.query(Map.of("faultCode", "E-102", "category", "URGENT_CLOSED")));
    }
}
