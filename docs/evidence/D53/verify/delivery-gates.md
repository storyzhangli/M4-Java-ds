# D53 交付门禁（任务书 §15 十四条 · 逐项件级定位）

迭代：D53 工具超时、限次与失败恢复　模块：`D53/D53_TTLAFR`　包根：`com.zl.d53`
基线：`git HEAD 8cfa00e49fd3509965aa32bd48706565d6ab49ad`（本轮零 commit、零 push）
判据原文：`docs/temp_docs/D53/D53-项目迭代任务书Prompt-工具超时、限次与失败恢复.md` §15（L408–L423）
统计口径：本件所有数字取自本轮现场实测命令输出，未引用 D51/D52 的结果数（跨代数字禁用）。

判定分级：**PASS**＝已执行并通过；**PARTIAL**＝部分臂达成，未达成面单独标注；**FAIL**＝执行但失败；**NOT RUN**＝未执行（不得写成通过）。

---

## 1 十四条逐项

### 1-1 策略与分类器落盘，区间/不等式生效（A2/A3）——**PASS**

| 要件 | 落点（实测） |
|---|---|
| `ToolRetryPolicy` 落盘 | `src/main/java/com/zl/d53/tool/config/ToolRetryPolicy.java`（新增件） |
| `ToolFailureClassifier` 落盘 | `src/main/java/com/zl/d53/tool/ToolFailureClassifier.java`（新增件，全静态、私有构造） |
| 区间生效 | `MAX_ATTEMPTS` 默认/下界＝1、上界＝3；`INITIAL_BACKOFF` 默认 500、区间 0..5000；`MAX_BACKOFF` 默认 2000、区间 0..10000；`DB_WRITE_ATTEMPTS_HARD_CAP=1`；越界异常前缀 `TOOL_CONFIG_INVALID:`（L75/80/84/88） |
| 不等式生效 | `validateBudgetInequality(9 参)`（L117 抛）；启动期单点由 `ToolRegistrationGuard` 执行 |
| 件级证据 | `ToolRetryPolicyTest` 25 例；`ToolConfigValidationTest` V-4（n=3＋默认退避＝250+9000+1500=10750 > 10000 必炸）；真进程 arm4 **exit=1** 原样报错（`evidence/D53/startup/smoke-arm4-inequality-result.txt`）——纸面推导升级为运行时事实 |

### 1-2 分级授权矩阵逐格有测试，含 `DB_WRITE`+TIMEOUT 否定格（A4/T3）——**PASS**

- `ToolFailureClassifierTest` 59 例，其中 4 档 `sideEffect` × 6 值 `ToolFailureKind` 的**全格参数化**；
- 否定格双点锁定：`ToolFailureClassifier.java:108-109`（`isRetryable` 首行 `if (sideEffect==DB_WRITE) return false;`，先于任何分类判定）＋ `ToolRetryPolicy#effectiveMaxAttempts` 写面恒 1；
- 端到端同格证据：`ToolRetryLoopServiceTest` T3（写面超时 → 端口恰好 1 次、态码不变）；真库侧由 A10-2 复核（见 1-5）。

### 1-3 `maxAttempts` 默认 =1 且 fail-closed（T10）——**PASS**

- 默认值 1（`MAX_ATTEMPTS_DEFAULT=1`）；非法/缺失配置回落 1 而非放开；
- `ToolConfigValidationTest` V-1「出厂默认配置必须通过校验，且默认态即『不重试』」；
- `ToolRetryLoopServiceTest` T1 默认等价臂：端口调用恰好 1 次、`ToolStatus`/`ToolReasonCode` 与改造前逐字一致；
- 真进程 arm1（零配置）guard 日志原文含 `maxAttempts=1 writeAttemptsHardCap=1`。

### 1-4 五类故障 T1–T6 全有臂，无一缺席——**PASS**

