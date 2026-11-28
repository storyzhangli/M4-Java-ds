# D45 设计评审记录｜12 问结论（先于编码，E1/E2 门禁件）

日期：2026-11-28　评审人：执行 AI（架构/安全评审角色）　任务书：§7.1/§7.2

P0 复证说明：任务书 F01–F21 全部经本轮重新实扫复核（PowerShell 7 + javap + 目录枚举 +
yml/pom 行号点读），21/21 成立；其中 backlog 编号 O-13~O-16 首扫正则漏匹配（源件为
`| **O-13**` 加粗格式），复扫证实 16 条齐备，F21 维持原结论。以下为 12 问逐问结论。

---

## Q1 四类工具各自的数据源是什么？不存在时返哪个码？

| 工具 | 数据源（实测锚点） | 不存在时的码 |
|---|---|---|
| `search_fault_manual` | **REAL**：classpath 语料 `equipment-fault-corpus.json`（3 篇，DOC-CNC-COOLING-001/DOC-SERVO-TROUBLE-002/DOC-WORKORDER-SPEC-003）经 `KnowledgeRetrievalService.search(String)→List<KnowledgeChunk>`（词面轨，零远程，F11 实测） | 零命中→`TOOL_EMPTY`；检索链异常→`TOOL_UPSTREAM_ERROR` |
| `get_device_status` | **SESSION_SCOPED**：仅 `EquipmentFacts` 会话事实（record，9 字段，无设备台账表——F09 实测 `@TableName` 5 表无 equipment） | 无会话事实→`TOOL_EMPTY`；能力未接→`TOOL_UNSUPPORTED(状态)+TOOL_DATA_UNAVAILABLE(码)` 按 §6.2 允许集，本实现默认 EMPTY（源可达、零事实） |
| `query_ticket` | **UNAVAILABLE**：`EquipmentTicketCandidate` 为无持久化 record（F10），`ticket_candidate|TicketCandidateRepository|equipment_ticket` 全仓 0 命中（C7 实测） | `TOOL_DATA_UNAVAILABLE`（Disabled* 范式，F14） |
| `query_spare_part` | **UNAVAILABLE**：语料内`备件`仅 2 处文本，无结构化数据面（F12/C8） | `TOOL_DATA_UNAVAILABLE`；未来接手册 section 子面（D4） |

结论：YES。

## Q2 参数 Schema 是否全字段白名单 + additionalProperties:false？有无写语义字段漏入？

四份 schema 全部 `additionalProperties:false`、属性=§6.2 白名单逐字：
`get_device_status{deviceId,deviceModel,faultCode}`／`search_fault_manual{query,documentId,section,topK}`／
`query_ticket{deviceIdentifier,faultCode,category}`／`query_spare_part{deviceModel,partKeyword}`。
无任何写语义字段（action/status/newValue/command 0 出现——由 `ToolSchemaContractTest` 反向断言
"属性集⊆白名单且∉写动词集"）。未知字段→`TOOL_ARGS_UNKNOWN_FIELD`（G1 前置，T-P06）。结论：YES。

## Q3 权限判定是否复用 PermissionScope.allows/AccessGuard，有无第二套布尔逻辑？

工具面全部委托，零新写判定：
- 身份：`AccessGuard.require()`（`AuthContext` 缺失→`RetrievalException PARAM_INVALID + AUTH_CONTEXT_MISSING`，
  AccessGuard L22-27 实测）→ 映射 `TOOL_DENIED_CONTEXT`。
- 角色：`AccessGuard.requireAdmin()`（L31-36）→ 映射 `TOOL_DENIED_ROLE`（query_ticket 用，对齐 D2"非管理员禁看他人候选"）。
- 行级：`AccessGuard.requireDocumentVisible(rowTenant,rowDept,rowDevice)`（L41-46）→ 内部即
  `policyService.allows()`（L48-60 fail-closed 代数实测：rowTenant null/不等→false；admin→租户边界；
  rowDept null/不含→false；rowDevice null/不含→false）→ 映射 `TOOL_DENIED_SCOPE`。
