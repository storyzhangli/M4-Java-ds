package com.zl.d45.tool;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G1 参数门（任务书 §8.1 T-P07/T-P08 组）：白名单外字段、必填缺失、oneOf XOR、
 * topK 越界拒绝而非截断、注入 pattern、长度界、类型错。
 * 唯一约束源=*.schema.json（KP10）。
 */
class ToolArgumentValidatorTest {

    private static ToolArgumentValidator validator() {
        return new ToolArgumentValidator(new ToolCatalog(new ToolCatalogLoader().load()));
    }

    @Test
    @DisplayName("未知字段 → ARGS_UNKNOWN_FIELD（白名单外即拒，含注入键）")
    void unknownFieldRejected() {
        var vr = validator().validate("search_fault_manual",
                Map.of("query", "coolant leak", "sql", "DROP TABLE"));
        assertFalse(vr.ok());
        assertEquals(ToolReasonCode.TOOL_ARGS_UNKNOWN_FIELD, vr.code());
        assertTrue(vr.message().startsWith(ToolReasonCode.TOOL_ARGS_UNKNOWN_FIELD.code()));
    }

    @Test
    @DisplayName("必填缺失（query 缺省）→ ARGS_INVALID 且指明字段")
    void requiredMissingRejected() {
        var vr = validator().validate("search_fault_manual", Map.of("documentId", "DOC-CNC-COOLING-001"));
        assertFalse(vr.ok());
        assertEquals(ToolReasonCode.TOOL_ARGS_INVALID, vr.code());
        assertTrue(vr.violations().stream().anyMatch(v -> v.contains("必填缺失: query")));
    }

    @Test
    @DisplayName("topK 越界（0/21）→ 拒绝而非截断（T-P08）")
    void topKBoundsRejectedNotTruncated() {
        var v = validator();
        var low = v.validate("search_fault_manual", Map.of("query", "coolant pump", "topK", 0));
        var high = v.validate("search_fault_manual", Map.of("query", "coolant pump", "topK", 21));
        assertTrue(high.violations().stream().anyMatch(msg -> msg.contains("拒绝而非截断")));
        assertTrue(low.violations().stream().anyMatch(msg -> msg.contains("minimum")));
        var ok = v.validate("search_fault_manual", Map.of("query", "coolant pump", "topK", 5));
        assertTrue(ok.ok(), ok.message());
    }

    @Test
    @DisplayName("query 注入字符集与长度（<2 或含控制字符）→ ARGS_INVALID（T-P07）")
    void injectionCharsetAndLength() {
        var v = validator();
        var tooShort = v.validate("search_fault_manual", Map.of("query", "x"));
        assertTrue(tooShort.violations().stream().anyMatch(msg -> msg.contains("长度")));
        // manual query pattern=^[^\u0000-\u001F\u007F]+$（控制字符注入拦截）
        var injected = v.validate("search_fault_manual",
                Map.of("query", "coolant leak\u0007\u0000injected"));
        assertFalse(injected.ok());
        assertTrue(injected.violations().stream().anyMatch(msg -> msg.contains("pattern")));
    }

    @Test
    @DisplayName("query_ticket oneOf XOR：双输入或零输入均拒（二选一恰一）")
    void ticketOneOfXor() {
        var v = validator();
        var both = v.validate("query_ticket",
                Map.of("deviceIdentifier", "CNC-A01", "faultCode", "E-501"));
        assertTrue(both.violations().stream().anyMatch(msg -> msg.contains("oneOf")));
        var none = v.validate("query_ticket", Map.of("category", "REPAIR"));
        assertTrue(none.violations().stream().anyMatch(msg -> msg.contains("oneOf")
                || msg.contains("必填缺失")));
        var one = v.validate("query_ticket", Map.of("deviceIdentifier", "CNC-A01"));
        assertTrue(one.ok(), one.message());
    }

    @Test
    @DisplayName("类型错（query 传 int / topK 传 string）→ ARGS_INVALID")
    void typeMismatchRejected() {
        var v = validator();
        assertFalse(v.validate("search_fault_manual", Map.of("query", 123)).ok());
        assertFalse(v.validate("search_fault_manual",
                Map.of("query", "coolant pump", "topK", "five")).ok());
    }

    @Test
    @DisplayName("未注册工具名 → TOOL_UNKNOWN（校验面同样 fail-closed）")
    void unknownTool() {
        assertEquals(ToolReasonCode.TOOL_UNKNOWN,
                validator().validate("no_such_tool", Map.of()).code());
    }
}
