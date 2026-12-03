package com.zl.d50.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.zl.d50.tool.ToolCatalog;
import com.zl.d50.tool.ToolDefinitionSpec;
import com.zl.d50.tool.ToolReasonCode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * G1 参数门禁：schema 驱动的白名单校验（唯一约束源=*.schema.json，KP10/G-3）。
 *
 * <p>校验序：未知字段（additionalProperties=false 语义）→ null 值 →
 * required → oneOf(XOR) → 类型/pattern/min·max/enum。topK 越界拒绝而非截断
 * （T-P08）；注入字符集白名单拦截（T-P07）。schema 由注入的 {@link ToolCatalog}
 * 提供（构造期已完成双向等集校验），无全局状态。</p>
 */
public final class ToolArgumentValidator {

    private final ToolCatalog catalog;
    private final Map<String, Pattern> patternCache = new ConcurrentHashMap<>();

    public ToolArgumentValidator(ToolCatalog catalog) {
        this.catalog = catalog;
    }

    /** 校验结果：code=null 即通过；message 恒以机器码为前缀（对齐 Rerank 断言范式）。 */
    public record ValidationResult(ToolReasonCode code, List<String> violations) {

        public boolean ok() {
            return code == null;
        }

        public String message() {
            return code == null ? ToolReasonCode.TOOL_OK.code()
                    : code.code() + ": " + String.join("; ", violations);
        }
    }

    public ValidationResult validate(String toolName, Map<String, Object> args) {
        ToolDefinitionSpec spec = catalog.get(toolName);
        JsonNode schema = catalog.schemaOf(toolName);
        if (spec == null || schema == null) {
            return new ValidationResult(ToolReasonCode.TOOL_UNKNOWN, List.of("未注册工具: " + toolName));
        }
        JsonNode properties = schema.path("properties");
        List<String> unknown = new ArrayList<>();
        for (String key : args.keySet()) {
            if (!properties.has(key)) {
                unknown.add(key);
            }
        }
        if (!unknown.isEmpty()) {
            return new ValidationResult(ToolReasonCode.TOOL_ARGS_UNKNOWN_FIELD,
                    List.of("白名单外字段: " + unknown));
        }
        List<String> violations = new ArrayList<>();

        for (Map.Entry<String, Object> e : args.entrySet()) {
            if (e.getValue() == null) {
                violations.add("字段值为 null: " + e.getKey());
            }
        }
        Set<String> present = new HashSet<>(args.keySet());
        for (JsonNode r : schema.path("required")) {
            if (!present.contains(r.asText())) {
                violations.add("必填缺失: " + r.asText());
            }
        }
        validateOneOf(schema, present, violations);

        for (Map.Entry<String, Object> e : args.entrySet()) {
            JsonNode prop = properties.path(e.getKey());
            if (e.getValue() != null && !prop.isMissingNode()) {
                validateValue(e.getKey(), e.getValue(), prop, spec, violations);
            }
        }
        return violations.isEmpty() ? new ValidationResult(null, List.of())
                : new ValidationResult(ToolReasonCode.TOOL_ARGS_INVALID, List.copyOf(violations));
    }

    /** oneOf 各分支为 {required:[x]}：XOR——恰一命中，0 或 ≥2 均拒（§6.2"二选一"）。 */
    private void validateOneOf(JsonNode schema, Set<String> present, List<String> violations) {
        JsonNode oneOf = schema.path("oneOf");
        if (!oneOf.isArray() || oneOf.isEmpty()) {
            return;
        }
        int matched = 0;
        for (JsonNode branch : oneOf) {
            boolean all = true;
            for (JsonNode req : branch.path("required")) {
                if (!present.contains(req.asText())) {
                    all = false;
                    break;
                }
            }
            if (all) {
                matched++;
            }
        }
        if (matched != 1) {
            violations.add("oneOf 约束不满足（二选一，命中数=" + matched + "）");
        }
    }

    private void validateValue(String field, Object value, JsonNode prop,
                               ToolDefinitionSpec spec, List<String> violations) {
        String type = prop.path("type").asText();
        switch (type) {
            case "string" -> {
                if (!(value instanceof String s)) {
                    violations.add(field + ": 期望 string，实际 " + value.getClass().getSimpleName());
                    return;
                }
                if (s.length() > spec.maxArgLength()) {
                    violations.add(field + ": 超过全局长度上限 " + spec.maxArgLength());
                }
                int min = prop.path("minLength").asInt(0);
                int max = prop.path("maxLength").asInt(Integer.MAX_VALUE);
                if (s.length() < min || s.length() > max) {
                    violations.add(field + ": 长度 " + s.length() + " 越界 [" + min + "," + max + "]");
                }
                if (prop.has("pattern") && !pattern(prop.get("pattern").asText()).matcher(s).matches()) {
                    violations.add(field + ": 字符集/格式不符 pattern");
                }
            }
            case "integer" -> {
                if (!(value instanceof Integer || value instanceof Long)) {
                    violations.add(field + ": 期望 integer，实际 " + value.getClass().getSimpleName());
                    return;
                }
                long v = ((Number) value).longValue();
                if (prop.has("minimum") && v < prop.get("minimum").asLong()) {
                    violations.add(field + ": " + v + " < minimum " + prop.get("minimum").asLong());
                }
                if (prop.has("maximum") && v > prop.get("maximum").asLong()) {
                    violations.add(field + ": " + v + " > maximum " + prop.get("maximum").asLong()
                            + "（拒绝而非截断）");
                }
            }
            default -> { /* schema 已封闭，无其它类型 */ }
        }
        if (prop.has("enum")) {
            boolean hit = false;
            for (JsonNode option : prop.get("enum")) {
                if (option.asText().equals(String.valueOf(value))) {
                    hit = true;
                    break;
                }
            }
            if (!hit) {
                violations.add(field + ": 不在枚举取值域");
            }
        }
    }

    private Pattern pattern(String regex) {
        return patternCache.computeIfAbsent(regex, Pattern::compile);
    }
}
