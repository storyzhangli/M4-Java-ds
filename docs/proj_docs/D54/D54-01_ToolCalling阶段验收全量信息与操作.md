# D54-01　Tool Calling 阶段验收：全量信息与操作

> 项目迭代：**D54 工单草稿与幂等键之后的 Tool Calling 阶段验收**（主题：把 D51/D53 建好的
> 工具治理面**桥接进 Spring AI 1.1.8 的 Tool Calling 回路**，并做阶段验收）。
> 定性：**最小桥接 + 验收**（任务书 D-01 乙）。判据件、演示件、证据件均在本文末尾索引。
> 全程简体中文；英文缩写首次出现给全称与中文解释。

## 1 概述：本代到底验收了什么

### 1.1 起点事实（骨架基线，实扫）

| 事实 | 实测值 | 取证 |
|---|---|---|
| 基线提交 | `cb903bd`「D54 项目基础骨架」，branch `master`，porcelain 0 | `docs\evidence\D54\scan\baseline.md` §1 |
| 主源规模 | **437** 个 `.java` | 同上 §2 |
| 测试规模 | **0** 个 `.java`、**0** 个 `@Test` | 同上 §2 |
| Spring AI Tool Calling 挂载面 | **0**：全仓 `ToolCallback` 实现 0 件、`ToolCallbackProvider` 0 件、`.tools(`/`toolNames(` 0 处 | 任务书 §3 F01（本代复核成立） |

**结论先行**：D45–D53 九代建的是"**可被调用的工具**"（HTTP 面 `POST /api/v1/tools/invoke`
+ 四道门 + 三轴 + 双账），**不是"模型自己会调的工具"**。本代是这条治理面第一次
被接到模型侧回路上的**验收代**，因此交付权重在"证明接得对、没走后门"，而非功能新增。

### 1.2 本代交付一览

| 类别 | 对象 | 规模（实测） |
|---|---|---|
| 桥接新增（主源） | `tool\callback\CatalogBackedToolCallback.java` | 17191 B |
| | `tool\callback\CatalogToolCallbackProvider.java` | 9782 B |
| | `tool\config\ToolCallbackConfiguration.java` | 本代新增装配 |
| 守卫改造 | `tool\config\ToolRegistrationGuard.java` | 21572 B / 388 行（五方 → **第六方** + Disabled 抢注守卫 + 四不变量） |
| 注入点 | `service\DeepSeekAiChatService.java` | 20959 B / 449 行（`:397 buildModelOptions()` 唯一注入点） |
| 配置 | `resources\application.yml` | 29470 B / 476 行（新增 2 键） |
| E2E 承载 | `e2e\E2eScenario.java` / `e2e\E2eScenarioRunner.java` | 枚举个数 12 → **18**；Runner 补 notRun 分支 |
| 测试族 | 11 件移植 + 5 件新建 | **320 例**（移植 215 + 本代 105），0 失败 0 错误 |
| 验收判据 | §15 十八条 | **16 PASS / 2 PARTIAL / 0 FAIL**，见 `verify\acceptance-checklist.md` |

## 2 架构

### 2.1 模型面挂载与治理回路

```mermaid
graph TD
  M["DeepSeekChatOptions (spring-ai-deepseek 1.1.8)"] -->|"toolCallbacks(7)"| TCM["DefaultToolCallingManager"]
  TCM -->|"call(String json, ToolContext)"| CB["CatalogBackedToolCallback"]
  CB -->|"ToolInvocationRequest"| SVC["ToolInvokeService.invoke()"]
  SVC --> G1["G1 契约门 ToolCatalog"]
  G1 --> G2["G2 预算门 ToolBudgetDecision"]
  G2 --> G3["G3 身份/权限门 AccessGuard"]
  G3 --> G4["G4 参数门 schema 白名单"]
  G4 --> PT["ToolPortExecutor (7 枚 backingPort)"]
  SVC --> LD["21 列台账 tool-ledger.jsonl"]
  SVC --> ER["执行记录账 ToolExecutionRecord"]
  CB --> VM["ToolRegistrationGuard 第六方 verifyMount()"]
  HTTP["POST /api/v1/tools/invoke"] --> SVC
  APV["POST /api/v1/ticket-drafts/{draftId}/approval"] --> APPS["TicketApprovalService"]
```