| 故障类 | `ToolFailureKind` | 单测臂 | 记录账可观测 |
|---|---|---|---|
| 离线 | `OFFLINE` | T2（只读面 maxAttempts=3 → 端口恰好 3 次、台账仍 1 行、`attemptCount=3`） | `faultKind=OFFLINE`＋`finalStatus=OK` |
| 超时 | `TIMEOUT` | T3 / T8a / T8b / T8c | `finalReasonCode=TOOL_TIMEOUT`（L-14 锁定，禁串 `TOOL_EMPTY`） |
| 限流 | `RATE_LIMITED` | T4 | `faultKind=RATE_LIMITED` |
| 重复/幂等命中 | `DUPLICATE` | T5（含"DUPLICATE markers 刻意不含裸词 `duplicate`"，保护 D51 幂等文案） | 同上 |
| 上游错误 | `UPSTREAM_ERROR` | T6（对 `REMOTE_READ` 不放行） | 同上 |
| 耗尽 | `RETRY_EXHAUSTED` | T2 尾臂（上界后不再投） | `attemptCount` 等于真实调用数（L285-286 逐格断言） |

注入面：`FaultInjectingToolPortExecutor`（`Fault` 7 值；工厂 `onCall/firstCall/always/sequence/stub/blocking`；观测 `callCount/injectedCount/lateCompletedCount/interruptReceivedCount`）。

### 1-5 真库取证件存在且双向结论如实（出现/未出现都记）——**PASS**

件：`evidence/D53/fault/timeout-side-effect-db.jsonl`（只追加，含失败历史未删）＋ `evidence/D53/db/db-facts.md`。

| 方向 | 臂 | 实测 |
|---|---|---|
| 副作用**出现** | A10-2 | 端口拖 4200 ms（`timeoutMillis=3000`）→ service `TIMEOUT/TOOL_TIMEOUT`，`attemptCount=1`（配 max-attempts=3 仍只投一次），真库 `COUNT(*)=1` |
| 出现后**不放大** | A10-3 | 超时后同参恢复 → `reused=true`、同 `draftId`、库面仍 1 行 |
| 副作用**未出现** | A10-6 | `signOut()` 无身份 → `DENIED / TOOL_DENIED_CONTEXT`、`attemptCount=0`、库面 0 行 |
| 副作用**未出现** | A10-7 | `dryRun=true` → 端口调用次数 0、库面 0 行（对照 `ToolInvokeService.java:314-319`） |
| 夹具收尾 | A10-5 | 仅删 `fault_code LIKE 'D53-TTLAFR-%'`（末轮删 4 行），零全表 DELETE、零建表、零 ALTER |

库面结构取证：MySQL **9.7.0-commercial** @ `127.0.0.1:3306/ai_db`，表 14 列、collation `utf8mb4_0900_ai_ci`、双 UNIQUE（`uk_two_ticket_draft_id`＋`uk_two_ticket_draft_key`）、`idempotency_key` 值即 `draft_id`（`CreateTicketDraftToolAdapter.java:102-103`）——把「重投换新键＝多一行脏草稿 / 用同键＝撞唯一键变假故障」写成必然性论证。

诚实申报：A10 首跑曾因基座用原生 MyBatis `Configuration` 跑 MP `BaseMapper` 而炸 `Invalid bound statement: TwoTicketDraftMapper.selectList`（4 红），改 `MybatisConfiguration`+`MybatisSqlSessionFactoryBuilder` 后通；两条记录都留在 jsonl 内，属发现过程证据。

### 1-6 重试计数有界 + 链时被消耗的实测数字（T7/T8）——**PASS**

- 计数有界：T2 上界＝3 实得 3；L-10 并发 16×5＝80 行全部可解析、无撕裂；T7 四门拒绝臂（参数/未知字段/权限/预算）`attemptCount=0`（L389 断言「无尝试必须如实记 0，禁记 1」）；
- 链时消耗：T8b 两次尝试墙钟计入，实测 `elapsedMillis ≥ 5900`；T8c 链剩 1800 ms 时把等待从 3000 收紧到剩余量，实测 `elapsedMillis < 2600`；
- 预算算式运行时化：真进程 arm4 报错原文含 `acquireWait=250 + 3×timeout=3000 + Σbackoff=1500 = 10750 ms > chainBudget=10000 ms`。