- 设备轴：`PermissionScope.deviceIds` 精确命中或 `"ALL"` 哨兵（SENTINEL=L28 实测）——这是 scope
  既有代数元，非新逻辑。
**唯一显式裁决（D10，登记偏差表）**：词面轨静态语料的 `KnowledgeChunk` 无租户归因字段
（record 9 字段实测：documentId/documentVersion/chunkId/title/sourceType/section/page/pageNumbers/excerpt/url）。
`KnowledgeManualSearchAdapter` 命中过滤规则＝"归因三列全 null→公共教学语料，声明性放行（catalog
`permissionRule` 与本文件双标注，非静默）；任一归因非 null→`requireDocumentVisible` 逐命中判定"。
该规则是**数据源可用性语义**（无归因记录≠越权记录），不引入第二套租户布尔代数。T-P05 反例用
mock 注入带归因命中（tenantId=T-B）验证过滤与 LEAK=0。结论：YES。

## Q4 跨租户场景响应是否与"资源不存在"同型（不泄露存在性）？

`TOOL_DENIED_SCOPE` 响应文案固定 `"无权访问该资源"`（对齐 AccessGuard.requireDocumentVisible 的
"无权访问该文档"形态，msg 不含 deviceId/documentId 回显、不含"存在/不存在"断言）；
拒绝响应 `items=[]`、`resultCount=0`——与 `TOOL_EMPTY`（items=[]、resultCount=0）在**数据负载面同型**，
仅 reasonCode 不同（机器码必须可区分，KP5 三分码要求；存在性信息泄漏判定基准＝数据面零出栈）。
台账记录 DENIED 留痕（KP4）。结论：YES。

## Q5 风险分级依据？R2 额外约束体现在哪一码？

- R1（search_fault_manual/query_spare_part）：静态/无数据面、无跨租户资源标识——但 R1 仍过
  G1–G4 全部门禁（分级只影响审计强度与数据轴，不影响门禁完整性）。
- R2（get_device_status/query_ticket）：入参含设备标识/工单业务标识，跨租户敏感 → 额外约束三处：
  ① `maxResultItems` 收紧（5，硬上界 20）；② 设备轴必须 `deviceIds` 精确命中或 ALL（Q3），
  无命中即 `TOOL_DENIED_SCOPE`（R1 工具无此轴）；③ 台账 `targetRef` 只存 SHA256 摘要（R1 文档
  类 targetRef 可存 documentId 脱敏前缀）。分级依据=入参可寻址面+数据面敏感度（矩阵 `riskRationale` 列）。结论：YES。

## Q6 超时上界与总预算如何与 response-timeout 30s/stream-total-timeout 180s 相容？为何不重试？

yml L252-258 实测：`connect-timeout 5s / response-timeout 30s / total-deadline 90s / stream-total-timeout 180s`。
工具链预算 10000ms ≤ response-timeout 的 1/3（30s/3=10s，恰好为界，任务书 KP8 口径成立）；
单工具默认 3000ms ≤ 链预算；配置校验 `ToolProperties.requireValid()` 强制 timeout≤10000、
budget≤10000，越界启动失败（对齐 RerankConfiguration `properties.requireValid()` 先例）。
不重试理由：① rerank 远程轨既有口径 `retry-max-attempts:1`（F15 实测）；② 重试放大链预算与
工具幻觉循环风险；③ 超时语义独立为 `TOOL_TIMEOUT`，禁吞成 EMPTY（KP5/H8）。
实现：`CompletableFuture.get(timeoutMillis)`，超时 `cancel(true)`，台账 `remoteCalled=false`。结论：YES。

## Q7 审计字段是否覆盖 KP6 且不含敏感原文？与 AdminAuditRow 映射是否写明？