**要点**：HTTP 面与模型面**共用同一个 `ToolInvokeService`**（不是两条实现），
所以"模型面出现的码"必然与 HTTP 面**同源同值**——本代用 `T-K2-1c` 直调
`service.invoke()` 逐字比对证成该命题，而不是靠"看起来一样"。

### 2.2 六个（实为七个）模型出口与注入位置

`DeepSeekAiChatService` 有 **4 处同步出口直接 `chatModel.call(prompt)`、完全不经
`ChatClient`**（`:117`/`:165`/`:216`/`:244`）。只挂 `ChatClient.builder` 会静默漏掉
同步链，症状是"流式能调工具、同步不能"——这是任务书 §13 死路 20 的实测形态。

因此注入点选在 **options 的唯一产地** `buildModelOptions()`（`:397`），一处改动覆盖
4 个带 options 的出口；3 个（实为 4 个，见 §8 缺口 G-02）无 options 出口
**有意保持零工具**，由 T-L 负向断言钉死，防止"顺手全挂"变成第二权威。

## 3 原理：为什么必须是这三件，而不是一行接通

### 3.1 最省事的写法为什么是假绿

`ToolCallbacks.from(adapterBean)`（`org.springframework.ai.support.ToolCallbacks`）一行即可
让模型"能调工具"，但它是**按 bean 反射推导 schema 并直调 `@Tool` 方法体**——
`Disabled*Adapter` 的 `createDraft()` 方法体直连仓储，**四道门、预算、三轴、双账全部旁路**。
表现是"测试全绿、模型能调"，实际是把九代治理面绕空。故本代：

1. 明禁 `ToolCallbacks.from(...)`、`toolNames(...)`、`.tools(Object...)` 三种字符串/反射式挂载
   （I10/T-L 双向断言在册）；
2. schema 一律取 `tool-catalog\schema\*.json` **原文字节**，并断言
   `ToolCatalogLoader.sha256Hex(原文) == catalog.schemaSha256(name)`，杜绝"第二份 schema"。

### 3.2 桥接件必须承担的四件事

| 责任 | 实现口径 |
|---|---|
| 契约一致 | 构造期用 catalog 的 `catalogVersion`/`schemaSha256` 自检；不一致直接抛 `TOOL_BRIDGE_INVALID` |
| 入参收敛 | `call(String json)` 解析后**只把 catalog `allowedFields` 白名单内字段**投给 `service.invoke()`，未知键丢弃并计数 |
| 结构化回执 | 视图键固定 `toolName,status,reasonCode,message,items,totalCount,elapsedMillis,timeoutMillis,budgetGate,perTurn`（`traceId/requestId` 仅在 auditEntry 非空时外显）；**永不 throw**（裁决九 B1），使 `throw-exception-on-error` 的异常回喂路径保持关闭 |
| 链轴可观测 | provider 记 `Hop(ts, chainId, seq, toolName, status, reasonCode, traceId, requestId, elapsedMillis)`，`HOP_CAP=512`，供"回看序列"取证 |

### 3.3 身份传递：实测推翻任务书假设的一处

任务书 §4 裁决二把"回调线程 == 调用方线程"当作预期。实测：端口跑在
`ToolInvokeService` 的**虚拟线程执行器**上（`:103-104 newVirtualThreadPerTaskExecutor`），
端口线程名实测为**空串**；身份是在 invoke 入口线程（`:265`）取 ThreadLocal，再由
snapshot/restore 下传。所以"回调与调用方同一身份"的**真证据是链轴**（`beginChain` 写、
回调内 `currentChainId` 读回同值），不是线程号。据此 D-08 定案为
「甲案成立，但根因是 service 内部传递」，**未改回调签名**（乙案不需启动）。

### 3.4 口径更正（申报，不改生产码）

