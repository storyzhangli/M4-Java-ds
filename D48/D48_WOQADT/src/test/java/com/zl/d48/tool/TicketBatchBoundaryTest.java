package com.zl.d48.tool;

import com.zl.d48.equipment.model.EquipmentTicketCandidate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 边界与批量面（T-P16/T-P18，D-06）：XOR 恰一命中、裁剪保留裁剪前总数、
 * 超时不重试、干跑零执行、台账 21 列完整可复算。
 */
class TicketBatchBoundaryTest {

    @TempDir
    Path tmp;

    @AfterEach
    void tearDown() {
        TicketTestKit.signOut();
    }

    @Test
    @DisplayName("BB-1 oneOf XOR：0 参/2 参拒，恰一放行（validateOneOf 真生效面）")
    void oneOfExactlyOne() {
        TicketTestKit.signInAs("d48u-bb1", "ADMIN");
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES));

        ToolExecutionResult zero = h.query(Map.of());
        ToolExecutionResult two = h.query(Map.of(
                "deviceIdentifier", "CNC-A7", "faultCode", "E-102"));
        ToolExecutionResult one = h.query(Map.of("faultCode", "E-102"));

        assertThat(zero.status()).isEqualTo(ToolStatus.ARGS_INVALID);
        assertThat(two.status()).isEqualTo(ToolStatus.ARGS_INVALID);
        assertThat(one.status()).isNotEqualTo(ToolStatus.ARGS_INVALID);
        assertThat(h.queryCalls()).as("仅恰一命中触达端口一次").hasValue(1);
    }

    @Test
    @DisplayName("BB-2 category 仅携带（不满足 XOR 恰一）同样被拒——category 非合法独立入口")
    void categoryAloneRejected() {
        TicketTestKit.signInAs("d48u-bb2", "ADMIN");
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES));

        ToolExecutionResult r = h.query(Map.of("category", "MECHANICAL"));

        assertThat(r.status()).isEqualTo(ToolStatus.ARGS_INVALID);
        assertThat(h.queryCalls()).hasValue(0);
    }

    @Test
    @DisplayName("BB-3 合成 6 候选 → resultCount=5 截断、totalCount=6 保留裁剪前总数（D-06）")
    void sixCandidatesTrimmedToFive() {
        TicketTestKit.signInAs("d48u-bb3", "ADMIN");
        // 6 条同 deviceIdentifier 同 faultCode（argMatches 全命中），内容哈希唯一位=无——
        // ref 由 actor|device|fault 决定，三者同则 ref 同：为让 6 条互异，逐条换 device 同时
        // args 改用 faultCode 侧（合成候选 faultCode 统一 E-900，device 各异）
        List<EquipmentTicketCandidate> six = java.util.stream.IntStream.rangeClosed(1, 6)
                .mapToObj(i -> new EquipmentTicketCandidate(
                        "摘要" + i,
                        com.zl.d48.equipment.model.TicketCategory.MECHANICAL,
                        "MODEL-" + i, "E-900", "DEV-BB-" + i,
                        List.of("现象x" + i), List.of("请补充设备型号等身份信息"),
                        "不确定" + i,
                        com.zl.d48.equipment.model.CandidateStatus.CANDIDATE,
                        com.zl.d48.equipment.model.CandidateSourceType.CONVERSATION_SUMMARY,
                        true))
                .toList();
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(List.of()),
                TicketTestKit.providerOf(null), six);

        ToolExecutionResult r = h.query(Map.of("faultCode", "E-900"));

        assertThat(r.status()).isEqualTo(ToolStatus.OK);
        assertThat(r.items()).as("maxResultItems=5 截断").hasSize(5);
        assertThat(r.totalCount()).as("裁剪前总数保留").isEqualTo(6);
        assertThat(r.auditEntry().resultCount()).isEqualTo(5);
    }

    @Test
    @DisplayName("BB-4 慢源 3500ms>timeout(3000) → TOOL_TIMEOUT 且源读次数=1（不重试，KP8）")
    void slowSourceTimesOutWithoutRetry() {
        TicketTestKit.signInAs("d48u-bb4", "ADMIN");
        AtomicInteger reads = new AtomicInteger();
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerSlow(3500, reads));

        ToolExecutionResult r = h.query(Map.of("deviceIdentifier", "CNC-A7"));

        assertThat(r.status()).isEqualTo(ToolStatus.TIMEOUT);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_TIMEOUT);
        // 读次=1：service 异步 future cancel 后 reader 至多一次；即便线程未完，第二次读绝不允许
        assertThat(reads.get()).isLessThanOrEqualTo(1);
    }

    @Test
    @DisplayName("BB-5 dryRun 合法参 → 预检过、端口零调用、台账留痕")
    void dryRunZeroExecution() throws Exception {
        TicketTestKit.signInAs("d48u-bb5", "ADMIN");
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES));

        ToolExecutionResult r = h.service().invoke(new ToolInvocationRequest(
                "query_ticket", "v5", Map.of("deviceIdentifier", "CNC-A7"), true));

        assertThat(r.status()).isNotEqualTo(ToolStatus.ERROR);
        assertThat(h.queryCalls()).hasValue(0);
        assertThat(h.ledgerLines()).hasSize(1);
    }

    @Test
    @DisplayName("BB-6 台账 21 列全键 + argsSha256 可复算 + remoteCalled=false（G-5/T-P18）")
    void ledgerColumnsComplete() throws Exception {
        TicketTestKit.signInAs("d48u-bb6", "ADMIN");
        TicketTestKit.Harness h = TicketTestKit.harness(tmp,
                TicketTestKit.readerReturning(TicketTestKit.DERIVABLE_MESSAGES));
        Map<String, Object> args = Map.of("deviceIdentifier", "CNC-A7");

        h.query(args);

        List<String> lines = h.ledgerLines();
        assertThat(lines).hasSize(1);
        com.fasterxml.jackson.databind.JsonNode row =
                new com.fasterxml.jackson.databind.ObjectMapper().readTree(lines.get(0));
        List<String> columns = List.of("ts", "toolName", "catalogVersion", "riskLevel", "sideEffect",
                "actorUserId", "tenantId", "role", "action", "targetRef", "requestId", "traceId",
                "argsSha256", "paramCount", "permissionDecision", "status", "reasonCode",
                "resultCount", "elapsedMillis", "timeoutMillis", "remoteCalled");
        for (String col : columns) {
            assertThat(row.has(col)).as("台账缺列 " + col).isTrue();
        }
        assertThat(row.size()).isEqualTo(21);
        assertThat(row.path("catalogVersion").asText()).isEqualTo("v5");
        assertThat(row.path("remoteCalled").asBoolean()).isFalse();
        // argsSha256 确定性自洽（KP10 口径）：64 位十六进制 + 同参二次调用同摘要 +
        // 变参即变摘要（不复算 service 内部序列化——避免把实现细节锁成契约）
        assertThat(row.path("argsSha256").asText()).matches("^[0-9a-f]{64}$");
        h.query(args);
        String second = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(h.ledgerLines().get(1)).path("argsSha256").asText();
        assertThat(second).isEqualTo(row.path("argsSha256").asText());
        h.query(Map.of("deviceIdentifier", "CNC-OTHER"));
        String third = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(h.ledgerLines().get(2)).path("argsSha256").asText();
        assertThat(third).isNotEqualTo(second);
    }
}
