# D53 迭代状态件｜轮次 R01

主题：工具超时、限次与失败恢复（受控重试策略 + 失败分类分级授权 + 另立执行记录账）
模块：`D53/D53_TTLAFR`　包根：`com.zl.d53`　主类：`com.zl.d53.D53SpringAiApplication`（端口 9090）
基线：`git HEAD 8cfa00e49fd3509965aa32bd48706565d6ab49ad`（本轮零 commit、零 push）
判据件：`docs/temp_docs/D53/D53-项目迭代任务书Prompt-工具超时、限次与失败恢复.md`（443 行）
扫描件：`docs/temp_docs/D53/D53-taskbook-scan-facts.md`（214 行）

## 1 R01 定位

D53 是「工具面有失败恢复能力」的**能力代**：不改契约、不加端点、不动 21 列在册台账，
而是把"超时/限次/失败"三件事变成**可判定、有上界、留证据**的机制。一轮内完成
A1 重扫 → A2/A3/A4 策略与分类器 → A5/A6/A7 注入器与记录账与配置键 → A8/A9/A15 测试族
→ A10 真库取证 → A14 真进程冒烟 → A16 依赖树结案 → A17/A18 双文档与验收，未分轮整改。
唯一一次真实返工在 A15（容器臂三轮才起得来，见 §6 坑 1）与 A10 基座（MyBatis 工厂，坑 2）。

## 2 结果快照

| 项 | 值 | 口径 |
|---|---|---|
| 全量测试 | **191 / F0 / E0 / S0｜BUILD SUCCESS｜01:02 min** | `mvn -o -f D53/D53_TTLAFR/pom.xml test '-Dsurefire.spring.profile=tool'`；原始日志 `docs/temp_docs/D53/full-test-suite.log`；逐类见 `evidence/D53/test/surefire-summary.md` §3 |
| 测试类 | **8 个**（策略 25／分类器 59／重试环 33／记录账 14／配置 32／契约 13／容器臂 7／真库 8） | `src/test/java` 共 **11 个 `.java`**＝8 测试类＋3 支撑件 |
| 前代在册测试 | **0 件 / 0 例** | 开工基线实测（`evidence/D53/scan/baseline.md` §1）→ 191 例全为本代新增，**不构成跑通前代意义上的回归** |
| 预算对账 | 任务书 §14 D-10 乙案下限 ≥70 例 → 实际 **191 例** | 超额来源：4×6 全格参数化 + T7 四门 × 故障族 + L-1…L-14 |
| 主源码 | 净新增 **5** java；修改 **4** java＋1 资源 | `git diff --numstat`（跟踪面 **7 files, +564 −61**：`.gitignore +7`／`ToolInvokeService +394 −58`／`ToolProperties +55 −1`／`ToolRegistrationGuard +36 −2`／`application.yml +30`／`ToolBudgetPolicy +24`／`application-tool.yml +18`）；未跟踪的 5 件新源码＋测试树另计 |
| 真进程冒烟 | **5 臂全 PASS**（含 2 条负向臂 exit=1 逐字炸因） | `evidence/D53/startup/smoke-summary.md`＋`smoke-arm{1..5}-*.txt`＋`smoke-arms.json` |
| 真库取证 | **双向达成**：出现侧 1 行（A10-2）／未出现侧 0 行（A10-6、A10-7） | 真 MySQL **9.7.0-commercial** @ `ai_db.two_ticket_draft`；`evidence/D53/fault/timeout-side-effect-db.jsonl`（只追加） |
| 契约 | catalog / matrix / 21 列台账 / 既有封闭枚举 **零改动** | `ToolContractConsistencyTest` 13 例锁现状 |
| 依赖 | **零改动**（未引 spring-retry，纯 JDK）；`-o` 离线全绿为旁证 | `evidence/D53/scan/dep-tree-full.txt`＋`dep-tree-retry-only.txt`＋`u-table-closeout.md` |
| 凭据 | 本代新增交付件 **0 处**明文；全仓扫描 521 文件命中 2 处，均为前代在册同源 | `docs/temp_docs/D53/credential-scan.ps1` 现场执行；明细见 `evidence/D53/verify/delivery-gates.md` §1-13 |
| 门禁 | §15 十四条：**13 PASS + 1 PARTIAL**（第 11 条真进程注入面 NOT RUN） | `evidence/D53/verify/delivery-gates.md` |