1. **`attemptCount` 不外显于模型面视图**：`view()` 恒不写该键，且
   `ToolCallLedgerEntry`（21 组件）无此字段——"四门即拒、端口结构上未调用"可证。
   §5 的 `attemptCount=1` 判定因此落在**执行记录面** `ToolExecutionRecord#attemptCount`
   （实测 =1）。把不可观测量写成观测量是 L0 违例，故本代在桥接件注释、
   报告 `boundaries` 与本档同时申报。
2. **链轴不是 traceId**：任务书写"同 traceId 串 4 步"。实测每次 invoke 自造
   `newId()` 作 traceId（`:194/195`），`ToolInvocationRequest` 只有 4 组件、
   无法注入 requestId ⇒ "requestId 由本轮 traceId 派生"在现契约下**不可达**。
   本代改用 **chainId** 作链轴，并把"单跳内 台账行 ↔ 执行记录行 同 traceId"
   作为逐字成立的强断言（T-F/H-3）。
3. **S14 判据与矩阵 v7 冲突**：`create_ticket_draft` 的 `identityRequirement` 只有
   `AccessGuard.require`（**无 requireAdmin**），且 `forbiddenResultCodes` 含
   `TOOL_DENIED_ROLE` ⇒ "非 ADMIN 触发写面必拒"在契约上不成立。S14 判定改取
   CONTEXT/ROLE/SCOPE 三支（全绿），`E2eScenario.java` 的 S14 枚举文案仍是旧措辞
   （是否改写属自撰件决定，列为待拍板）。
4. **超时判定权威在 catalog 声明**：三枚读面 `timeoutMillis=3000`；`app.tool`
   的全局 200ms **压不过** spec 声明值（首跑 900ms 睡眠实测落 OK）。A15 夹具据此
   改 sleep 4200ms + props 5000ms 才得到真 TIMEOUT。

## 4 核心实现要点（可核对，不贴大段自撰码）

| 位置 | 关键事实 |
|---|---|
| `CatalogBackedToolCallback#getToolDefinition` | `new DefaultToolDefinition(spec.toolName(), spec.description(), 原文字节)`——**公开三参构造器**，零反射（U1 由 `javap` 定案） |
| `CatalogBackedToolCallback#call` | `call(String)` 与 `call(String, ToolContext)` 两版都转投 `service.invoke(ToolInvocationRequest)`；后者读 `ToolContext` 只为对齐框架 default 语义，**身份不靠它传递**（见 §3.3） |
| `CatalogToolCallbackProvider` | `getToolCallbacks()` 名集 == catalog 名集；`lastChainId()` / `hopsOf(chainId)` / `hopsOfCurrentChain()` / `callbackOf(name)` 为取证面 |
| `ToolCallbackConfiguration` | 单条 `@ConditionalOnProperty(prefix="app.tool", name={"enabled","model-facing"}, havingValue="true")`——**同处双条件，不可拆成两条注解**（同处重复写不可靠，实测） |
| `ToolRegistrationGuard` | `implements SmartInitializingSingleton`（`:53`）→ `afterSingletonsInstantiated()`（`:87`）→ `verifyMount()`（`:235` 起）抛 `TOOL_MOUNT_INVALID`；四不变量：直挂 Bean 非零 / Disabled 降级件被装配 / 非桥接 provider / 开关与投放互锁 + 名集全等 |
| `DeepSeekAiChatService` | `@Autowired(required=false) setModelFacingToolCallbacks(...)` + `isModelFacingMounted()`；provider 为 null 时 `buildModelOptions()` **逐字返回改造前表达式**（这是 §15-1"零差异"的构造基础） |
| `application.yml` | `app.tool.model-facing: ${APP_TOOL_MODEL_FACING:false}`；`spring.ai.tools.throw-exception-on-error: true`（写死非占位符，位置在 `spring:` 与 `app:` 段之间，测试断言该位置） |

**守卫日志行（真进程原文，节选）**：