### 1-7 无无限循环三问全答（上界/不可绕过/不放大）——**PASS**

1. **上界**：`runAttempts` 的 `while (true)`（`ToolInvokeService.java:404`）唯一继续出口是 `shouldRetryAnotherAttempt`（L505-526），其中含 `attempt < maxAttempts`（L503 注释标明策略层上界，写面此处恒 1）；`maxAttempts` 由 `effectiveMaxAttempts`（L787）收敛到 1..3；每次迭代首行 `attempt++`（L405）⇒ 迭代数单调递增且被有限上界夹住。
2. **不可绕过**：重试环是 service 私有段，无外部入口；"是否可重试"的判定权威单点在 `ToolFailureClassifier`（全仓无第二处判定）；策略实例与快照同源由 V-10/V-12 锁定（禁装配读一套、运行用另一套）。
3. **不放大**：中断落在端口等待期 → 复位中断位后立即 break（L464），T9 实测 `elapsedMillis < 1800`（早于 2 s 阻塞结束）且 `interruptReceivedCount` 递增；中断落在取得许可期 → 走既有预算闸语义 `DENIED+TOOL_TIMEOUT`、端口零调用（T9b）；`AUTH_*` 越权不当可重试故障（L439-447 分类即 break）；V-9 断言失败恢复不给写面白名单开后门。

### 1-8 执行记录 ↔ 21 列台账同 traceId 对账一致（A8）——**PASS**

- L-11「跨账对账：台账行数恒 1/调用，记录账 `attemptCount` 随重试放大，**四键逐行相等**」（`traceId/requestId/toolName/`＋结局键）；
- L-12 两账必须分文件（同文件即「扩列」的等价违规）；L-13 记录账落点取 `app.tool.exec-record-path`（非第二套硬编码口径）；
- 21 列在册台账结构零漂移由 `ToolContractConsistencyTest` C 族（13 例）与 L-1/L-2 共同锁定；本代未对 21 列台账做任何扩列（D-02 乙案：另立执行记录账）。

### 1-9 闸名可区分性达成（`budgetGate`）——**PASS**

- 记录账第 9 组件即 `budgetGate`（`ToolExecutionRecord.java` L29-45 的 15 列序；L-1 锁键序、L-2 锁组件数 15）；
- 因 `reasonCode` 被预算闸复用为 `TOOL_TIMEOUT`（任务书 §16 第四条在册判断），单看响应码无法区分"许可期超时"与"执行期超时"；本代以 `budgetGate`＋`finalStatus`＋`faultKind` 三列组合区分：T9b（许可期）记 `DENIED` 且 `attemptCount=0`，T3/T8（执行期）记 `TIMEOUT` 且 `attemptCount≥1`；
- 该方案即 §14 D-02 乙案／D-03 乙的落地面（21 列不动、闸名单点新增在记录账）。

### 1-10 配置三处同值漂移断言存在（I9/F41）——**PASS**

- `D53StartupWiringTest.java:131`：`assertEquals(2, props.getMaxAttempts(), "配置→快照→生效值三处必须同值（禁第二取值源）")`；
- `ToolConfigValidationTest` V-10（快照与三键一致，写面收敛在快照层已生效）、V-11（测试轨 yml 必须覆盖四新键——配置面漏键＝生产能配、测试测不到）、V-12（挂载后 service 快照与策略实例同源）。

### 1-11 冒烟 ≥3：注入关（零差异）／注入开（可观测）／越界（逐字炸因）——**PARTIAL**