`ToolCallLedgerEntry` 按任务书 §6.6 逐列为准 **21 字段**（§6.1"19 字段"与 §6.6 列表 21 列冲突，
登记偏差 D9，取枚举清单为准）。无原文字段：参数面仅 `argsSha256+paramCount`；资源面仅
`targetRef`（sha256 摘要，KP6）。映射表（F19 AdminAuditRow 10 字段实测对齐）：

| AdminAuditRow | ToolCallLedgerEntry | 说明 |
|---|---|---|
| actorUserId/tenantId/role/action/requestId | 同名 | 跨面口径可核对 |
| targetDocumentId | targetRef | 泛化为摘要化资源引用 |
| version | catalogVersion | 契约版本 |
| result | status | 三态→七态超集 |
| reasonCode | reasonCode | 同名同义 |
| createdAt | ts | long 毫秒 |
| （无） | traceId/argsSha256/paramCount/permissionDecision/resultCount/elapsedMillis/timeoutMillis/remoteCalled/sideEffect/riskLevel | 工具面新增维度 |

落 JSONL 不写 `d45_admin_audit`（D7/O-13 规避，AdminAuditRepository L42 物理删除实测在册）。结论：YES。

## Q8 零写面如何在注册期（而非运行期）结构性保证？

三重结构保证：① `ToolCatalog` 构造期遍历 catalog，凡 `riskLevel=R3_WRITE_FORBIDDEN` 或
`sideEffect=DB_WRITE` 条目 → 加载即抛 `IllegalStateException`（目录不合法=服务不起，运行期
不可能有 R3 实例）；② `ToolAssemblyConfiguration` 仅装配 4 个只读端口 Bean，无写端口类存在
（`com.zl.d45.tool` 包内零 Repository/写方法——H3 由代码面+`ToolRiskGateTest` 双守）；
③ web 面仅 2 个 GET（catalog/schema）+1 个只读 POST invoke（`allow-write=false` 常量锁定，
且 invoke 路径不映射任何写服务方法）。模型请求 `close_ticket`→未注册→`TOOL_UNKNOWN`；
名字命中写动词黑名单（create/update/delete/close/reset/modify/enable/disable/sync/retry）→
`TOOL_SIDE_EFFECT_FORBIDDEN`（T-P09 双分支）。结论：YES。

## Q9 与 ToolCallingAutoConfiguration 默认装配是否冲突？

实测（非臆断）：`spring-ai-autoconfigure-model-deepseek` pom 传递含 `spring-ai-autoconfigure-model-tool`
（留痕 C3），运行时闭包内有 `ToolCallingAutoConfiguration`。其装配语义为**条件式**：仅当容器存在
`ToolCallback`/`ToolCallbackProvider` Bean 时参与工具执行链；本轮 `ToolAssemblyConfiguration` 默认
`app.tool.enabled=false`（对齐 `app.rerank.enabled` 默认关范式），**关闭态零新 Bean→零行为差异**。
验证方式=本轮回归双口径全跑（既有 26 类结果不劣化即无副作用实证，G-7）+默认启动冒烟。
不做显式排除（无需 A1）：工具面走自有 `ToolInvokeService` 独立装配，不经 ChatClient 挂载（D6），
autoconfiguration 无可观察副作用面。结论：YES（以 G-7 回归实证收口）。

## Q10 mock 轨如何证明"零外呼"？

三重证据：① 台账 `remoteCalled=false` 全量（4 端口本轮实现均无网络出栈：语料=classpath、
会话=内存、Disabled 系=常量返回；G-5 正则扫台账全行断言）；② 4 个适配器实现类 grep 零
`RestTemplate/WebClient/HttpClient/dashscope/base_url`（verify 留痕）；③ surefire 既有钉死
`AI_MODE=mock`+无效 key（pom L226/232/244/245 实测），任何外呼必然鉴权失败产生 ERROR 痕迹。结论：YES。

## Q11 @Tool 生成 schema 与手写 JSON Schema 的一致性由哪条测试守门？