```
tool_model_facing_mount modelFacing=false providerCount=0 mounted=[] callbackBeans=0 disabledAdapterBeans=[]
tool_model_facing_mount modelFacing=true providerCount=1 mounted=[query_spare_part, get_ticket_detail, ...]
```

第二枚非桥接 provider 的炸因原文（`startup\second-provider-rejected.txt`）：
`TOOL_MOUNT_INVALID: 容器内存在非桥接 provider ...（I10/T-L 负向）`。

## 5 执行流程：一次对话请求（桩模型 STUB 实测）

1. 调用 `chat(ChatInvocation, ThinkingSettings)` → `:211` 构造 `new Prompt(messages, buildModelOptions(model))`；
2. `buildModelOptions()` 在 `model-facing=true` 时挂 7 枚回调 → `:216 chatModel.call(prompt)`；
3. 框架发现响应含 tool_calls → `DefaultToolCallingManager.executeToolCalls()`；
4. 按 name 命中 `CatalogBackedToolCallback` → 解析 JSON → 白名单裁剪 → `service.invoke()`；
5. `invoke()`：catalogVersion 一致性（`:208-215`）→ 写面双保险（`:232/237`）→ G2 取许可
   （`:245`，**预算拒发生在这里，端口零调用**）→ G3 身份 → G4 参数 → 端口（虚拟线程）；
6. 双账落行：21 列台账 + 执行记录账，同 traceId；provider 记 hop（chainId/seq）；
7. 回执 JSON 作为 `ToolResponseMessage` 回喂模型，进入下一轮；
8. 4 跳链尾 `create_ticket_draft` 落 `PENDING_APPROVAL`，`attemptCount=1`（执行记录面）；
9. **链上无任何审批出口**——批准必须走 HTTP 面 `POST /api/v1/ticket-drafts/{draftId}/approval`，
   真库实测该草稿 `approvalRows=0`（镜头 6，I6）。

拒绝路径（实测）：无身份 → 端口零调用 + **台账 0 行** + 模型面回执无 traceId 键
（登记缺口 G-01，属前代既有行为，本代不改生产码，测试钉住现状）；
有身份越权 → 台账有行、`DENIED`、预算 `permissionDecision=ALLOW` 与拒绝并存（`:298`）。

## 6 配置与开关

| 键 | 默认 | 作用 | 本代取证 |
|---|---|---|---|
| `app.tool.enabled` | `${APP_TOOL_ENABLED:false}` | 治理链总闸（前代在册） | SMOKE-6 互锁 |
| **`app.tool.model-facing`** | `${APP_TOOL_MODEL_FACING:false}` | **本代新增**：是否把桥接回调投给模型 | SMOKE-1/2 两臂 |
| **`spring.ai.tools.throw-exception-on-error`** | 本代写死 `true` | 框架异常处理开关（框架默认 false） | T-K1-1 断言在册与位置 |
| `app.tool.max-attempts` | 1（默认档） | 尝试上限；越界值启动即炸 | SMOKE-3 |
| `app.ai.mode` | `mock` | `mock`/`deepseek`，`@Pattern` 校验 | SMOKE-4 缺 key 必炸 |
| `APP_LOG_HOME` | logback 变量 | **只能**用 JVM 系统属性或环境变量注入 | 实测 `--APP_LOG_HOME=` 无效 |

**互锁不变量**：`model-facing=true` 且 `enabled=false` ⇒ 整链缺席（不静默挂工具）；
不等式关系不因本代改动而变（yml 注释成文）。

## 7 验证方法与结果

| 层 | 手段 | 结果 |
|---|---|---|
| P-1 单元/静态 | 守卫 42 + 回调 33 + 桩端到端 17 | 全绿；含 T-K/T-L 双向断言 |
| P-2 装配/启动 | `ModelFacingSmokeTest` **7 臂真容器**（3 枚必炸负向） | 全绿；炸因逐字入证据 |
| P-3 真库 | MySQL 9.7.0-commercial `ai_db`，三臂 + 六场景判定 + A15 WARN | 6/6 绿；S13–S18 **PASS=6 / FAIL=0** |
| 全量 | `mvn -o test` 终版 `full-run4.log`（203849 B，2026-12-08，晚于全部测试侧补丁） | **320 例，0 失败 0 错误 0 跳过，BUILD SUCCESS**；日志与 XML 双口径同为 320 |
| 前代回归 | D53 族 11 件机械移植（`port-d53-tests.ps1`） | 215 例全绿（**不复用 D53 历史数字**） |

