# D53 质量报告（缺陷扫描整改轮 R03）

仓库：`E:\AI\project\AI-Learning-two-lp\M4-Java-ds`　模块：`D53/D53_TTLAFR`
HEAD：`8cfa00e49fd3509965aa32bd48706565d6ab49ad`（**本轮零 commit、零 push**）
执行环境：JDK 21（`D:\SoftwareInstall\JDK\JDK21`）、Maven 3.9.16（`-o` 离线）、`MAVEN_OPTS=-Dfile.encoding=UTF-8`
判定三态口径：**PASS**＝已执行并通过；**FAIL**＝已执行并失败（附实际错误）；**NOT RUN**＝未执行，不得描述为通过。

## 1. 实际扫描发现

1. **扫描面**：本代新增/改造 8 件主源码 + 契约面（catalog/matrix/21 列台账）grep 对账。
   手法为逐件精读 + 断言核对，未使用外部扫描器（本轮零新依赖、零插件）。
2. **命中 7 项**（Q1–Q7），其中真缺陷 4 项（Q1/Q2/Q6/Q7）、一致性缺陷 1 项（Q3）、文档型 1 项（Q4）、
   扫描命中但被在册裁决否决 1 项（Q5）。定级、症状、修法、逐条证据见 `evidence/D53/defect/defect-scan.md`。
3. **零命中项**（如实记录）：记录账序列化/编码/并发/写失败可见性 4 轴零缺陷；`chainText` 深度上限有效；
   `exhausted` 四条件与 `finishSpecless` 唯一出口成立；catalog 7 枚工具 `timeoutMillis` 全为 3000（现值巧合与 properties 相等）。
4. **本代既有在册问题未新增亦未消除**：`module` 错值（O-4）、matrix 契约文本张力（D53-A01）、
   工具轨整体上下文不可启动的两键耦合、`d53.e2e.*` 死配置——均在本代扫描件挂账，本轮不动。

## 2. 修改内容与结构

