# D45-01 ｜ Tool Calling 原理与安全模型（全量信息卷）

> 定位：本卷是 D45 契约轮的知识本体，按"是什么 → 为什么 → 底层原理 → 执行流程 → 核心代码 → 常见问题 → 工程实践"展开；与仓内实际代码（`com.zl.d45.tool.**`，36 文件，聚合哈希见 `docs/evidence/D45/contract/contract-hashes.md`）逐点对应。人设口径：12 年 Java 架构 + 6 年 AI 工程落地。

---

## 1. 是什么：Tool Calling 的准确定义

**Tool Calling（工具调用）**，早期文献称 **Function Calling（函数调用）**，是大模型（LLM，Large Language Model）通过结构化协议表达"我需要外部执行一个动作"的机制。关键界定——

1. **模型永远不执行任何东西**。模型输出的只是一段符合工具 Schema（模式描述）的 JSON 意图；真正执行的是你的应用进程。这是理解全部安全设计的原点。
2. **工具 = 名字 + 描述 + 参数 Schema** 三元组。描述是给模型看的自然语言，Schema 是给校验器看的机器约束，两者必须同源（本项目 G-3 三方对账的存在理由）。
3. **Spring AI 1.1.8 的 @Tool 注解**把 Java 方法变成三元组：`name()` 定名、`description()` 定可读说明、形参+`@ToolParam` 定属性面（实测**无** `name()` 成员，参数名依赖 `-parameters` 编译旗标——D45 实证修正 F04，见评审记录 D14）。

官方溯源：
- 《Spring AI Reference – Tool Calling | Spring AI 工具调用参考》：https://docs.spring.io/spring-ai/reference/api/tools.html
- 《OpenAI Function Calling Guide | 函数调用指南》：https://platform.openai.com/docs/guides/function-calling
- 《MCP Specification | 模型上下文协议规范》：https://modelcontextprotocol.io/specification

## 2. 为什么需要：从"会说"到"会做"的鸿沟

LLM 是自回归文本预测器，天然缺陷：知识截止、无实时数据、无副作用能力、幻觉不可约束。Tool Calling 用**受契约约束的外部调用**替换自由文本断言：模型想查设备状态，必须产出 `{"name":"get_device_status","arguments":{"deviceId":"CNC-A01"}}`——这个 JSON 落进你的校验器，而不是落进用户的信任。

对企业级系统的意义：**工具面=模型行为的可审计边界**。没有工具层，你无法回答"模型刚才动了什么、动了谁的、动了几次"；有了工具层，每一次外部访问都有台账（本项目 21 列 JSONL）。

## 3. 底层原理：Function Calling 四段循环

```mermaid
graph TD
    subgraph loop [一次对话的工具循环]
        A["1 请求装配: system+history+tools(JSON Schema) 序列化进 prompt"] --> B["2 模型决策: 输出 tool_calls 或最终文本(stop_reason=tool_calls)"]
        B --> C["3 宿主执行: 名称解析→参数校验→调用宿主函数→结果转消息"]
        C --> D["4 结果回注: role=tool 消息追加进 history, 再次请求模型"]
        D --> B
        B --> E["模型不再请求工具 → 输出最终回答"]
    end
```

三个实现层要点（决定了本项目每一条防线）：

1. **工具选择是语义匹配，不是精确匹配**。模型按 description 的语义挑工具、按 Schema 的字段描述填参数——description 里一个"何时不该用"的负向例句，工程价值高于代码里十行注释。
2. **参数是模型现场生成的**。每一个字符都可能是幻觉、注入或越权载体。`additionalProperties:false`（严格模式）+ 服务端白名单校验是唯一可信组合，模型"通常生成正确 JSON"不构成任何安全属性。
3. **宿主是唯一的安全仲裁点**。协议层没有任何机制保证模型不调用你没给的工具、不传越权参数——所以权限判定必须在宿主执行层（本项目 G3 门），且与检索层过滤构成纵深（D39 权限代数 + D45 工具门）。

## 4. 执行流程：本项目 4 门链（G0–G4）

