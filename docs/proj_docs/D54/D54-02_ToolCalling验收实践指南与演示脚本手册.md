# D54-02　Tool Calling 验收实践指南与演示脚本手册

> 配套文档 1：`D54-01_ToolCalling阶段验收全量信息与操作.md`（原理、架构、缺口）。
> 本件只管**怎么跑、怎么验、踩了什么坑、怎么加第 8 枚工具**，附录一/二由脚本从
> JSON 现读 + 代码反射生成（禁手抄，见附录末尾说明）。

## 1 环境前置（本机实测值）

| 项 | 值 |
|---|---|
| JDK | `D:\SoftwareInstall\JDK\JDK21`（`JAVA_HOME` 须显式设） |
| Maven | `D:\SoftwareInstall\Apache\Maven\apache-maven-3.9.16\bin\mvn.cmd`，一律带 `-o`（离线） |
| Shell | **PowerShell 7**（本机 `Bash` 工具不可用）；`MAVEN_OPTS=-Dfile.encoding=UTF-8` |
| Git | PATH 无 `git` ⇒ `& 'D:\SoftwareInstall\Git\cmd\git.exe' -C <repo>` |
| MySQL | `9.7.0-commercial` @ `127.0.0.1:3306/ai_db`；url/账号/口令**唯一**取 `application.yml` 冒号后默认值，环境变量已设则优先（禁找 `application-local.yml`） |
| Spring AI | 1.1.8（`spring-ai-bom` 统一治理，本代 pom **零改动**） |

## 2 三条验证路线（可直接复制）

### 2.1 单族（最快，秒级）

```powershell
# PowerShell 7
$env:JAVA_HOME='D:\SoftwareInstall\JDK\JDK21'; $env:MAVEN_OPTS='-Dfile.encoding=UTF-8'
$mvn='D:\SoftwareInstall\Apache\Maven\apache-maven-3.9.16\bin\mvn.cmd'
$mod='E:\AI\project\AI-Learning-two-lp\M4-Java-ds\D54\D54_ToolCalling_SA'
& $mvn -o -f "$mod\pom.xml" test '-Dtest=MountSetGuardTest' -DfailIfNoSpecifiedTests=false
```

- **多类必须用逗号**：`-Dtest=A,B`（写 `A+B` 实测报 `No tests matching pattern`）；
- 单类多方法：`-Dtest=StubModelToolLoopTest#fourStepSequenceExecutedThroughFramework+oneChainPerModelRequest`；
- 容器臂需压 profile：`-Dsurefire.spring.profile=tool`。

### 2.2 全量回归

```powershell
& $mvn -o -f "$mod\pom.xml" test 2>&1 | Out-File docs\temp_docs\D54\full-run.log -Encoding utf8
```

终版结果：**320 例 / 0 失败 / 0 错误 / 0 跳过 / BUILD SUCCESS**（13 个 surefire XML 件，
相加 = 320；控制台 14 行是因 `@Nested` 拆行，见 `evidence\D54\test\surefire-summary.md`）。

### 2.3 真库臂（必须真连一次才允许判 NOT RUN）

```powershell
& $mvn -o -f "$mod\pom.xml" test '-Dtest=ModelFaceDbAcceptanceTest' -DfailIfNoSpecifiedTests=false
```

