package com.zl.d50.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.zl.d50.tool.ToolCatalogLoader;
import com.zl.d50.tool.ToolDefinitionSpec;
import com.zl.d50.tool.ToolReasonCode;
import com.zl.d50.tool.ToolRiskLevel;
import com.zl.d50.tool.ToolSideEffect;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 只读工具目录（构造期全量校验——KP7/Q8 注册期零写面的唯一结构保证）。
 *
 * <p>校验不通过=装载异常=服务不起（禁带病运行）：R3/DB_WRITE 条目拒载、
 * allowedFields↔schema properties 双向等集、required 对齐、超时/上限界内、
 * description 与 schema 逐字一致（G-3/KP10 防口径漂移）。</p>
 */
public final class ToolCatalog {

    public static final int TIMEOUT_MAX_MILLIS = 10000;
    public static final int MAX_ITEMS_HARD_CAP = 20;
    public static final int DESCRIPTION_MAX_CHARS = 200;

    private final String catalogVersion;
    private final String catalogSha256;
    private final JsonNode policy;
    private final JsonNode matrix;
    private final Map<String, ToolDefinitionSpec> specs;
    private final Map<String, JsonNode> schemas;
    private final Map<String, String> schemaSha256;

    public ToolCatalog(ToolCatalogLoader.LoadedCatalog loaded) {
        this.catalogVersion = loaded.root().path("catalogVersion").asText();
        this.catalogSha256 = loaded.catalogSha256();
        this.policy = loaded.root().path("policy");
        this.matrix = loaded.matrix();
        this.schemas = Map.copyOf(loaded.schemas());
        this.schemaSha256 = Map.copyOf(loaded.schemaSha256());

        Map<String, ToolDefinitionSpec> parsed = new LinkedHashMap<>();
        for (JsonNode node : loaded.root().path("tools")) {
            ToolDefinitionSpec spec = parse(node);
            // Q8 结构保证①：R3/DB_WRITE 在注册期即拒，运行期不可达
            if (spec.riskLevel() == ToolRiskLevel.R3_WRITE_FORBIDDEN
                    || spec.sideEffect() == ToolSideEffect.DB_WRITE) {
                throw new IllegalStateException("TOOL_CATALOG_REJECTED: R3/DB_WRITE 工具禁止注册: "
                        + spec.toolName());
            }
            if (parsed.putIfAbsent(spec.toolName(), spec) != null) {
                throw new IllegalStateException("TOOL_CATALOG_REJECTED: 工具名重复: " + spec.toolName());
            }
            validateAgainstSchema(spec, loaded);
            validateD50Invariants(spec, node, loaded);
        }
        if (parsed.isEmpty()) {
            throw new IllegalStateException("TOOL_CATALOG_REJECTED: 目录为空");
        }
        this.specs = Map.copyOf(parsed);
    }

    private ToolDefinitionSpec parse(JsonNode node) {
        List<String> required = readStrings(node.path("requiredFields"));
        List<String> allowed = readStrings(node.path("allowedFields"));
        List<ToolReasonCode> codes = new ArrayList<>();
        for (JsonNode c : node.path("possibleReasonCodes")) {
            codes.add(ToolReasonCode.valueOf(c.asText()));
        }
        return new ToolDefinitionSpec(
                node.path("toolName").asText(),
                node.path("title").asText(),
                node.path("description").asText(),
                node.path("catalogVersion").asText(catalogVersion),
                ToolRiskLevel.valueOf(node.path("riskLevel").asText()),
                ToolSideEffect.valueOf(node.path("sideEffect").asText()),
                node.path("timeoutMillis").asInt(),
                node.path("maxResultItems").asInt(),
                node.path("maxArgLength").asInt(),
                List.copyOf(required),
                List.copyOf(allowed),
                node.path("schemaRef").asText(),
                node.path("port").asText(),
                node.path("dataAvailability").asText(),
                List.copyOf(codes),
                node.path("permissionRule").asText(),
                node.path("auditAction").asText(),
                node.path("evidenceAnchor").asText());
    }