| 要求的臂 | 状态 | 件级证据 |
|---|---|---|
| 注入关（零差异） | **PASS** | arm1 零配置：guard 日志 `tool_registration_guard_ok ... maxAttempts=1 writeAttemptsHardCap=1`；配合 T1 行为逐字等价 |
| 越界（逐字炸因） | **PASS** | arm3 `--app.tool.max-attempts=9` → **exit=1**，原文 `TOOL_CONFIG_INVALID: max-attempts 越界（实测=9，合法 1..3，默认 1）`；arm4 只配 `max-attempts=3`（默认 500 退避）→ **exit=1**＋不等式算式 |
| 注入开（可观测） | **真进程面 NOT RUN** | §14 D-06 甲案：注入器只存在于测试源（`src/test/java/.../tool/fault/`），生产 classpath 无此类 ⇒ 真进程无法开注入。**代偿证据**：容器臂 A15-2/A15-3（真上下文内按开关注入并观测 `lateCompletedCount`/`interruptReceivedCount`）＋单测 T2–T6 记录账 `faultKind` 可观测面 |
| 附加（未在 §15 要求内） | **PASS** | arm5 `enabled=false` 启动成功但无 guard 日志行（整链缺席）；arm2 记录账落点随 `exec-record-path` 改变 |

合计真进程 5 臂（≥3 达标），脚本 `docs/temp_docs/D53/d53-smoke.ps1`＋结果件 `evidence/D53/startup/smoke-arm{1..5}-*-result.txt`＋`smoke-arms.json`（5 臂 verdict 全 PASS），汇总 `startup/smoke-summary.md`。凭据全程继承环境变量，脚本零口令字面。

### 1-12 前代回归本轮重执行，未引用 D51/D52 数字——**PASS（含口径声明）**

- 本轮现场重执行：`mvn -o -f D53/D53_TTLAFR/pom.xml test '-Dsurefire.spring.profile=tool'` → **`Tests run: 191, Failures: 0, Errors: 0, Skipped: 0` / BUILD SUCCESS / Total time 01:02 min**（`test/surefire-summary.md`＋原始日志 `docs/temp_docs/D53/full-test-suite.log`）；
- **回归口径必须说清**：开工基线实测本模块前代在册测试资产为 **0 件 / 0 例**（`scan/baseline.md` §1，测试资产断代第 4 次复现）。因此 191 例**全部是本代新增**，本轮**不构成"跑通前代测试"意义上的回归**；
- 前代行为等价性由三条代偿证据链承担：T1 默认态逐字等价、`ToolContractConsistencyTest` C-1…C-13 契约零漂移（含 matrix「不重试」文本命中面）、A10-1…A10-7 真库写面链路与幂等口径未变；
- 跨代数字引用核查：本代交付件中对 D51/D52 的引用仅为**在册契约文本与既有事实的指针**（如 matrix `evidenceAnchor` 字段原文、`uk_*` 列名），未把任何 D51/D52 的用例数、耗时、并发结果当作本轮实测值使用。

### 1-13 无明文口令入文件/日志/证据件；`INJECTED` 原文不透传 HTTP——**PASS（限定口径）＋ 2 处遗留上报**

扫描件：`docs/temp_docs/D53/credential-scan.ps1`（本轮现场执行）。方法：以环境变量**值本身**为比对基准（脚本、日志、输出全程零口令字面，输出即掩码），覆盖 `docs/evidence/D53`＋`docs/proj_docs/D53`＋`docs/temp_docs/D53`＋`logs/D53`＋`D53/D53_TTLAFR/src`，共 **521 个文件**。

| 结果 | 数值 |
|---|---|
| 精确命中（口令/Key 字面值） | **2 处** |
| 其中本代新增交付件 | **0 处**（两份文档、evidence/D53 全部件、logs/D53、5 件新增源码、11 件测试源均零命中） |

命中明细（均非本代引入）：

1. `D53/D53_TTLAFR/src/main/resources/application.yml:22` → `password: ${MYSQL_PASSWORD:<6 字符>}`。属前代在册的"占位符冒号后本机开发默认值"设计（该文件 L13 已成文），本轮该行零改动；
2. `docs/temp_docs/D53/D53-项目迭代任务书Prompt-工具超时、限次与失败恢复.md:32` → 任务书引用了上一条原文（前序窗口产物，属用户附件，本窗口未改、未删）。