6 例 = DB-1 建草稿 / DB-2 同键重放 / DB-3 夹具归零 / S13–S18 六场景判定 + A15 WARN。
证据落 `evidence\D54\db\`、`verify\`、`observability\`。

## 3 演示手册（§7 镜头 → 脚本 → 实测）

**形态说明（乙案）**：真演示 = **镜头 1 发一次对话请求**，镜头 2–5 改为"回看治理面证据"，
证明四步是模型返回体决定的序列且每步都被记账；curl 四端点序列降为**对照组**。

| 镜头 | 内容 | 本代执行方式 | 实测结果 |
|---|---|---|---|
| 1 | 一次请求进带 options 的出口 | `StubModelToolLoopTest` CHAIN-1（桩，STUB） | `chainId` 单链 4 跳 |
| 2 | 工具名来自模型返回体 | 回显 `AssistantMessage.getToolCalls()` 四字段原文 | `demo\stub-tool-calls-raw.json`，顺序与链账逐跳对齐 |
| 3 | 手册命中 | `items≤5` + `totalCount` 为裁剪前值 | S13 断言 `PASS` |
| 4 | 草稿落库 | 真库 `two_ticket_draft` | `PENDING_APPROVAL`，`DR-`+32 hex，`rowCountByKey=1`，执行记录面 `attemptCount=1` |
| 5 | 双账互校 | 21 列台账 / 执行记录 / 链账 | 单跳同 traceId（实测三值逐字相等）；链轴为 chainId |
| 6 | **停手不批** | 真库 `two_ticket_approval` 计数 | 该 draftId `approvalRows=0` → 判据 `true`（I6） |

**跑演示（一条命令）**：

```powershell
& 'E:\AI\project\AI-Learning-two-lp\M4-Java-ds\docs\temp_docs\D54\d54-demo-walkthrough.ps1'
# 单步：... d54-demo-walkthrough.ps1 -Step 2
```

产出：`evidence\D54\demo\step1-mount.json`、`step2-model-chain.json`、
`step3-dual-ledger.json`、`step4-draft-no-approval.json`；
人读台本：`evidence\D54\demo\transcript.md`（含镜头节奏与逐条断言原文）。

**两条硬约束（勿违）**：

1. 演示脚本与测试链内**没有任何** `POST .../approval` 的 APPROVE 调用（I6）；
2. 真模型臂本代 **NOT RUN**（D-05 乙，默认零外呼契约 I5）。要看真 Tool Calling，须
   单独提供 `AI_API_KEY` 环境变量并改判 D-05 甲——**桩结果禁写成真模型结果**（L0）。

## 4 排坑指南（本代真实踩坑，按"症状 → 根因 → 处置"）

| # | 症状 | 根因（实测） | 处置 |
|---|---|---|---|
| 1 | `@Pattern` 拒绝、报错落在 `ConfigurationPropertiesBindException`，值像 `"mock,deepseek"` | 同名 `--k=v` 传两次**不是后者覆盖前者，而是拼成逗号串** | `boot()` 前按键去重（后传优先） |
| 2 | 启动期日志断言恒空 | `LogbackLoggingSystem#resetLogging` 在 `SpringApplication.run` 内会清掉提前挂的 `ListAppender` | 启动期断言改读**真进程日志文件** |
| 3 | 日志写到别的仓 | `logback-spring.xml:11` `LOG_HOME` 默认值指 `M3-Java-ds/logs`，且 logback 只解析 JVM 系统属性/环境变量 | `System.setProperty("APP_LOG_HOME", ...)`（`--APP_LOG_HOME=` 无效） |
| 4 | 完整容器起不来，炸 pgvector 条件 Bean | 全 `tool` profile 会装配知识向量面 | 用 `--k=v` 压 profile，只开 `app.tool.*` |
| 5 | 默认 mock profile 拿不到 `DeepSeekAiChatService` | `@ConditionalOnProperty(app.ai.mode=deepseek)` | 测试侧直接 `new DeepSeekAiChatService(stubModel, props)` + setter 注入（apiKey 给非空白假值过 `Assert.hasText`，**禁入 yml 默认位**） |
| 6 | 移植族断言首跑 3–4 红 | 断言未剥 javadoc 注释（桥接件注释里以"禁这样做"语气写了被禁 API 名）；夹具把 8 枚同时当契约集与挂载集致"集相等不抛" | 剥注释后再比；夹具区分两集 |
| 7 | 端口异常臂落 `UNSUPPORTED/TOOL_DATA_UNAVAILABLE` 而非 `ERROR` | 夹具文案含 `connection refused`，被 D53 在册分类器归为 `OFFLINE` | 拆两臂：无网络语义词走 `ERROR/TOOL_UPSTREAM_ERROR`，另立一臂证两面同源 |
| 8 | `No tests matching pattern` | `-Dtest=A+B` 写法无效 | 逗号分隔 |
| 9 | 首跑 `BindingException: ...TwoTicketApprovalMapper is not known to the MybatisPlusMapperRegistry` | 测试自建 `MybatisConfiguration` 未注册审批 Mapper | `dbAvailable()` 建厂处 `addMapper` + 访问器内 `hasMapper` 兜底（双点） |
| 10 | `get_device_status` 落 `TOOL_ARG_*` | 合法入参实测是 **`deviceId`**；`deviceIdentifier` 属 `query_ticket` | 按 catalog 现读值改；补逐步 status 断言防"留痕但没跑" |
| 11 | 重放臂读不到、二次 INSERT 撞 `uk_two_ticket_approval_id` | 多连接手工装配 + `@Transactional` 无代理 ⇒ 跨连接不可见（**本轮唯一红→绿根因**） | 新增单连接装配 `D54TestKit#approvalServiceShared` 对齐生产；保留多连接口径暴露边界 |
| 12 | 首裁读成 201、改判读成 SUCCESS | 夹具码固定 + draftId 确定性派生 + 审批表不清 ⇒ **跨轮残行** | 夹具码与台账文件名带 `RUN_TAG`；失败史日志保留 |
| 13 | 正则数枚举/抽 JSON 跨字段必错 | 本代再复现：`ResultCode` 正则 24 vs 实测 23；`ToolStatus` 6 vs 7；`ToolFailureKind` 5 vs 6 | 枚举读源点数 + 编译期 `values().length`；JSON 一律 `ConvertFrom-Json` |
| 14 | mvn 日志中文全成乱码 | `*>`/`Out-File` 走控制台代码页；`*>` 那条已不可逆 | 跑前设 `[Console]::OutputEncoding=UTF8`，用 `Out-File -Encoding utf8`；已损日志**保留不改写** |
| 15 | PowerShell 脚本自伤 | 变量名大小写不敏感（`$L`=`$l`）；管道内 `$x=@(...)` 恒 0；here-string `'@` 未顶格；函数名撞别名 | 循环变量与集合变量异名；锚点补丁前先 `Test-Path` 再 `.Contains` 计数 |
| 16 | here-string 里写 Java 字符串裸双引号 | PS 与 Java 引号打架，编译必错 | 中文提示一律用「」，或改 `ConvertTo-Json` 造串 |