本轮改动 **6 个主源码件 + 3 个测试件**，绝对路径（前缀 `E:\AI\project\AI-Learning-two-lp\M4-Java-ds\D53\D53_TTLAFR\src\`）：

| 文件 | 本轮净变化 | 新增/修改对象 | 行尾/编码（实测） |
|---|---|---|---|
| `main\java\com\zl\d53\tool\config\ToolRetryPolicy.java` | +66 行（177→243），14161 B | 新增 `clampAttempts`、`record AttemptCeiling`、`perToolWorstCaseViolations`；改 `validateBudgetInequality`/`totalBackoffMillis` 钳制口径；javadoc 更正 | 纯 LF、无 BOM、CRLF=0 |
| `main\java\com\zl\d53\tool\ToolFailureClassifier.java` | +40 行（167→207），10407 B | 标记表收窄（去裸 `429`/裸 `socket`，补 `toomanyrequests`）；新增 `RATE_LIMIT_CONTEXT_MARKERS`、`STATUS_CODE` 正则、`isRateLimitStatusCode`；`classify` 限流分支改判 | 纯 LF、无 BOM |
| `main\java\com\zl\d53\tool\config\ToolRegistrationGuard.java` | +27 行（220→247），13470 B | `afterSingletonsInstantiated` 内挂 FIX-Q1 逐工具校验（L96 起，门控 `maxAttempts>1 ∧ executor 在位`） | 纯 LF、无 BOM |
| `main\java\com\zl\d53\tool\ToolInvokeService.java` | +33 行（929 行现测，numstat +34/−1），52476 B | `runAttempts` 增 `traceId`；新增 `gaveUp`/`currentAttempt`/迟到 WARN/`portLateCompletions`+`portLateCompletionTotal()`；L618 `Locale.ROOT` | 纯 LF、无 BOM |
| `main\java\com\zl\d53\tool\config\ToolProperties.java` | +11 行（263 行现测） | Q5 修法**回滚**并改为登记在册裁决的注释块 | 纯 LF、无 BOM |
| `main\java\com\zl\d53\tool\audit\ToolExecutionRecord.java` | +1 行（68 行现测），3153 B | javadoc 跨账对账指针 T8 → L-11 | 纯 LF、无 BOM |
| `test\...\config\ToolRetryPolicyTest.java` | 25 → **30 例**，15268 B／294 行 | Q3-1、Q3-2、Q1-1、Q1-2、Q1-3 | 纯 LF |
| `test\...\ToolFailureClassifierTest.java` | 59 → **76 例**，16505 B／333 行 | Q2-1…Q2-6（参数化 16 例） | 纯 LF |
| `test\...\ToolRetryLoopServiceTest.java` | 33 → **35 例**，39200 B／668 行 | T8d、T8e | 纯 LF |

**未改动面（逐项确认）**：`pom.xml` 零改动（本轮无需求驱动，L2 可调但未用）；`tool-catalog.json`、
`tool-permission-matrix_v6.md`、21 列台账 schema、`ToolSideEffect`/`ToolStatus`/`ToolReasonCode`/`ToolFailureKind`
四个封闭枚举、`ResultCode` 码值——**全部零改动**（L1 硬熔断未触碰）。
`git status --porcelain` 实测（HEAD 不变）：跟踪面 `M` 共 7 件，其中**本轮只触到 3 件**
（`ToolInvokeService` / `ToolProperties` / `ToolRegistrationGuard`），其余 4 件
（`.gitignore` / `application.yml` / `application-tool.yml` / `ToolBudgetPolicy`）是迭代主体改动、本轮零触碰；
本轮另外改到 3 件本代新增未跟踪件（`ToolRetryPolicy` / `ToolFailureClassifier` / `ToolExecutionRecord`）。
`core.autocrlf=true` 报出的 LF→CRLF 提示是 git 侧换行策略，工作区实测文件仍是纯 LF（已按件回读字节核对）。

## 3. 验证结果（本轮全部现跑，禁引用前轮数字充当）

### 3.1 编译

| 命令 | 结果 | 状态 |
|---|---|---|
| `mvn -o -f D53/D53_TTLAFR/pom.xml test-compile` | BUILD SUCCESS，45.542 s；WARNING 仅 2 条（O-2 两处前代在册过时 API） | **PASS** |

### 3.2 全量单测（含容器臂与真库臂）

```powershell
mvn -o -f D53/D53_TTLAFR/pom.xml test
```

终局两次重跑（第二次含其后的 javadoc 更正）：
`Tests run: 215, Failures: 0, Errors: 0, Skipped: 0` / BUILD SUCCESS / **01:20 min**（`q-fix-full-suite.log`）
`Tests run: 215, Failures: 0, Errors: 0, Skipped: 0` / BUILD SUCCESS / **01:06 min**（`q-fix-final.log`，**本报告判定所依据的终态**）
整改前基线日志 `full-test-suite.log`（191 例）原样保留，三份并存不覆盖。

逐类分布（口径＝`target/surefire-reports/TEST-*.xml` 的 `tests` 属性，**不取 `.txt` 汇总行**——
`D53StartupWiringTest.txt` 因嵌套类报 `Tests run: 0`，XML 真值 7）：

| 类 | 例数 | 整改前 | 本轮增量 | F/E/S | 状态 |
|---|---|---|---|---|---|
| `ToolRetryPolicyTest` | 30 | 25 | +5 | 0/0/0 | PASS |
| `ToolFailureClassifierTest` | 76 | 59 | +17 | 0/0/0 | PASS |
| `ToolRetryLoopServiceTest` | 35 | 33 | +2 | 0/0/0 | PASS |
| `ToolConfigValidationTest` | 32 | 32 | 0 | 0/0/0 | PASS |
| `ToolContractConsistencyTest` | 13 | 13 | 0 | 0/0/0 | PASS |
| `ToolExecRecordLedgerTest` | 14 | 14 | 0 | 0/0/0 | PASS |
| `D53StartupWiringTest` | 7 | 7 | 0 | 0/0/0 | PASS |
| `D53DbTimeoutSideEffectTest` | 8 | 8 | 0 | 0/0/0 | PASS |
| **合计** | **215** | 191 | **+24** | **0/0/0** | **PASS** |

加和核对：30+76+35+32+13+14+7+8 = 215 ✓ 与汇总行一致。

### 3.3 真进程启动复验（4 臂，本轮新跑）

脚本 `docs/temp_docs/D53/d53-q-smoke.ps1`；日志 `logs/D53/q-smoke-*.log`；结果件 `docs/evidence/D53/startup/q-smoke-*-result.txt`。

| 臂 | 配置 | 期望 | 实测 | 状态 |
|---|---|---|---|---|
| R1 | 默认（`n=1`） | 启动成功 + guard OK | `Started D53SpringAiApplication`；guard 行 `maxAttempts=1 writeAttemptsHardCap=1`；逐工具门禁**未触发** | **PASS** |
| R2 | `n=2` + 零初始退避 + 自定义记录账路径 | 启动成功 | 启动成功；guard `maxAttempts=2`；`execRecordPath=…q-smoke-R2-exec-record.jsonl` | **PASS** |
| **R6** | `n=2, timeout-millis=1000, backoff=0/0, chain-budget=2500` | **拒绝启动**且报「逐工具」文案 | `TOOL_CONFIG_INVALID: 逐工具最坏链时越出链预算（chainBudget=2500 ms，越界工具=[create_ticket_draft（n=1, worst=3250）, get_device_status（n=2, worst=6250）, …]）`，exit=1 | **PASS**（Q1 修复生效，且旧算式此组会放行） |
| R4 | `n=3`（其余默认） | 拒绝启动且报全局不等式文案 | `重试最坏耗时越出链预算（acquireWait=250 + 3×timeout=3000 + Σbackoff=1500 = 10750 ms > chainBudget=10000 ms）`，exit=1 | **PASS**（文案已按 Q3 改打钳制后 n 与实际退避和） |

### 3.4 真库面

本轮**未新增真库写入**，A10 八臂（8 例，含双向取证）随全量重跑执行并通过 → **PASS**。
连接事实沿用 `evidence/D53/db/db-facts.md`：MySQL 9.7.0-commercial @ 127.0.0.1:3306/ai_db，
`two_ticket_draft` 14 列双 UNIQUE；本轮零建表、零 ALTER、零全表 DELETE。

### 3.5 NOT RUN 项（禁当通过）

| 项 | 状态 | 原因 |
|---|---|---|
| Q7 locale 独立进程臂（tr/az 缺省 locale） | **NOT RUN** | 见 O-5；单测内改全局默认 locale 会污染同类其他臂 |
| 生产侧 `tool_port_late_completion` WARN 的真进程取证 | **NOT RUN** | 需 HTTP/端点触发一次超时；§14-D09 甲案本轮零新端点，等价证据为 T8d/T8e 容器外单测 |
| 「注入开」真进程故障注入臂 | **NOT RUN** | D-06 甲案注入器仅测试源，生产 classpath 无此类（待用户裁决是否授权移至生产侧） |
| E2E 真模型轨 | **NOT RUN** | `pom.xml` 的 `d53.e2e.*` 零消费者（死配置，已挂账） |

### 3.6 FAIL 项

**本轮无 FAIL。** 过程中出现 2 次测试自身算式写错（`clampAttempts(-5)` 期望值、Q1-1 把 AUDIT_ONLY 3000 当成不越界），
由 `q-fix-targeted-1.log` 原样记录（`Tests run: 106, Failures: 2`），修的是**测试断言**而非生产代码——
失败历史保留不删，两份日志均在 `docs/temp_docs/D53/`。

## 4. 已知边界与遗留事项

1. **L1 未动面**：建表/ALTER、封闭枚举扩值、catalog/matrix/21 列台账、前代冻结件原文、任何 git 写——本轮零触碰。
2. **待用户裁决（沿用前轮，本轮未新增请求）**：matrix v7→v8（只读面表达逐工具策略）、
   `catalog.module` 错值（O-4）、`d53.e2e.*` 死配置清理、`ToolStatus.java:25`/`ToolReasonCode.java:20`
   KP8 注释扩写（动前代冻结件注释面）、注入器移至生产侧、凭据在册形态（`application.yml:22` 占位符默认值）处置口径。
3. **本轮引入的新边界**：逐工具门禁只在 `n>1` 生效（O-1 已说明理由）；`portLateCompletionTotal()` 是
   **只增不减**的进程内计数，无落盘、无跨重启持久化，重启归零；`isRateLimitStatusCode` 的语境门是**保守**设计——
   真限流若既无语境词也无 `toomanyrequests` FQN 会归 UPSTREAM_ERROR，对只读面表现为「少重试一次」。
4. **证据文件清单（本轮新增）**：`docs/evidence/D53/defect/defect-scan.md`（本件）、
   `docs/evidence/D53/verify/quality-report.md`（本件）、`docs/evidence/D53/startup/q-smoke-{R1,R2,R6,R4}-result.txt` +
   `q-smoke-arms.json`；`docs/temp_docs/D53/` 新增 4 份日志 + 2 份脚本（`q-fix-targeted-{1,2,3}.log`、
   `q-fix-full-suite.log`、`d53-q-smoke.ps1`、`patch-docs-Q{,2}.ps1`）。**均禁自动删除**（用户明令）。
5. **文档同步**：`docs/proj_docs/D53/D53-01`（24494→29349 B，+4855，含 §9 Q 族整改表与 §7.3 两行判定）、
   `D53-02`（14699→17029 B，+2330，含 §8 两个新观测面），并把 7 处源码行号引用、3 处例数（59→76、25→30、33→35）、
   3 处总数（191→215、01:02→01:20）对齐到本轮实测口径。