## 3 主码变更（R01）

净新增（5 件，全部 UTF-8 无 BOM＋纯 LF，实测 CRLF=0）：

| 件 | 字节／行 | 内容 |
|---|---|---|
| `tool/ToolFailureKind.java` | 3581／59 | 封闭枚举 6 值（序固定）`OFFLINE,TIMEOUT,UPSTREAM_ERROR,RATE_LIMITED,DUPLICATE,RETRY_EXHAUSTED`；与 `ToolStatus`/`ToolSideEffect` 正交，不改既有枚举 |
| `tool/ToolFailureClassifier.java` | 8013／167 | 全静态（私有构造）：`classify(Throwable)`（cause 下探 `MAX_CAUSE_DEPTH=8`，判定序 DUPLICATE→RATE_LIMITED→TIMEOUT→OFFLINE→UPSTREAM）、`isRetryable(sideEffect,kind)`（**首行 L108-109 写面恒 false**）、`maxAttemptsFor(se,kind,configuredMax)`（`REMOTE_READ+TIMEOUT` 上界 2，L138-140） |
| `tool/config/ToolRetryPolicy.java` | 10144／177 | 值对象＋校验权威：`MAX_ATTEMPTS 默认/下界=1、上界=3`；`INITIAL_BACKOFF 500/0..5000`；`MAX_BACKOFF 2000/0..10000`；`DB_WRITE_ATTEMPTS_HARD_CAP=1`；`of(int,long,long)`、`backoffMillisBefore(int)`、`effectiveMaxAttempts(ToolSideEffect)`、`retryDisabled()`、`validateBudgetInequality(9 参)`（L117）；异常前缀 `TOOL_CONFIG_INVALID:`（L75/80/84/88） |
| `tool/audit/ToolExecutionRecord.java` | 3083／67 | **15 列**有序 record：`traceId,requestId,toolName,sideEffect,attemptCount,firstAttemptAt,lastAttemptEndAt,elapsedMillis,budgetGate,admitted,perTurn,chainUsedMillis,faultKind,finalStatus,finalReasonCode` |
| `tool/audit/ToolExecutionRecordLedger.java` | 2273／56 | JSONL 追加账：`synchronized` 单点写、自动建目录、写失败返回 false 不抛（禁让观测账故障把业务调用变红） |

修改（4 java＋2 资源，跟踪面 diff）：

| 件 | 字节／行（现值） | diff | 变更要点 |
|---|---|---|---|
| `tool/ToolInvokeService.java` | 49890／896（原 30034／561） | **+394 −58** | 接入受控重试环：`invoke` L191／`invokeAfterPermit` L258／dryRun 分支 L314-319（不执行端口但计入次数轴）／`runAttempts` L387（`while(true)` L404＋`attempt++` L405；三处 break：`AUTH_*` L447、`DataUnavailable` L458、中断复位 L464）／`exhausted` 四条件 L489-493／`shouldRetryAnotherAttempt` L505-526（含 `attempt < maxAttempts`）／`RetryRun` record L538／`denied` L617／`writeExecutionRecord` L731／`effectiveMaxAttempts` L787／`buildContext` L850 |
| `tool/config/ToolProperties.java` | 14375／252 | **+55 −1** | 新增 `maxAttempts/retryInitialBackoffMillis/retryMaxBackoffMillis/execRecordPath` 四键＋`requireValid()` 接入策略构造（L101 调用点在装配面） |
| `tool/config/ToolBudgetPolicy.java` | 8563／131 | **+24 −0** | 预算不等式参与项（acquireWait／timeout／Σbackoff／chainBudget）单源化 |
| `tool/config/ToolRegistrationGuard.java` | 11503／220 | **+36 −2** | 启动期打印 `tool_registration_guard_ok ... maxAttempts=… writeAttemptsHardCap=…`；不等式违规**启动即抛**（I8） |
| `resources/application.yml` | 26731／441 | **+30 −0** | `app.tool` 段 L400-441；四新键 L424/426/429/441；不等式算式写成注释 L413-438（D-05 甲案） |
| `src/test/resources/application-tool.yml` | 2732／64 | **+18 −0** | 测试轨覆盖四新键（V-11 判据：漏键＝生产能配、测试测不到） |