关键实测件：

- `verify\e2e-toolcalling-report.json`：`E2eReportWriter` 产出，UTF-8 无 BOM，
  `summary={"PASS":6,"FAIL":0,"BLOCKED":0,"NOT_RUN":0}`，`boundaries` 6 条申报；
- `chain\chain-trace.jsonl`：4 跳链账（chainId/seq/toolName/status/reasonCode/traceId）；
- `db\db-recon.txt`：`SELECT COUNT(*)` 前后值与 draftId 逐轮对账；
- `observability\late-completion-warn.log`：**D53 遗留 B 结项**——真 JVM 打出
  `tool_port_late_completion` WARN 且 `portLateCompletionTotal()=1`；
- `startup\u12-default-options.txt`：**U12 结案**——真 `DeepSeekChatModel.getDefaultOptions()`
  的 toolCallbacks/toolNames 均为空（离线取值，零网络）；
- `scan\dep-tree-full.txt`：17508 B，逐字含 `spring-ai-autoconfigure-model-tool:jar:1.1.8:compile`。

## 8 已知边界、缺口与风险

### 8.1 缺口（本代如实登记，未粉饰）

| 编号 | 内容 | 状态 |
|---|---|---|
| **G-01** | 无身份拒绝**不写 21 列台账、不写执行记录**（实测 0 行），模型面回执亦无 traceId 键 | 前代既有行为；本代测试钉住现状并申报，未改生产码（属 L1 面） |
| **G-02** | 模型出口实为 **7 个**（任务书 §17.2 记 6 个）：漏 `streamChat(ChatInvocation)`（`:185`）；该出口的"零工具"未被断言（桩模型不实现 `stream(Prompt)`） | 待补：需流式桩或真容器臂 |
| **G-03** | 审批**原子性本体 NOT RUN**：测试直 new `TicketApprovalWriter`，`@Transactional` 无 Spring 代理 | 建议 D55 以 `@SpringBootTest` 承接 |
| **G-04** | 本轮唯一红→绿根因是**跨连接可见性**：多连接手工装配下重放臂读不到前一条连接刚提交的行，二次 INSERT 撞 `uk_two_ticket_approval_id`（`full-run1.log` 原文） | 已用 `approvalServiceShared()`（单连接，对齐生产事务语义）修复测试口径；多连接口径保留以持续暴露边界 |

### 8.2 夹具与库面残留（须用户处置）

- 夹具 `faultCode` 固定 + `draftId` 由幂等键确定性派生 ⇒ 跨轮同轴；
  `cleanupFixtureDrafts()` 只删 `two_ticket_draft`，**不删 `two_ticket_approval`**
  （本代未获授权对该表 DML）⇒ 表内 20 行为历轮累积。修法是夹具码与台账文件名带
  `RUN_TAG` 运行位，本代已实施。
