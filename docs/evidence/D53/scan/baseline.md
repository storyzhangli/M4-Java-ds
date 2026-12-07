# D53 A1 · 开工基线复扫（实测，未沿用上代数字）

执行轮第 1 批（2026-12-07）。方法：只读 PowerShell（`Select-String -CaseSensitive`、`[IO.File]::ReadAllText/ReadAllLines`）+ `mvn dependency:tree -o`。
计数口径：行数＝LF 计数＋1；枚举行＝**去 javadoc 后逐行读原文并检查末位行分隔符**（任务书 §13-2 明令禁纯正则，本件同时记录正则产物的错值以自证）。

## 1 Git 与规模

| 项 | 实测 |
|---|---|
| 分支 / HEAD | `master` / `8cfa00e49fd3509965aa32bd48706565d6ab49ad`（`D53 项目基础骨架`）——与任务书基线一致 |
| 提交链 | `8cfa00e` ← `23fa0b7`（D52 迭代）← `af560b7`（D52 骨架）← `059fdd9`（D51 迭代）← `9f2e7e7` ← `85aab75`（D50） |
| `git status --porcelain` | **0 行**（开工前） |
| main java | **432** 件 |
| test java / `@Test` | **0 件 / 0 例**（测试资产断代第 4 次复现，与 C03 一致） |
| test resources | 5 件（`application-tool.yml` 1454 B、`-draft.yml` 1522、`-e2e.yml` 1213、`-experiment.yml` 1123、`-test.yml` 1336） |
| 输出目录 | `proj_docs\D53`=不存在、`evidence\D53`=不存在、`temp_docs\D53`=**存在**（任务书两份件）、`logs\D53`=不存在 → 本件已创建前三者 |

## 2 `tool\` 包实测分布（80 件）

`adapter`8 / `approval`6 / `audit`4 / `config`6 / `draft`13（含 `mapper`2）/ `port`27（含 `port\model`15）/ `spare`1 / `web`2 / **根级 13**。

根级 13 件清单：`ToolArgumentValidator, ToolCallContext, ToolCatalog, ToolCatalogLoader, ToolCatalogService, ToolDefinitionSpec, ToolExecutionResult, ToolInvocationRequest, ToolInvokeService, ToolReasonCode, ToolRiskLevel, ToolSideEffect, ToolStatus`。

关键件行数（实测）：`ToolInvokeService` 561／30034 B、`config\ToolBudgetGuard` 313／14065、`config\ToolBudgetPolicy` 108／6948、`config\ToolBudgetDecision` 87／4819、`config\ToolRegistrationGuard` 187／9407、`config\ToolAssemblyConfiguration` 374／19381、`config\ToolProperties` 199／11217、`audit\ToolCallLedgerEntry` 64／2148、`ToolExecutionResult` 51、`common\ResultCode` 94／4283。全部 **CRLF=0（LF）**。

## 3 与任务书 F 表的偏差（7 项，逐条给依据）