## 5 二次开发：如何加第 8 枚工具（以及哪些绝不能碰）

**步骤（全链自动纳管，无需改守卫代码）**：

1. `tool-catalog\tool-catalog.json` 增一条 tool 对象（15 键：`toolName/title/description/
   riskLevel/sideEffect/timeoutMillis/maxResultItems/maxArgLength/allowedFields/
   requiredFields/schemaRef/port/dataAvailability/possibleReasonCodes/permissionRule/
   auditAction/evidenceAnchor`）；
2. 新建 `tool-catalog\schema\<toolName>.schema.json` 原文（**唯一 schema 载体**）；
3. 实现 `<Xxx>Port` 并注册为 `ToolInvokeService.ToolPortExecutor`（或经
   `ToolAssemblyConfiguration` 工厂）；
4. 在 `permission-side-effect-matrix.json` 补权限/副作用行与 testCases，并升 matrix 版本
   （当前 v7，升版须单独授权）；
5. `ToolCatalogLoader` 启动即算 `schemaSha256`，`CatalogToolCallbackProvider` 名集自动含新名，
   `ToolRegistrationGuard#verifyMount` 的名集全等断言会自动纳管——**不需要**改桥接件。

**红线（本代实测会炸或违契约）**：

- 禁 `ToolCallbacks.from(bean)` / `defaultToolNames(...)` / `.tools(Object...)` 挂载（I10）；
- 禁在桥接件里 `throw`（裁决九 B1：回执必须是结构化 JSON）；
- 禁扩封闭枚举（`ToolStatus` 7 / `ToolReasonCode` 12 / `ToolSideEffect` 4 /
  `ToolRiskLevel` 4 / `ToolFailureKind` 6 / `TicketDraftStatus` 4 / `ResultCode` 23）；