    private void validateAgainstSchema(ToolDefinitionSpec spec, ToolCatalogLoader.LoadedCatalog loaded) {
        String name = spec.toolName();
        if (name.isBlank()) {
            throw new IllegalStateException("TOOL_CATALOG_REJECTED: toolName 为空");
        }
        if (!catalogVersion.equals(spec.catalogVersion())) {
            throw new IllegalStateException("TOOL_CATALOG_REJECTED: catalogVersion 不一致: " + name);
        }
        if (spec.timeoutMillis() <= 0 || spec.timeoutMillis() > TIMEOUT_MAX_MILLIS) {
            throw new IllegalStateException("TOOL_CATALOG_REJECTED: 超时越界(1..10000): " + name);
        }
        if (spec.maxResultItems() <= 0 || spec.maxResultItems() > MAX_ITEMS_HARD_CAP) {
            throw new IllegalStateException("TOOL_CATALOG_REJECTED: 结果上限越界(1..20): " + name);
        }
        if (spec.maxArgLength() <= 0) {
            throw new IllegalStateException("TOOL_CATALOG_REJECTED: maxArgLength 非正: " + name);
        }
        if (spec.description().length() > DESCRIPTION_MAX_CHARS) {
            throw new IllegalStateException("TOOL_CATALOG_REJECTED: description 超 200 字: " + name);
        }
        if (spec.possibleReasonCodes().isEmpty()) {
            throw new IllegalStateException("TOOL_CATALOG_REJECTED: 允许结果码为空: " + name);
        }
        JsonNode schema = loaded.schemas().get(name);
        if (schema == null) {
            throw new IllegalStateException("TOOL_CATALOG_REJECTED: schema 资源缺失: " + name);
        }
        // G-3 第一道（加载期）：allowedFields ↔ schema properties 双向等集
        Set<String> properties = new HashSet<>();
        schema.path("properties").fieldNames().forEachRemaining(properties::add);
        Set<String> allowed = new HashSet<>(spec.allowedFields());
        if (!allowed.equals(properties)) {
            throw new IllegalStateException("TOOL_CATALOG_REJECTED: allowedFields 与 schema 属性集不等: "
                    + name + " catalog=" + allowed + " schema=" + properties);
        }
        Set<String> requiredInSchema = new HashSet<>();
        schema.path("required").forEach(n -> requiredInSchema.add(n.asText()));
        if (!new HashSet<>(spec.requiredFields()).equals(requiredInSchema)) {
            throw new IllegalStateException("TOOL_CATALOG_REJECTED: requiredFields 与 schema.required 不等: " + name);
        }
        // description 逐字一致（契约描述=模型可读描述）
        if (!spec.description().equals(schema.path("description").asText())) {
            throw new IllegalStateException("TOOL_CATALOG_REJECTED: description 与 schema 不一致: " + name);
        }
        // 写语义字段防漏入（Q2）
        for (String field : allowed) {
            String lower = field.toLowerCase();
            if (lower.equals("action") || lower.equals("status") || lower.equals("newvalue")
                    || lower.equals("command") || lower.contains("write")) {
                throw new IllegalStateException("TOOL_CATALOG_REJECTED: 写语义字段漏入白名单: "
                        + name + "." + field);
            }
        }
    }