**与 D51 悬挂项同源**：D51 证据件曾扫出 25 处明文凭据，处置 A/B/C/D 至今未决（`docs/evidence/D51/security/credential-scan.md`）。本轮不擅自动前代文件，列为待用户裁决。

`INJECTED` 传播面：`INJECTED` 词面在**测试源** 15 处（`FaultInjectingToolPortExecutor.java` 12＋`ToolRetryLoopServiceTest.java` 3）；生产源仅前代在册 `knowledge/vectorstore/FaultInjectingVectorStore.java:47,58`（受开关控制，本轮未动）；本代零新端点（D-09 甲案），`GlobalExceptionHandler` 的透传面（L50/58/66）只回 `BizException` 映射后的码与 message，本代未向其注入任何原始故障串。

### 1-14 工作区 diff 无越界；`temp_docs` 未被删；两份文档＋证据目录齐——**PASS**

- `git status --porcelain` 现 **16 行**：7 个 `M`（`ToolInvokeService` / `ToolBudgetPolicy` / `ToolProperties` / `ToolRegistrationGuard` / `application.yml` / `application-tool.yml`，另 `.gitignore` 属 §14 D-04 乙案授权的 D53 追加行）＋ 9 个 `??`（5 件新增主源码、`src/test/java/`、`docs/evidence/D53/`、`docs/proj_docs/D53/`、`logs/D53/`）；**无一项落在授权范围外**；
- `git rev-parse HEAD` = `8cfa00e49fd3509965aa32bd48706565d6ab49ad`，与开工基线同值 ⇒ **零 commit、零 push**（开工留痕 `evidence/D53/git/baseline-status.txt`；已入库台账件清单 `evidence/D53/git/tracked-ledgers.txt`，本轮未执行 `git rm --cached`）；
- `temp_docs` 零删除：`docs/temp_docs/D53` 现 12 件（含本窗口新增 `credential-scan.ps1` 与三份 `patch-*.ps1`），`docs/temp_docs/D51` 9 件在位；`logs/D53/smoke-*.log` 保留；
- 交付面齐：`docs/proj_docs/D53/` 两份（D53-01 全量信息与操作 24494 B／413 LF、D53-02 故障注入与恢复实践指南 14699 B／233 LF，均纯 LF 无 BOM）＋ `docs/evidence/D53/` **8 个子目录 / 18 件**（`scan/ db/ fault/ git/ startup/ test/ verify/ iteration_records/`，本件与 `D53_state_R01.md` 各 1 件）。

---

## 2 L1 硬熔断项：本轮零动作（如实清单）

| 熔断项 | 本轮动作 | 说明 |
|---|---|---|
| 建表 / ALTER / 改名 | **零** | 仅复用 D51 建的 `two_ticket_draft`；A10 只读＋可寻址夹具 DML |
| 扩封闭枚举（`ToolStatus`/`ToolReasonCode`/`ToolSideEffect`） | **零** | 新增的是**独立**枚举 `ToolFailureKind`（6 值），未动既有封闭枚举 |
| 改 catalog / matrix（v7） | **零** | D-07 甲案；`ToolContractConsistencyTest` C 族锁现状 |
| 改 21 列在册台账结构 | **零** | D-02 乙案：另立 15 列执行记录账，分文件（L-12） |
| 改 D52/D45 冻结件原文 | **零** | 前代证据件只做**追加式勘误**（`scan/baseline.md` §8、`scan/u-table-closeout.md` E 节） |
| 任何 git 写 | **零** | HEAD 未变 |
| 以 H2/替身库顶替真库 | **零** | A10 直连真 MySQL；不可达即 `Assumptions` 跳过并记 NOT RUN |
| 改 `pom.xml` / 增删依赖 | **零** | 本轮纯 JDK 实现，未引 `spring-retry`（L2 可调但未触发需求）；`-o` 离线全绿即旁证 |