- `docs\temp_docs\D54\` **一个文件都没删**（含 24 个补丁脚本与 30+ 份 mvn 日志失败史），
  交用户自行决定；`logs\D54\` 内约 411 KB 的 M3 残留同理由用户自决。

### 8.3 遗留（沿用前代在册，本代零动作）

`catalog.module` 错值、matrix v7→v8、`d53.e2e.*` 死配置、`ToolStatus.java:25`/
`ToolReasonCode.java:20` 注释扩写、明文凭据在册形态、`logback-spring.xml:11`
`LOG_HOME` 默认指他仓、`chainBudgetMillis` 声明未接线、HTTP 面真实身份端到端、
工具审计落库等（后三项在 matrix `notImplemented` 12 条在册清单内）。

### 8.4 待用户拍板 / 追认（7 条）

1. **`E2eScenarioRunner.java` 连带改动是否追认**（§17.4 未列；不追认则回退 S13–S18 扩枚，
   §15-5 降为 PARTIAL）；
2. chainId 替代"requestId 由本轮 traceId 派生"的口径是否接受（要真做链轴注入须授权改
   `ToolInvocationRequest`/`invoke()` 签名，L1 面）；
3. 是否授权把 `E2eScenario.java` 的 S14 枚举文案改为与 matrix v7 一致（本代文件，可改）；
4. 真模型演示臂（D-05）是否改判甲并提供 `AI_API_KEY`（会产生外呼与费用）；
5. 审批表残留行的清理是否授权（DML，逐项）；
6. `logs\D54\` 的 M3 跨仓残留与 `temp_docs` 是否由用户删除；
7. G-02 的第 7 出口断言是否纳入 D55 范围。

## 9 证据与文件索引

```
docs\proj_docs\D54\
  D54-01_ToolCalling阶段验收全量信息与操作.md      ← 本件
  D54-02_ToolCalling验收实践指南与演示脚本手册.md   ← 实践/排坑/演示/附录
docs\evidence\D54\
  scan\        baseline.md, dep-tree-full.txt
  test\        surefire-summary.md
  startup\     mount-log-line.txt, second-provider-rejected.txt, u12-default-options.txt
  db\          db-recon.txt, approval-literal-gate.txt, approval-ledger-<RUN_TAG>.jsonl
  chain\       chain-trace.jsonl, negative-empty.jsonl, negative-fault-model-face.jsonl
  observability\ late-completion-warn.log
  demo\        step1..4.json, stub-tool-calls-raw.json, transcript.md
  verify\      e2e-toolcalling-report.json, s13..s18-*.json, scenario-summary.txt,
               catalog-appendix.md, acceptance-checklist.md
  git\         porcelain-after.txt, tracked-temp-docs.txt
docs\temp_docs\D54\   任务书 + 扫描留痕 + 24 个补丁/探针脚本 + 30+ 份 mvn 日志（含失败史）
logs\D54\D54-access.log  真进程日志（含 tool_model_facing_mount 行）
```

外部引用（版本敏感结论来源）：

- 《Spring AI 1.1.8 Reference – Tool Calling | Spring AI 工具调用参考》：
  https://docs.spring.io/spring-ai/reference/api/tools.html
- 《Spring AI 1.1.8 API – org.springframework.ai.tool.ToolCallback | 工具回调接口》：
  本机 jar `D:\SoftwareInstall\Apache\repository\org\springframework\ai\spring-ai-model\1.1.8\`
  经 `javap -public` 实证（§17.1 表），在线同版本文档地址未能逐条核验，标注**无法确认**。

## 10 记忆简语（本代）

```
一【先定性再动手】ToolCallback=0 / .tools(=0 / 同步链 4 处不经 ChatClient
   → 九代建的是"可调用"，不是"模型自己调"
二【省事即假绿】ToolCallbacks.from(bean) 一行接通 = 四门/预算/双账全旁路
三【权威只认 catalog】schema 取原文字节 + SHA 自检；挂载名集全等；第六方启动即炸
四【注入选 options 产地】buildModelOptions() 一处覆盖 4 出口；无 options 出口有意留空
五【线程假设会翻车】端口在虚拟线程，身份靠入口快照下传；链轴 = chainId 不是 traceId
六【不可观测量不写断言】attemptCount 在模型面不外显 → 判定落执行记录面
七【残行会伪造缺陷】幂等键确定性派生 + 只追加载体未清 → 首裁读成 201、改判读成 SUCCESS
八【跨连接看不见】测试直 new 丢 @Transactional → 重放臂撞唯一键；单连接口径对齐生产
九【演示分两臂】桩 STUB 进 CI 零外呼；真模型 NOT RUN，禁写成已跑；录屏由你录
十【终点是待审批】链上任何自动 APPROVED = 违需求；镜头 6 用真库 approvalRows=0 证
```