- 禁改 21 列台账列序、禁给 `ToolExecutionRecord` 加列（D-03 甲）；
- 禁动 `Disabled*Adapter` 的 `@Tool` 注解（D-06 甲：仅挂载层排除 + 守卫）；
- 写面新增必须同步 `ToolCatalog.WRITE_ALLOWED_TOOLS`（现为 `Set.of("create_ticket_draft")`），
  否则被"写面双保险"拒。

## 6 常见问题速答

- **Q：模型能看到 8 枚工具吗？** 不能。实测挂载集 == catalog 7 枚；注入第二个 provider
  会在 `afterSingletonsInstantiated()` 阶段抛 `TOOL_MOUNT_INVALID`（SMOKE-5 真容器实证）。
- **Q：为什么同步链能调工具而流式不行？** 反过来才对：本代注入点在 options 产地，
  带 options 的 4 出口（含 typed stream 2 处）能调；3 个无 options 出口恒零工具，
  且由 T-L 负向钉死。第 7 出口（`streamChat(ChatInvocation)`）现状零工具但**未断言**
  （缺口 G-02）。
- **Q：工具超时后端口还在跑，会不会重复写？** 会跑完但不重投：写面 `effectiveMaxAttempts`
  恒 1；迟到完成打 `tool_port_late_completion` WARN 并计数
  （`portLateCompletionTotal()`，A15 真 JVM 已取证 → D53 遗留 B 结项）。
- **Q：模型面和 HTTP 面的错误码会不同吗？** 不会。`T-K2-1c` 直调 `service.invoke()`
  逐字比对，两面 `status`/`reasonCode` 同源同值。
- **Q：怎么证明不是"手工调 callback 假端到端"？** 桩族全部经真
  `DefaultToolCallingManager.executeToolCalls()`，且断言 `conversationHistory()` 里的
  `ToolResponseMessage.toolName/responseData`；手工调用形态在本代明禁（死路 13）。

---
## 7 遗留与 D55 建议

1. **G-02 第 7 出口断言**：为 `streamChat(ChatInvocation)` 补流式桩或真容器臂，
   把"未授权出口恒零工具"从 3 处补齐到 4 处。
2. **审批原子性真事务臂**：`@SpringBootTest` + 真 `@Transactional` 代理，验证
   "审批行与草稿态变更同提交/同回滚"，并覆盖 `APPROVAL_FORBIDDEN`、`_DRAFT_NOT_FOUND`、
   `_TICKET_EXPIRED`、`_AUDIT_UNAVAILABLE` 四码触发臂（本代 NOT RUN）。
3. **链轴正规化**（须授权，L1 面）：`ToolInvocationRequest` 增 `chainId`/`requestId`
   组件，使"同一轮对话的多次 invoke"在台账内可按请求轴直查，替代 provider 侧内存 hop 账。
4. **G-01 台账缺口**：无身份拒绝是否应留痕，属契约判断，须先定 `AccessGuard` 语义
   （本代只钉现状，不擅自扩写）。
5. **仓卫生**：`git rm --cached` 清 D50–D54 五件已入库台账（D-04 丙，L1 单独授权）；
   修 `logback-spring.xml:11` 的 `LOG_HOME` 跨仓默认值；清 `d53.e2e.*` 死配置；
   修 `catalog.module` 骨架残留错值。
6. **真模型臂**：若改判 D-05 甲，须单独记录外呼事实、key 来源（环境变量）与费用口径，
   且演示臂结果不得并入 CI 断言基线。