`ToolSchemaContractTest`：对每个适配器 `@Tool` 标注方法经
`MethodToolCallbackProvider.builder().toolObjects(...)` 生成 `ToolCallback`，取
`getToolDefinition().inputSchema()` 解析 `properties/required/additionalProperties`，与
`classpath:tool-catalog/schema/*.json` 双向断言字段集相等（G-3）；同时断言 `@Tool.name()`
与 catalog `toolName` 逐字一致、工具数=4。任何一侧改字段不改另一侧→该测试红。结论：YES。

## Q12 本轮不实现项如何标注"未实现"而非"静默省略"？

显式三处：① catalog 每工具 `dataAvailability` 字段（REAL/SESSION_SCOPED/UNAVAILABLE×2）+
`implementationNote` 中文标注；② 矩阵 JSON `notImplemented` 数组（设备主数据、工单持久化、
备件结构化、真实模型轨、审计落库——对应 N1/N2/N6）；③ D45-02 文档"已验证/未验证边界表"
+ state 文件 NOT_RUN 明细（KP9 真实模型调用=NOT RUN，挂 O-10 同批）。结论：YES。

---

## E1/E2 门禁结论

- **E1：12/12 全 YES**，无"待定/TBD"字段 → **E2 零未决** → 允许进入编码。
- 评审期新增偏差（登记 §5 追记表，禁改原表）：
  - **D9**：`ToolCallLedgerEntry` 字段数——§6.1 写"19 字段"，§6.6 逐列枚举=**21 列**。裁决：以逐列枚举为准（21 列），两处均出自任务书，取具体侧。
  - **D10**：词面轨语料命中无归因字段 → 公共语料"归因全 null 显式放行"裁决（Q3 全文），非第二套权限代数。
  - **D11**：§6.1 计数预估"主 18–20 类"——实际文件数含 port/model 视图+入参 record 共 ~25 个 .java，全部落在白名单目录 `com.zl.d45.tool.**` 内，无越界；预估口径为"类族"，不构成约束违反，登记说明。

## §6 编码期追记（R01 终态，2026-11-28；原表禁改，此处追加）

  - **D12**：§6.5 矩阵"列固定"19 项中"超时默认/上界"为合写一格，实现拆 `timeoutDefaultMillis`+`timeoutMaxMillis`=**20 列**（columnOrder 实测 20）。裁决：拆分表达更精确，且逐行两值独立可核（默认 3000/上界 10000），取 20 列。与 D9（19→21）同族"合写列拆分"偏差。
  - **D13**：§6.5 `是否需授权` 列语义收敛=**本轮新授权需求状态**（中文口径："否"/"建表需授权（D46 N1）"），非"运行期是否过身份门"——运行期无豁免面由 `身份要求` 列承载（4 行恒含 AccessGuard.require）。测试断言按此双列分工。
  - **D14**：P0 复证 **F04 记录修正**——Spring AI 1.1.8 `@ToolParam` 实测成员=`description`/`required`（**无 `name()`**）。原 javap 留痕错误，编译失败实证。设计影响：参数名显式化防线转移到 `-parameters` 编译旗标（本模块实测开启 `[debug parameters release 21]`）。契约六件套与适配器注解已按实形对齐。
  - **D15**：F04"零新增依赖全内置"仅**注解面**成立——`MethodToolCallbackProvider` 运行时 schema 生成需 `com.github.victools:jsonschema-generator`，本地 m2 无该件（NoClassDefFoundError 实证）。本轮 G-3 改纯反射三方对账等价达成；D46 真实模型轮挂 ChatClient 前为**阻断前置**（登记 I-02）。
- R01 执行结果指针：`evidence/regression/regression-R01.md`（187 run，tool 36/36）、`evidence/verify/gates-G1-G8.md`（G-8 CONDITIONAL PASS）、`evidence/iteration_records/d45-r01-fix-log.md`（C1–C6 契约漂移修复全留痕）。