    private static List<String> readStrings(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    /**
     * 结构守卫（任务书 D-03/D-10：把"声明"升级为"构造期不变量"，杜绝同类事故
     * 第 5 次复发）。三条均针对既有"写了但不生效"面：
     *
     * <ol>
     * <li>{@code possibleReasonCodes} 去重后等长——O-D47-2 移交的重复码
     * （ticket n=6/uniq=5、spare n=5/uniq=4）自此结构封死；</li>
     * <li>matrix 同行 {@code forbiddenFields ∩ allowedFields == ∅}——身份字段
     * 补全后（D-03）防"白名单与禁传集自相矛盾"；</li>
     * <li>catalog {@code oneOfGroups} 与 {@code schema.oneOf} 等价——F08 证实
     * oneOfGroups 为惰性键（Loader 0 引用），真生效面在 schema.oneOf；声明与运行
     * 面一旦漂移必须拒载（H8 的结构化落实），无 oneOfGroups 的工具跳过。</li>
     * </ol>
     */
    private void validateD50Invariants(ToolDefinitionSpec spec, JsonNode toolNode,
                                       ToolCatalogLoader.LoadedCatalog loaded) {
        String name = spec.toolName();
        // ① 结果码枚举去重等长
        long distinct = spec.possibleReasonCodes().stream().distinct().count();
        if (distinct != spec.possibleReasonCodes().size()) {
            throw new IllegalStateException("TOOL_CATALOG_REJECTED: possibleReasonCodes 含重复码: "
                    + name + " n=" + spec.possibleReasonCodes().size() + " uniq=" + distinct);
        }
        // ② matrix forbiddenFields ∩ allowedFields == ∅（同名行存在才校验）
        for (JsonNode row : matrix.path("rows")) {
            if (!name.equals(row.path("toolName").asText())) {
                continue;
            }
            Set<String> forbidden = new HashSet<>();
            row.path("forbiddenFields").forEach(n -> forbidden.add(n.asText()));
            for (String allowedField : spec.allowedFields()) {
                if (forbidden.contains(allowedField)) {
                    throw new IllegalStateException(
                            "TOOL_CATALOG_REJECTED: allowedFields 与 matrix forbiddenFields 相交: "
                                    + name + "." + allowedField);
                }
            }
        }
        // ③ oneOfGroups ↔ schema.oneOf 等价（惰性键漂移熔断）
        JsonNode groups = toolNode.path("oneOfGroups");
        JsonNode schemaOneOf = loaded.schemas().get(name) == null
                ? null : loaded.schemas().get(name).path("oneOf");
        if (groups.isMissingNode() || groups.isEmpty()) {
            return; // 未声明 XOR：schema 是否有 oneOf 不强制（get_ticket_detail 面）
        }
        if (schemaOneOf == null || !schemaOneOf.isArray() || schemaOneOf.isEmpty()) {
            throw new IllegalStateException(
                    "TOOL_CATALOG_REJECTED: catalog 声明 oneOfGroups 但 schema 无 oneOf（惰性键漂移）: "
                            + name);
        }
        Set<String> declared = new HashSet<>();
        int declaredSymbols = 0;
        for (JsonNode group : groups) {
            group.forEach(n -> declared.add(n.asText()));
            declaredSymbols += group.size();
        }
        Set<String> enforced = new HashSet<>();
        int singletonCount = 0;
        for (JsonNode branch : schemaOneOf) {
            JsonNode req = branch.path("required");
            if (req.isArray() && req.size() == 1) {
                enforced.add(req.get(0).asText());
                singletonCount++;
            }
        }
        // 等价语义：每组 N 符号 → schema.oneOf N 个单例 required 分支；符号全集相等
        if (!declared.equals(enforced) || singletonCount != schemaOneOf.size()
                || declaredSymbols != schemaOneOf.size()) {
            throw new IllegalStateException(
                    "TOOL_CATALOG_REJECTED: oneOfGroups 与 schema.oneOf 不等价: " + name
                            + " catalog=" + declared + "(" + declaredSymbols + "符号) schema="
                            + enforced + "(" + schemaOneOf.size() + "分支)");
        }
    }

    public ToolDefinitionSpec get(String toolName) {
        return specs.get(toolName);
    }

    public List<ToolDefinitionSpec> list() {
        return specs.values().stream()
                .sorted((a, b) -> a.toolName().compareTo(b.toolName()))
                .toList();
    }

    public List<ToolDefinitionSpec> byRisk(ToolRiskLevel level) {
        return specs.values().stream().filter(s -> s.riskLevel() == level).toList();
    }

    public JsonNode schemaOf(String toolName) {
        return schemas.get(toolName);
    }

    public String schemaSha256(String toolName) {
        return schemaSha256.get(toolName);
    }

    public String catalogVersion() {
        return catalogVersion;
    }

    public String catalogSha256() {
        return catalogSha256;
    }

    public JsonNode policyNode() {
        return policy;
    }

    public JsonNode matrixNode() {
        return matrix;
    }

    public Set<String> names() {
        return specs.keySet();
    }
}