---
*本件生成：文档主体为自撰（UTF-8 无 BOM + 纯 LF）；附录一/二内容由 `docs\temp_docs\D54\write-appendix-checklist.ps1` 从 `tool-catalog.json`、`permission-side-effect-matrix.json`、schema 目录与 Controller 注解**现场现读**注入，未手抄、未跨字段正则。*

---

## 附录一　工具目录与挂载集对账表（A14：由脚本从 JSON 现读 + 代码反射生成）

- 权威源：`tool-catalog.json` **catalogVersion=v7**，19965 B；`catalogId=d54-tool-catalog`；`updatedAt=2026-12-04`；顶层键 `catalogVersion, catalogId, module, updatedAt, policy, tools, reasonCodes`。
- **骨架残留错值登记**：`module = "D54/D54_WODAIK"`，与实建模块 `D54_ToolCalling_SA` **不符**（L1 冻结件，本代未改，见 scan 件 §9 发现 1）。
- 权限矩阵：`permission-side-effect-matrix.json` 32036 B（matrixVersion=v7）；testCases 32 条；`notImplemented` 在册清单 12 条（本代零扩值，矩阵零改动）。
- HTTP 面反射：Controller **21** 件，类级 `@RequestMapping` **14** 处，方法级映射 **53** 处（本代独立计数，未沿用前代数字）。
- 挂载集判定：本代 T-B 实测挂载名集 == catalog 名集（7 枚全挂载，`Disabled*` 零抢注）；守卫日志 `mounted=[...]` 逐字见 `..\demo\step1-mount.json`。

| toolName | title | riskLevel | sideEffect | timeoutMillis | maxResultItems | backingPort | 入模型挂载集 | 对应 HTTP 端点 | dataAvailability（截断） |
|---|---|---|---|---|---|---|---|---|---|
| `search_fault_manual` | 故障手册检索 | R1_READONLY_STATIC | NONE | 3000 | 5 | `FaultManualSearchPort` | **是** | `POST /api/v1/tools/invoke`（单入口，toolName 在请求体）；目录面 `GET /api/v1/tools/catalog`、`GET /api/v1/tools/search_fault_manual/schema` | REAL |
| `get_device_status` | 设备状态检索 | R2_READONLY_SCOPED | NONE | 3000 | 5 | `EquipmentQueryPort` | **是** | `POST /api/v1/tools/invoke`（单入口，toolName 在请求体）；目录面 `GET /api/v1/tools/catalog`、`GET /api/v1/tools/get_device_status/schema` | SESSION_DERIVED |
| `query_ticket` | 工单查询 | R2_READONLY_SCOPED | NONE | 3000 | 5 | `TicketQueryPort` | **是** | `POST /api/v1/tools/invoke`（单入口，toolName 在请求体）；目录面 `GET /api/v1/tools/catalog`、`GET /api/v1/tools/query_ticket/schema` | SESSION_DERIVED |
| `get_ticket_detail` | 工单候选详情 | R2_READONLY_SCOPED | NONE | 3000 | 5 | `TicketDetailPort` | **是** | `POST /api/v1/tools/invoke`（单入口，toolName 在请求体）；目录面 `GET /api/v1/tools/catalog`、`GET /api/v1/tools/get_ticket_detail/schema` | SESSION_DERIVED |
| `query_spare_part` | 备件查询 | R1_READONLY_STATIC | NONE | 3000 | 5 | `SparePartQueryPort` | **是** | `POST /api/v1/tools/invoke`（单入口，toolName 在请求体）；目录面 `GET /api/v1/tools/catalog`、`GET /api/v1/tools/query_spare_part/schema` | TABLE_DERIVED（档①，two_spare_part_stock 在场… |
| `get_spare_part_stock` | 备件库存详情 | R2_READONLY_SCOPED | NONE | 3000 | 5 | `SparePartStockPort` | **是** | `POST /api/v1/tools/invoke`（单入口，toolName 在请求体）；目录面 `GET /api/v1/tools/catalog`、`GET /api/v1/tools/get_spare_part_stock/schema` | TABLE_DERIVED（档①真值——stockUpdatedAt=data_… |
| `create_ticket_draft` | 工单草稿创建 | R4_WRITE_SCOPED | DB_WRITE | 3000 | 1 | `CreateTicketDraftToolAdapter` | **是** | `POST /api/v1/tools/invoke`（单入口，toolName 在请求体）；目录面 `GET /api/v1/tools/catalog`、`GET /api/v1/tools/create_ticket_draft/schema` | WRITE_DRAFT_ONLY（写面在场即 LOCKED——本工具不依赖任何读… |