---

## 3 待用户裁决（本代未擅自动）

| 编号 | 事项 | 层 | 现状 |
|---|---|---|---|
| D53-A01 | 只读面是否需把逐工具重试策略写进 matrix（v7→v8） | L1 | **本代结论：写面无需**——matrix `create_ticket_draft` 行 `retryPolicy` 原文已写明「不重试——且禁调用方自动重放……禁框架侧静默重放制造额外台账行」，与本代实现逐字同向；只读面是否补写待裁决 |
| D53-A02 | catalog `module="D53/D53_WODAIK"` 与实建 `D53_TTLAFR` 不符（骨架第 6 次复发） | L1 | 未改，C-8 仅锁现状 |
| D53-A07 | catalog 内零 `REMOTE_READ` / 零 `AUDIT_ONLY` 工具 → 该两档分级规则仅单元层成立 | 申报 | 无待办，已如实申报 |
| KP8 注释扩写 | `ToolStatus.java:25` / `ToolReasonCode.java:20` 的「不重试（KP8）」注释 | L1 灰区 | 未做（属动前代冻结件注释面） |
| 前代凭据 | D51 证据件 25 处 + 本代扫到的 2 处同源引用 | 安全 | 处置 A/B/C/D 待决 |
| §7 T1 期望冲突 | 任务书 §7 T1 期望 `DENIED`，冻结映射给 `UNSUPPORTED` | 契约 | 本轮以代码为准断言 `UNSUPPORTED`，列为口径分歧 |
| `d53.e2e.run/drill` | pom 内两键全测试树零消费者＝死配置 | L2 | 仅记扫描事实，未清理 |
---

## §15 追加核（缺陷扫描整改轮 R03）

本轮不重开新门禁，只对**受整改影响的在册判据**重新取证；判定口径不变（PASS／FAIL／PARTIAL／NOT RUN 四码不互洗）。

| 在册判据 | R02 结论 | 整改后（R03） | 依据 |
|---|---|---|---|
| 测试族例数 ≥ 70 | PASS（191） | **PASS（215）** | `test/surefire-summary.md` R03 节 + `q-fix-full-suite.log` |
| 启动自检不等式（I8） | PASS | **PASS，且覆盖面扩大**：新增逐工具轴（`maxAttempts>1` 才启用） | `startup/smoke-summary.md` 追加节 R6/R4；单测 Q1-1/Q1-2/Q1-3 |
| 默认态零行为差异（零配置零差异） | PASS | **PASS**——R1 臂逐工具门禁未触发；`ToolConfigValidationTest` 32 例零改动 | R1 结果件 + 全量重跑 |
| 分类器 allowlist 不放宽（F21） | PASS（按当时词面） | **PASS，且收紧**：裸 `429`/裸 `socket` 误触面已消除 | `ToolFailureClassifierTest` 76 例（Q2 族 16 例为负向专臂） |
| I6 副作用未知态可观测 | **PARTIAL**——仅测试注入器计数，生产侧零观测 | **PASS**——生产侧 `portLateCompletionTotal()` + WARN `tool_port_late_completion`，且不进 HTTP 响应/不进 21 列台账（I5 未破） | T8d／T8e；`ToolInvokeService.java:407/424/450-452/480/805` |
| 记录账写失败可见 | PASS | **PASS（不变）**；Q5 拟加的启动硬门禁按在册裁决 V-7 **回滚** | `ToolProperties.requireValid()` 注释块 + V-7 原断言 |
| 注释与契约文本一致 | PASS | **PASS（本轮 3 处更正）**：matrix 键数「词面 8/结构键 7」、断言族指针 V-1+C 族、跨账指针 L-11 | `defect/defect-scan.md` Q4 |

新增 NOT RUN（如实挂账，不得当通过）：Q7 locale 独立进程臂、生产侧迟到完成 WARN 的真进程取证
（本轮零新端点，§14-D09 甲案）。详见 `verify/quality-report.md` §3.5。