`.gitignore` **+7 −0**（D-04 乙案：仅补本代行 `/D53/D53_TTLAFR/docs/temp_docs/`，含第 6 次制度化说明；**未执行** `git rm --cached`）。

## 4 测试面（R01，8 类／191 例）

| 件 | 字节／行 | 例数 | 职责 |
|---|---|---|---|
| `tool/D53TestKit.java` | 23145／505 | — | 基座：夹具常量、`harnessFor/props/catalog`、身份面 `signIn/signOut/admin/user/foreignAdmin`、真库面 `dbAvailable/draftRowCount/draftRowCountByFaultCode/purgeFixtureRow/cleanupFixtureDrafts`（MP 工厂 `MybatisConfiguration`+`GlobalConfigUtils`+`MybatisSqlSessionFactoryBuilder`） |
| `tool/fault/FaultInjectingToolPortExecutor.java` | 10768／221 | — | 注入器（`final`＋私有构造）：工厂 `onCall/firstCall/always/sequence/stub/blocking`；观测 `callCount/injectedCount/lateCompletedCount/interruptReceivedCount/lastInjectedMessage/resetCounters` |
| `tool/fault/D53FaultInjectionTestConfiguration.java` | 3247／61 | — | `@TestConfiguration`，开关 `app.tool.fault-injection.enabled`（默认关）、Bean 名 `d53FaultPort`（D-06 甲案：仅测试源） |
| `tool/config/ToolRetryPolicyTest.java` | 10360／223 | 25 | 区间、退避序列、写面硬顶、炸因文案 |
| `tool/ToolFailureClassifierTest.java` | 12727／266 | 59 | 4×6 全格、cause 深度 8、DUPLICATE 裸词保护 |
| `tool/ToolRetryLoopServiceTest.java` | 36819／629 | 33 | T1–T10（默认等价／只读重投／写面恒 1／越权短路／T7 四门零尝试／T8 超时三臂／T9 中断双臂／记录账三臂） |
| `tool/audit/ToolExecRecordLedgerTest.java` | 16781／312 | 14 | L-1…L-14（15 列键序、80 线程无撕裂、L-11 跨账四键对账、L-12 两账分文件） |
| `tool/config/ToolConfigValidationTest.java` | 11980／229 | 32 | V-1…V-12（越界即抛、不等式、双 yml 键集、快照同源） |
| `tool/ToolContractConsistencyTest.java` | 17482／322 | 13 | C-1…C-13（catalog v7 零改动、matrix 结构键 7、枚举运行时基数、KP8 文本命中） |
| `tool/D53StartupWiringTest.java` | 12336／216 | 7 | A15 容器臂 1–5＋注入器不进生产图＋记录账非 Bean；L131 三处同值断言 |
| `tool/fault/D53DbTimeoutSideEffectTest.java` | 23040／416 | 8 | A10-0…A10-7 真库**双向**取证（含裸端口探针臂与两条反向臂） |

## 5 交付件（R01）