| 编号 | 任务书口径 | 实测 | 判定 |
|---|---|---|---|
| **D53-R01** | C02「根级 11」，子包合计 78 | 根级 **13**，合计 **80** 自洽（总数与任务书一致，分布不同） | 分布口径偏差，不影响结论 |
| **D53-R02** | C20「主 yml 458 行规模」 | **412 行**；`app.tool` 段实测 **L400-411、5 键**（`enabled/allow-write/write-allowed-tools/ticket-draft-window-millis/ticket-approval-ttl-millis`），L384-399 为三闸+第四闸注释 | F43 结论成立，行数偏差 |
| **D53-R03** | §2 引用 `ToolBudgetGuard.java:135-171` 等未带包路径 | 四件实际在 `tool\config\`，按 `tool\` 直定位 **0 命中** | 定位补正（后续引用一律带全路径） |
| **D53-R04** | F24「pom 无 spring-retry」 | **成立**；pom 实测 251 行／11365 B／LF，`artifactId` 27 个，plugin 仅 `maven-dependency-plugin` + `maven-surefire-plugin`（**无 spring-boot-maven-plugin** → 冒烟须真 `java` 进程，D51-A06 同型教训继承），surefire 经 `systemPropertyVariables` 桥接 `spring.profiles.active=${surefire.spring.profile}`（pom L220-223） | 继承 D51 结论 |
| **D53-R05** | C13 只查 catalog 16 键无 `retryPolicy` | catalog 实测 `retryPolicy` **1 处**（值 `"NONE"`，policy 段）；但 **`permission-side-effect-matrix.json` 含 `retryPolicy` 键 8 处**（L26/52/78/103/129/154/183 + 根级 1），逐行值为「不重试」族文案 | **任务书未覆盖的契约面**（详见 §5 冲突项） |
| **D53-R06** | C13「module」值未记 | catalog `module` = **`D53/D53_WODAIK`**，而实际模块目录为 **`D53/D53_TTLAFR`** → D51 修过的骨架残留错值**第 6 次复发**（本次由 D51 名继承而来） | 见 §5 冲突项 D53-A02 |
| **D53-R07** | Dv6「data 键数注释称 16，实测 11」 | **复测成立**：`ToolInvokeController` `data.put` = **11**，键集 `toolName,status,reasonCode,items,totalCount,elapsedMillis,timeoutMillis,traceId,budgetUsed,budgetLimit,perTurn`（无 `budgetGate`） | Dv6 结论继承，本代须改注释或加断言 |

## 4 F 表复核成立项（抽样逐条验）

| 编号 | 复核结果 |
|---|---|
| F01–F08 超时链 | 全部命中：`WRITE_VERBS` L84、`virtualThreads` L94（`newVirtualThreadPerTaskExecutor`）、`budget` L104（默认 `new ToolBudgetGuard(new ToolProperties())`）、`attachBudgetGuard` L121、`acquire()` L186、`finally release(lease)` L191、`supplyAsync` L265-276（含 restore/finally clear）、`effectiveWaitMillis` 调用 L282／实现 L350-363（下限 1 ms、`identityScoped` 与 `chainBudget<=0` 两路不参与收紧）、`future.get` L284、**`future.cancel(true)` L286 行尾注释原文＝「不重试（KP8，调用计数=1 由 ToolTimeoutTest 断言）」**（本代 A11 扩写对象）、`finish(TIMEOUT,TOOL_TIMEOUT)` L287、`ExecutionException` 分支 L290-300（`AUTH_` 前缀→码表映射；`DataUnavailableException`→UNSUPPORTED/TOOL_DATA_UNAVAILABLE L301-306；其余→ERROR/UPSTREAM L307）、`InterruptedException` L310-311 |
| F09–F13 三轴 | 复核成立：链时 `chainUsed >= chainBudgetMillis` 先判不计（Guard L134-141）、次数 `perTurn = ++window.issuedInvocations` 先计后判（L142-151）、并发 `tryAcquire(acquireWaitMillis)` 失败 → `rollbackCount(window)`（L155-171、L242-254）；Policy L40-57 四组 DEFAULT/MIN/MAX 逐值与 F12 一致（8/1..16、16/1..256、60000/1000..600000、250/0..2000）；`validate()` L83-105 四条含 `acquireWaitMillis >= timeoutMillis` 即炸（L102-105） |
| F14 | `BUDGET_REASON_CODE = "TOOL_TIMEOUT"`（Policy L60）✓；`ToolBudgetDecision` javadoc L15 原文「`budgetGate` 字段与台账 `reasonCode` 组合，不是新码」✓ |
| F15 | record **10 组件**（`admitted, gate, budgetUsed, budgetLimit, perTurn, activeInvocations, maxConcurrent, chainUsedMillis, chainBudgetMillis, identityScoped`）——任务书 §2.2/F15 记「9 组件」**少计 `identityScoped`**（新增偏差 D53-R08）；`rejected()` L67-69 的 `GATE_NONE` 抛 IAE ✓；`NOT_EVALUATED` L51 ✓；`denyMessage()` switch 三轴 ✓ |
| F16 | `gate` 不入 HTTP ✓（键集见 D53-R07） |
| F17 | 台账 21 列 ✓（Entry L13-35 + `toOrderedMap` 21 键）；`ToolExecutionResult` 9 组件 ✓（`toolName,status,reasonCode,items,totalCount,elapsedMillis,timeoutMillis,auditEntry,budget`） |
| F18 | `tool\` 包内重试实施点 **0**，唯一 `retry` 词面＝`WRITE_VERBS` L86 ✓ |
| F20–F23 模型层范式 | `ModelAttemptRetryPolicy extends SimpleRetryPolicy`、`ModelFailureClassifier.classify → (category, httpStatus, retryable, retryAfter)`、`ModelRetryBackOffPolicy`（2^n 退避、优先 Retry-After、clamp maxBackoff）、`ModelCallProperties maxAttempts=2 且 @Min(1)@Max(3)`、`initialBackoff=500ms / maxBackoff=10s` ✓ 全部在位，可直接作对齐范本 |
| F25–F26 注入范式 | `FaultInjectingVectorStore` 判定式 `if (failAddCall > 0 && call == failAddCall) throw new RuntimeException("INJECTED … call #" + call + " (fault-injection, R01)")` + `addCallCount()/deleteCallCount()` 观测口；`@ConditionalOnProperty("app.vector-index.fault-injection.enabled")` + yml `enabled/fail-add-call/fail-delete-call`（env `D53_FAULT_INJECTION_*`）+「0=永不注入，N=第 N 次抛」注释 ✓ |
| F30 装配点 | `ToolAssemblyConfiguration` L62 开关、L81 `isProdProfile`、L204 `@Bean(destroyMethod="shutdown")`、executors `Map.of` 7 键（L219-231）；`ToolRegistrationGuard` `SmartInitializingSingleton` + `attachedGuard()` L95 + 静态 `verify()` L106 五方对账 + **在 `afterSingletonsInstantiated` 现场 new `ToolBudgetGuard` 并 attach（L80-84）** → **本代重试策略与执行记录账的挂载点即此，无需改装配文件** |
| F31–F34 枚举与目录 | `ToolStatus` **7**（L11-29，末位 `ERROR` 无分隔符 → 正则数成 6，**本代再次复现死路 2 形态①**，已用逐行读定案）；`ToolSideEffect` **4**（末位 `DB_WRITE`，正则数成 3）；`ToolRiskLevel` **4**（末位 `R4_WRITE_SCOPED`，正则数成 3）；`ToolReasonCode` **12**（L10-21，末位带 `;`）✓ 与任务书一致 |
| F39 ToolProperties | 现值逐字段读：`enabled=false, timeoutMillis=3000, timeoutMaxMillis=10000, chainBudgetMillis=10000, maxItems=5, ledgerPath="docs/temp_docs/D53/tool-ledger.jsonl", allowWrite=false, writeAllowedTools=[], ticketDraftWindowMillis, ticketApprovalTtlMillis, maxConcurrentInvocations=8, maxInvocationsPerWindow=16, invocationWindowMillis=60000, invocationAcquireWaitMillis=250`；**无任何 retry 预留字段/注释** → **U4 结案：无预留** |
| F40 台账入库债 | `.gitignore` 59 行，含 `/D46/ /D47/ /D48/ /D49/ /D52/` 行；**缺 `/D50/ /D51/ /D53/`**；且实测 `D53\D53_TTLAFR\docs\temp_docs\D53\tool-ledger.jsonl`（6616 B）**已在版本库内** ✓ 结构性断代成立 |
| F43 yml 面 | 测试轨 `application-tool.yml` 的 `app.tool` 6 键 + `spare.stale-after-days: 30` ✓；`password: ${MYSQL_PASSWORD:}`（测试轨空默认）✓；主 yml L22 为带默认值形态（按偏好 L13 注释口径直连，禁找 `application-local.yml`） |

## 5 冲突与未取证结案

| 编号 | 内容 | 本代处置 |
|---|---|---|
| **D53-A01**（新） | matrix 逐行 `retryPolicy="不重试"` 契约文本 vs 本代 R1-b「新增有限重试」。任务书 C13/F34 只查 catalog 面，未覆盖 matrix 面 → **若默认开启重试，即与在册契约文本矛盾** | 走 **`max-attempts` 默认 = 1**（fail-closed，与 matrix 文本在默认配置下逐字一致，同时满足 R1-b 能力交付与 D-01/D-07 零 L1）；新增**契约-实现一致性断言**：默认态下 `ToolRetryPolicy.DEFAULT.maxAttempts()==1` 必须与 matrix 文本「不重试」共存；重试仅在显式配置（测试轨/部署侧）时启用。若要契约面逐工具声明重试策略 → matrix v7→v8 属 L1，**报请授权**，本代不做 |
| **D53-A02**（新） | catalog `module="D53/D53_WODAIK"` ≠ 实际目录 `D53/D53_TTLAFR`（D51 修过的骨架残留错值第 6 次复发） | catalog 属前代冻结件（§8 默认不动、D-07 甲）→ **不擅改**；以断言固定现状（T7 族记「module 与目录不等」为已知在册缺陷）+ 报请授权后另轮修 |
| **D53-A03**（新） | §7 T1 期望「离线 → `DENIED`+`TOOL_DATA_UNAVAILABLE`」，但 L390-396 的**冻结码→态映射表**把 `TOOL_DATA_UNAVAILABLE` 映射为 **`UNSUPPORTED`**（且 `finishSpecless` 路径不可改，KP01/④B-4 配对零改动） | 以代码为准：本代断言 `status=UNSUPPORTED` + `reasonCode=TOOL_DATA_UNAVAILABLE`，并在文档申报「任务书 §7 T1 期望态与冻结映射表冲突」，禁为凑任务书文案而改映射表 |
| **D53-A04**（新） | §2.2/F15 记 `ToolBudgetDecision` 为 9 组件，实测 **10 组件** | 以源码为准（本件 §4）；断言取运行时 `record components` 数 |
| U1 | `ResultCode` 枚数（22 vs 23） | 逐行读原文＝**23 个常量名**（正则产 24＝含构造器行 `ResultCode(Integer code, String msg)`，即死路 2 形态③复现）；最终以测试 `values().length` 运行时定案（T7 族） |
| **U2** | spring-retry 传递来源 | **结案**：`org.springframework.retry:spring-retry:2.0.13`，路径 `spring-ai-starter-model-deepseek:1.1.8` → `spring-ai-autoconfigure-retry:1.1.8` → `spring-ai-retry:1.1.8` → `spring-retry:2.0.13`（`dep-tree-full.txt` L192/195/205/206）→ 印证 F24 裁决「工具面不用 spring-retry 类型」，否则把未声明依赖扩到第二个子域 |
| U4 | `ToolProperties` retry 预留 | **结案：无**（§4 F39 行） |
| U5 | `release()` 链时累加与 permit 归还顺序 | **结案**：L186 `permits.release()` → L187 `active.decrementAndGet()`（负值纠偏 L188-190）→ L192-197 `window.usedMillis += clock.now - lease.startedAtMillis()`，即**先归还许可再累计链时**，幂等入口 L183 `!permitHeld` 直接返回 |
| U9 | catalog `retryPolicy=NONE` 是否有代码消费 | **结案：无消费点**——全仓 `retryPolicy` 词面仅出现在两个 JSON 件与注释，Java 侧 `ToolCatalog`/`ToolDefinitionSpec` 无该键读取（`ToolDefinitionSpec` 18 组件不含 retryPolicy）→ 该文本为**纯声明未接线**（与 F15/D51 的 `chainBudgetMillis` 死配置同型，本代申报为遗留，不擅自接线改契约） |

## 6 本代作用域（据 §11 动作表 + D 表默认处置）

授权结论（§14 未答复项按默认处置）：D-01 甲／D-02 甲／D-03 乙／D-04 乙（仅补 `/D53/` 行，不 `git rm --cached`）／D-05 甲（新阈值进主 yml，含不等式注释）／D-06 甲（注入器仅测试侧装配）／D-07 甲（catalog 不动）／D-08 甲（承认任务继续 + 幂等重放）／D-09 甲（零新端点）／D-10 乙（≥70 例）。

改动面预告：新增主源 6 件（`tool\config\ToolRetryPolicy`、`tool\ToolFailureKind`、`tool\ToolFailureClassifier`、`tool\fault\FaultInjectingToolPortExecutor`、`tool\audit\ToolExecutionRecord`、`tool\audit\ToolExecutionRecordLedger`）＋修改 4 件（`ToolInvokeService` 重试环与注释、`ToolProperties` 三键与校验、`ToolBudgetPolicy` 不等式、`ToolRegistrationGuard` 挂载与日志）＋`.gitignore` 1 行＋主/测试 yml；零建表、零 catalog 改动、零枚举扩值。

## 8 勘误与时效性声明（追加节，R01 收尾轮现场复测；原文一字未改）

取证命令（PowerShell，只读）：

```powershell
$mx = 'E:\AI\project\AI-Learning-two-lp\M4-Java-ds\D53\D53_TTLAFR\src\main\resources\tool-catalog\permission-side-effect-matrix.json'
$hits = Select-String -Path $mx -Pattern 'retryPolicy'
$hits.Count                                              # 词面命中数
($hits | Where-Object { $_.Line -match ''"retryPolicy"\s*:'' }).Count   # 结构键数
$hits | ForEach-Object { $_.LineNumber }                 # 命中行号
```

| 编号 | 本件原述 | 现场复测（2026-12-07 收尾轮） | 处置 |
|---|---|---|---|
| **E-01** | §3 D53-R05：matrix「含 `retryPolicy` **键 8 处**」 | 词面命中 **8** 处（L5/26/52/78/103/129/154/183），其中 **结构键只有 7 处**（L26/52/78/103/129/154/183，即 7 行工具各一）；**L5 不是键**，它是 `columnOrder` 数组里的同名字面元素 | **本件该句口径失实**，正确表述为「词面 8 / 结构键 7」。7 才是与 rows=7 对应的契约面数量；本代测试 `ToolContractConsistencyTest` C-3/C-4 按结构键解析取 7，不受该失实口径影响 |
| **E-02** | §4 F01–F08 行号（`WRITE_VERBS` L84、`virtualThreads` L94、`budget` L104、`attachBudgetGuard` L121、`acquire()` L186 …） | 这些行号在**开工基线**上为真（当时 `ToolInvokeService` 561 行 / 30034 B）。本代已改该文件，现值 **896 行 / 49890 B（纯 LF，CRLF=0）**，行号整体下移 | 非失实，属**时效性失效**。现值锚点（现场 `Select-String` 复测）：`invoke` L191、`invokeAfterPermit` L258、`runAttempts` L387、`RetryRun` record L538、`denied` L617、`writeExecutionRecord` L731、`effectiveMaxAttempts` L787、`buildContext` L850 |
| **E-03** | §5 改动面预告：新增主源 6 件 | 实际落码为 5 件主源 + 1 件测试装配面：`tool\ToolFailureKind`、`tool\ToolFailureClassifier`、`tool\config\ToolRetryPolicy`、`tool\audit\ToolExecutionRecord`、`tool\audit\ToolExecutionRecordLedger` 已落主源；`tool\fault\FaultInjectingToolPortExecutor` 与 `D53FaultInjectionTestConfiguration` 落**测试源**（§14-D06 甲案：注入器禁进生产装配面，容器臂 W1-2 实测生产上下文零命中） | 预告的包路径 `tool\fault\...` 写在主源口径下，与最终落点不符 → 以本条为准 |
| **E-04** | 澄清（防误伤在册件） | 上一轮会话叙述中曾出现 `ResultEnvelope`、`common/result/`、`ToolApprovalPort`、`ToolView`、`ToolGuardDecision` 等类名。现场对本件 grep：`ResultEnvelope` **0** 命中、`common/result` **0** 命中、`ToolApprovalPort` **0**、`ToolGuardDecision` **0**、`ToolView` **0** | 结论：该类名**从未写入本证据件**，失实只存在于会话叙述层。本件其余结构描述（根级 13 件清单、`tool` 包分布、`ToolSideEffect` 等枚举位于 `com.zl.d53.tool` 根）经本轮复测**成立**，不作更正 |

追加纪律：本节为**只追加**，§1–§7 原文未改动一个字符（追加前后字节数见收尾汇报）。