```mermaid
graph TD
    REQ["ToolInvocationRequest(toolName, catalogVersion, args, dryRun)"] --> G0["G0 目录查找: 未知名→写语义动词启发分码 TOOL_UNKNOWN / TOOL_SIDE_EFFECT_FORBIDDEN"]
    G0 --> VER["契约版本核对: catalogVersion 不符→ARGS_INVALID(旧口径拒)"]
    VER --> G1["G1 参数门: schema 驱动白名单(未知字段/null/必填/oneOf/pattern/min-max/enum)"]
    G1 --> G2["G2 风险门: R3_WRITE_FORBIDDEN 或 DB_WRITE→拒(目录构造期已拒载, 运行期双保险)"]
    G2 --> G3["G3 权限门: AuthContextHolder ThreadLocal→AccessGuard.require/requireAdmin→设备轴 scopeFor 成员判定('ALL' 哨兵直拒)"]
    G3 --> G4["G4 执行预算: 端口映射查找→dryRun 短路→虚拟线程+CompletableFuture 超时(3000ms, 不重试)"]
    G4 --> TRIM["结果裁剪: maxResultItems=5, totalCount 保裁剪前命中数"]
    TRIM --> LED["统一落账: ToolCallLedger JSONL 21 列(Allow 与 Deny 同落)"]
```

门序本身就是设计：**先便宜后昂贵**（字符串比对→纯 JSON 校验→内存权限集合→起线程触端口），且**每一门的拒绝都过同一个落账出口**（`finishSpecless`），审计不可绕过。

## 5. 核心代码：五个决定性的实现决策

### 5.1 目录即契约，构造期拒载（KP7 的结构保证）

```java
// ToolCatalog 构造器：R3/DB_WRITE 条目在注册期即抛 IllegalStateException，
// 运行期不存在"写工具被调用"这条代码路径——不是"记得拦住"，而是"无处可拦"。
if (spec.riskLevel() == ToolRiskLevel.R3_WRITE_FORBIDDEN
        || spec.sideEffect() == ToolSideEffect.DB_WRITE) {
    throw new IllegalStateException("TOOL_CATALOG_REJECTED: R3/DB_WRITE 工具禁止注册: " + spec.toolName());
}
```

原理：把安全属性从**运行期行为约束**升维成**构造期类型不可能性**。审计面只需证明"目录里没有"，而不需要穷举"调用面有没有漏"。

### 5.2 身份只读服务端上下文（KP1，防模型注入身份）

```java
AuthContext auth = AuthContextHolder.get();   // 只来自 AuthContextFilter 写入的 ThreadLocal
if (auth == null) {
    return denied(toolName, ToolReasonCode.TOOL_DENIED_CONTEXT, ...);
}
```

反例（必须永远不出现在生产里）：把 `userId`/`tenantId` 放进工具 args——模型可控参数=身份可伪造。本项目工具 Schema 的 `allowedFields` 白名单从结构上保证 args 里没有任何身份字段。

### 5.3 超时=预算而非性能指标（KP8）

```java
final AuthContext snapshot = AuthContextHolder.snapshot();
CompletableFuture<List<?>> future = CompletableFuture.supplyAsync(() -> {
    AuthContextHolder.restore(snapshot);      // 虚拟线程不继承 ThreadLocal，显式快照-恢复(F08)
    try { return executor.execute(request.args()); }
    finally { AuthContextHolder.clear(); }
}, virtualThreads);
items = future.get(spec.timeoutMillis(), TimeUnit.MILLISECONDS);
// TimeoutException → future.cancel(true) → TOOL_TIMEOUT，零重试
```

为什么虚拟线程：端口未来可能是 JDBC/HTTP 阻塞调用，每调用一线程在 3000ms 预算下会堆积；虚拟线程让等待不占载体线程。**为什么零重试**：重试对模型是语义灾难（它以为只查了一次），对上游是放大攻击面；超时把"快慢"降级成"有无"，模型才能可靠决策。

### 5.4 三分码体系（KP5：EMPTY / DENIED / UNAVAILABLE 不可互混）

| 码族 | 语义 | 模型应学到的行为 |
|---|---|---|
| TOOL_EMPTY | 查了，没有 | 如实转告"未找到"，禁改词重试 |
| TOOL_DENIED_* | 查不了（身份/角色/范围） | 停止该方向，禁改词重试（防探测） |
| TOOL_DATA_UNAVAILABLE | 功能未建立 | 诚实告知能力边界，禁编造 |

混码的代价是真实的：把"无权限"报成"无数据"，模型会向用户转述"系统里没有这个工单"——这是权限泄漏的高级形态；把 UNAVAILABLE 报成 EMPTY，模型会用幻觉填空。**本轮 UNAVAILABLE 工具（ticket/spare）在测试里断言恒 UNSUPPORTED、OK/EMPTY=0（G-2），就是这条原理的机器化。**