| 面 | 件 |
|---|---|
| 技术文档 | `docs/proj_docs/D53/D53-01_工具超时限次与失败恢复全量信息与操作.md`（24494 B／413 LF，八段骨架＋mermaid `graph TD`＋4×6 真值矩阵＋配置卡＋验证数字＋8 条风险）；`D53-02_故障注入与恢复策略实践指南.md`（14699 B／233 LF，环境前置＋三种操作卡＋排障决策树＋注入器 API＋复现命令＋13 条误区＋8 条上线自检＋记忆简语） |
| 证据 | `docs/evidence/D53/{scan,db,fault,git,startup,test,verify}/` 共 17 件（`scan/baseline.md` 16710 B、`scan/u-table-closeout.md` 5761 B 均为**只追加勘误节**；`test/surefire-summary.md` 7872 B 为 R02 复核版；`verify/delivery-gates.md` 17289 B） |
| 日志 | `logs/D53/` **10 件**（真进程 5 臂各 `.log` ＋ `-err.txt`） |
| 临时件 | `docs/temp_docs/D53/` 12 件（`d53-smoke.ps1`、`D53DbVer.java`、`credential-scan.ps1`、三份 `patch-*.ps1`、`d53-cp.txt` 29429 B、三份原始日志 71135／66956／7254 B、任务书与扫描件）——**零删除**，交用户自行处置 |

## 6 本代踩坑与结论（下代直接复用，勿重踩）

1. **容器臂起不来的真机制不是开关，而是属性源优先级**：surefire `systemPropertyVariables` 注入的 `spring.profiles.active=tool` 优先级**高于** `SpringApplicationBuilder#properties()`；必须改用 `run("--k=v", …)` 命令行属性源（`@TestPropertySource` 内联为第一优先）。另：`application-tool.yml:21-22` 显式关 pgvector 使 `DocumentVectorIndexService`（`@ConditionalOnProperty`）缺席，而无条件 `@RestController` 直接炸——该 profile 整体不可启动，属 F17 继承缺陷的具体化。
2. **原生 MyBatis `Configuration` 跑不了 MP `BaseMapper`**：报 `Invalid bound statement (not found)`；必须 `MybatisConfiguration` + `GlobalConfigUtils.defaults()/setGlobalConfig` + `MybatisSqlSessionFactoryBuilder`。
3. **跨租户各成一行是在册设计，不是缺陷**：matrix `crossTenantHandling` 明文「键含租户轴故必然不同 → 各成一行、互不可见且互不冲突」；用它当"反向取证"会得假失败。真反向路径是**无身份**（`TOOL_DENIED_CONTEXT`）或 **dryRun**。
4. **反向断言要先清自己的夹具**：上一轮失败运行留下的同 `fault_code` 残行使"库面 0 行"假红一次 → 新增 `D53TestKit#purgeFixtureRow`（按故障码定向删，禁全表）。
5. `Start-Process -ArgumentList` 给 classpath **手工加引号会被二次转义** → 传裸串；`SHOW TABLE LIKE` 语法不成立；`ResultCode` 等枚举**禁用正则数末位**（第 5 次复现：正则 24 vs 运行时 23）。
6. `core.autocrlf=true`（本仓实测）：工作区 LF，git 提示"下次 touch 会转 CRLF"——本代交付件按同目录前代件对齐（纯 LF），未为此改写任何原始证据。

## 7 未决与移交（R02 或下代）

| 编号 | 事项 | 层 |
|---|---|---|
| D53-A01 | 只读面是否把逐工具重试策略写进 matrix（v7→v8）；写面**无需**（matrix 原文已同向，见 `delivery-gates.md` §3） | L1 |
| D53-A02 | catalog `module="D53/D53_WODAIK"` 与实建 `D53_TTLAFR` 不符（骨架第 6 次复发） | L1 |
| D53-A07 | catalog 零 `REMOTE_READ`/`AUDIT_ONLY` → 两档规则仅单元层成立 | 申报 |
| KP8 | `ToolStatus.java:25`／`ToolReasonCode.java:20` 注释扩写 | L1 灰区，未做 |
| 真进程注入面 | §15-11 第三臂 NOT RUN；若要达成须授权"生产侧 `@ConditionalOnProperty` 注入器"（改 D-06 甲→乙） | L1 |
| 凭据 | D51 证据件 25 处＋本代扫到 2 处同源引用（`application.yml:22` 在册默认值、任务书 L32 引用） | 待 A/B/C/D 裁决 |
| pom 死配置 | `d53.e2e.run` / `d53.e2e.drill` 零消费者 | L2，未清理 |
| `ToolProperties.java:11` | 注释「本迭代 yml 不新增 app.tool 段」与实际脱节（前代既存） | 观察项，未改 |