**与挂载集的差异标注（§6 要求）**：7 枚全部入挂载集（无排除项）；但写面 `create_ticket_draft`
在演示链中"生成草稿后不得自动批准"——审批走独立 HTTP 面 `POST /api/v1/ticket-drafts/{draftId}/approval`
（`decision` 封闭字面量仅 `APPROVED`/`REJECTED`），模型侧无任何审批出口（I6）。

### schema 文件对账（`ConvertFrom-Json` 之外，逐件字节现读）

| schema 文件 | 字节 | catalog `schemaRef` 是否指向 |
|---|---|---|
| `search_fault_manual.schema.json` | 2418 | `classpath:tool-catalog/schema/search_fault_manual.schema.json` → 在位 |
| `get_device_status.schema.json` | 1764 | `classpath:tool-catalog/schema/get_device_status.schema.json` → 在位 |
| `query_ticket.schema.json` | 2070 | `classpath:tool-catalog/schema/query_ticket.schema.json` → 在位 |
| `get_ticket_detail.schema.json` | 1767 | `classpath:tool-catalog/schema/get_ticket_detail.schema.json` → 在位 |
| `query_spare_part.schema.json` | 1817 | `classpath:tool-catalog/schema/query_spare_part.schema.json` → 在位 |
| `get_spare_part_stock.schema.json` | 1426 | `classpath:tool-catalog/schema/get_spare_part_stock.schema.json` → 在位 |
| `create_ticket_draft.schema.json` | 3211 | `classpath:tool-catalog/schema/create_ticket_draft.schema.json` → 在位 |

> 桥接件的 `inputSchema` 取上述文件**原文字节**，构造期断言
> `ToolCatalogLoader.sha256Hex(原文) == catalog.schemaSha256(name)`，未生第二份 schema 文本（A24）。

## 附录二　`ResultCode` 审批轴实测值（本代真库取到值，非文档推断）

| 码 | 名称 | 本代是否实测到 | 触发条件（实测） |
|---|---|---|---|
| 200 | `SUCCESS` | 是 | 首次生效裁决（S18 / S18b 臂②） |
| 201 | `APPROVAL_IDEMPOTENT_REPLAY` | 是 | 同人+同审批人+同草稿+同决策重放（S18b 臂③） |
| 4003 | `APPROVAL_ARGS_INVALID` | 是 | `decision` 非封闭字面量（写 `REJECT`，S18b 臂①，零台账行） |
| 4031 | `APPROVAL_FORBIDDEN` | 否（未触发） | 非 ADMIN 审批轴（本代未构造该臂，NOT RUN） |
| 4042 | `APPROVAL_DRAFT_NOT_FOUND` | 否（未触发） | 草稿不存在 / 跨租户同型同码 |
| 4095 | `APPROVAL_ALREADY_DECIDED` | 是（早期轮次） | 草稿已非 PENDING 的败方路径（run6/7/8 残行组合触发） |
| 4096 | `APPROVAL_TICKET_EXPIRED` | 否（未触发） | TTL 过期后申请（本代未构造过期臂） |
| 4097 | `APPROVAL_IDEMPOTENCY_CONFLICT` | 是（早期轮次） | 同幂等轴不同决策（运行位隔离后由 4095 侧承接） |
| 5003 | `APPROVAL_AUDIT_UNAVAILABLE` | 否（未触发） | 审计载体不可写 |

> 计数口径：`ResultCode` 共 **23** 值（现场读源点数 + 编译期断言，不用正则计数）。


---