### 5.5 拒绝响应同型（KP4）

跨租户与不存在返回同一形状（4001 + `TOOL_DENIED_SCOPE: 无权访问该资源`，无资源存在性信息、items 恒空）。存在性探针是越权体系的经典侧信道——检索层 D39 已用同型原则闭合，工具层继承同一纪律，两层不给攻击者两种反馈。

## 6. 十大工具面风险与本项目的对应防线

| # | 风险 | 本项目防线（代码锚点） |
|---|---|---|
| R1 | 参数注入（SQL/命令/模板） | G1 pattern 白名单 + schema 驱动校验（ToolArgumentValidator） |
| R2 | 越权数据访问 | G3 三轴（role/dept/device）+ 词面轨归因裁决 D10（adapter 复用 AccessGuard） |
| R3 | 写面逃逸 | 目录构造期拒载 + 写动词 12 名单 + allowedFields 写语义防漏入（Q2） |
| R4 | 无限循环调用 | 本轮无循环（单工具）；链预算声明 chainBudget()（D46 消费） |
| R5 | 敏感参数入日志 | 台账只存 argsSha256+paramCount+targetRef 摘要（KP6） |
| R6 | 身份伪造 | args 无身份字段 + ThreadLocal 唯一来源（KP1） |
| R7 | 超时堆积 | 3000ms 硬预算+取消+零重试（KP8） |
| R8 | 结果爆炸 | maxResultItems=5 出栈裁剪，totalCount 保真（防上下文塞爆） |
| R9 | 契约漂移 | schemaRef 同源加载 + SHA256 清单 + description 三点一线（G-3） |
| R10 | 审计绕过 | 所有出口收敛于 finishSpecless 统一落账（含拒绝态） |

## 7. 常见问题（原理级辨析）

1. **Tool Calling 与 MCP（Model Context Protocol）什么关系？** Tool Calling 是模型协议层的"动作表达"，MCP 是"工具供给的标准化分发"。本项目 4 工具是进程内注册（未来挂 ChatClient=defaultTools）；MCP 会把同一 Schema 三元组跨进程暴露。安全模型完全同构——MCP 的 host 仲裁≈本项目的 ToolInvokeService。
2. **为什么不用 JSON Schema 库直接校验，要自写 Validator？** 语义差异：json-schema-validator 判"合法"，工具门还要判"允许"（未知字段→白名单违规是安全语义不是格式语义），且拒绝必须映射到三分码。自写 200 行换来码表完全自控、零新依赖（H1）。
3. **模型说它"忘记"了工具怎么办？** 工具定义在每次请求都完整携带（协议无状态），不存在遗忘；出现"不调用工具"是 description 语义问题，属 D46 提示词轨调优对象，非代码缺陷。
4. **returnDirect 为什么本轮全部不用？** `@Tool(returnDirect=...)` 让工具结果跳过模型直达用户——审计与三分码语义都会旁落。D45 只读工具必须经模型转述，转述质量正是 D46 评测对象。

## 8. 工程实践结论（本仓沉淀）

1. **契约文件是单一事实源**：schema JSON 同时驱动运行时校验、目录构造校验、注解对账测试三条链——任何一处改动会被其余两处机器捕获，"文档与代码漂移"在此结构下无法静默存活（本轮 C1–C5 五处漂移全被测试当场击落即为实证）。
2. **权限判定零复制**：G3 全部委托既有 AccessGuard/AccessPolicyService（H5），工具层只新增"映射"（AUTH_FORBIDDEN→DENIED_ROLE）不新增"裁决"——两套权限代数的长期成本远高于一次委托。
3. **诚实的 UNAVAILABLE 比假装可用有价值**：query_ticket/query_spare_part 用 Disabled 适配器 + 契约 dataAvailability 字段 + 描述内"预期得到'数据面未建立'的诚实回答"三层固定行为，模型不编造、审计不失真、D46 建表时白名单外零改动即解锁。
4. **台账列序冻结的价值在复算**：21 列 LinkedHashMap + diff 工具可对任意两轮 JSONL 做逐列语义 diff——D44 的 SEM=0 纪律在此直接复用。

---

*卷终。实践操作面（如何跑、怎么验、D46 怎么接）见《D45-02-D45 实践指南与核验手册》。*
