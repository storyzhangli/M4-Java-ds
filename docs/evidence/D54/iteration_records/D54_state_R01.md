# D54 状态记录 R01（Tool Calling 阶段验收）

- 生成时间：2026-12-08（Asia/Shanghai）
- 代际：D54　模块：`D54\D54_ToolCalling_SA`　基线 HEAD：`cb903bd`（branch `master`，起点 porcelain 0）
- 本轮性质：**迭代执行**（桥接 + 验收），零 git 写、零建表/ALTER、零扩封闭枚举、零改冻结件原文
- 技术栈实测：JDK 21.0.9 / Maven 3.9.16 / Spring Boot + Spring AI **1.1.8** / MyBatis-Plus / MySQL **9.7.0-commercial**

## 1 动作表完成度（任务书 §11）

| 动作 | 状态 | 件 |
|---|---|---|
| A1 基线复扫 | **PASS** | `..\scan\baseline.md`（9607 B / 135 行） |
| A2 夹具前缀与骨架复核 | **PASS** | baseline §5；六出口拓扑复核成立但行号整体漂移（§6 表） |
| A3 六出口拓扑 | **PASS（含更正）** | 实为 **7 出口**（4 授权 + 4 未授权）；第 7 出口未断言 → G-02 |
| A4 桥接件一 `CatalogBackedToolCallback` | **PASS** | 17191 B；schema 原文 + SHA 自检；永不 throw |
| A5 桥接件二 `CatalogToolCallbackProvider` | **PASS** | 9782 B；名集全等 + chainId/hop 账 |
| A6 装配 `ToolCallbackConfiguration` | **PASS** | 单条 `@ConditionalOnProperty(name={enabled,model-facing})` |
| A7 守卫第六方改造 | **PASS** | `ToolRegistrationGuard` 21572 B；四不变量 + `TOOL_MOUNT_INVALID` |
| A8 yml 两键 | **PASS** | `app.tool.model-facing` + `spring.ai.tools.throw-exception-on-error` |
| A9 注入点改造 | **PASS** | `DeepSeekAiChatService:397` 唯一注入；provider 为 null 时逐字返回原表达式 |
| A10 移植 D53 测试族 | **PASS** | 11 件 / **215 例**（`port-d53-tests.ps1`，本代重跑非沿用） |
| A11 本代测试族 T-B/T-D/T-F/T-H/T-K/T-L | **PASS** | 42+33+17 = 92 例 |
| A12 冒烟 ≥4 含 2 必炸 | **PASS（超额 7 臂）** | `ModelFacingSmokeTest` 7 例，3 枚必炸负向 |
| A13 真库三臂 + 六场景 | **PASS** | 6 例；`verify\e2e-toolcalling-report.json` summary PASS=6 |
| A14 目录附录 | **PASS** | `verify\catalog-appendix.md`（6203 B，JSON 现读 + 反射，含 7 枚/17 键对账与 schema 字节表） |
| A15 A15 超时可观测（D53 遗留 B） | **PASS（结项）** | 真 JVM `tool_port_late_completion` WARN + `portLateCompletionTotal=1` |
| A16 工作区与登记面复核 | **PASS** | `..\git\porcelain-after.txt`（M=6 / ??=48）+ 终态追加件 `..\git\porcelain-final.txt`（M=6 / ??=66）；**pom.xml、tool-catalog、matrix、schema、logback、Disabled\*Adapter、台账列定义件全部零命中**；M 六件＝`.gitignore` + e2e 两件（待追认）+ `DeepSeekAiChatService` + `ToolRegistrationGuard` + `application.yml` |
| A17 全量重跑 + 双口径 | **PASS（附口径申报）** | **320 例 / 0F 0E 0S / BUILD SUCCESS**；控制台 14 行 vs XML 13 件已解释 |
| A18 两份交付文档 | **PASS** | `proj_docs\D54\D54-01*.md`（20008 B）+ `D54-02*.md`（18855 B） |
| A19 locale 臂（D-10 丙） | **NOT RUN** | 按 D-10 甲挂账（Q7 同源缺陷） |
| A20 演示包（脚本+台本+JSON） | **PASS** | `d54-demo-walkthrough.ps1` 四步跑通；`demo\transcript.md` 8986 B + 4 份 step JSON |
| A21 E2E 承载件 | **PASS（含待追认）** | `E2eScenario` 12→18；`E2eScenarioRunner:159` 补 notRun 分支（§17.4 未列） |
| A22 D54 自身依赖树复现 | **PASS** | `..\scan\dep-tree-full.txt` 17508 B 逐字含 `spring-ai-autoconfigure-model-tool:jar:1.1.8:compile` |
| A23 验收判据件 | **PASS** | `verify\acceptance-checklist.md` 11090 B：16 PASS / 2 PARTIAL / 0 FAIL |
| A24 桥接复用已加载 catalog | **PASS** | 用 `LoadedCatalog.schemas()/schemaSha256()`，未生第二份 schema |

## 2 回归终值

| 口径 | 值 |
|---|---|
| 全量 `mvn -o test` | **320 例，0 失败 / 0 错误 / 0 跳过，BUILD SUCCESS**——终版 `full-run4.log` 203849 B（晚于全部测试侧补丁）；`full-run3.log` 203695 B 为补丁前同值轮次，两件并存 |
| 分组 | 移植 215 + 本代新建 105（`MountSetGuardTest 42` / `CatalogCallbackInvokeTest 33` / `StubModelToolLoopTest 17` / `ModelFacingSmokeTest 7` / `ModelFaceDbAcceptanceTest 6`） |
| 对账 | 控制台 14 行 / XML 13 件，相加均 = 320；差异是 `@Nested` 拆行（`D54StartupWiringTest` 0 例显示名行） |
| 失败史 | `full-run1.log`（跨连接撞 `uk_two_ticket_approval_id`）、`db-accept-run1..8.log` 全部**保留不删**（证据只追加） |

## 3 本轮唯一红→绿根因（登记）

测试侧多连接手工装配 + 直 new `TicketApprovalWriter` 使 `@Transactional` 无代理，
重放臂在另一条连接上读不到刚提交的审批行与已翻转的草稿态，二次 INSERT 撞唯一索引。
定性：**测试装配边界，非重放判定缺陷**。处置：新增 `D54TestKit#approvalServiceShared`
（单连接，对齐生产语义）用于 §5 断言，**保留**多连接口径持续暴露边界；生产码零回改。
库侧参数实测 `REPEATABLE-READ` / `@@autocommit=1`（JDBC 探针现读）。

## 4 缺口与偏离（L0 如实）

| 编号 | 内容 |
|---|---|
| **G-01** | 无身份拒绝不写 21 列台账、不写执行记录（实测 0 行），模型面回执无 traceId 键；前代既有行为，本代钉现状未改生产码 |
| **G-02** | 第 7 模型出口 `streamChat(ChatInvocation)`（`:185`）未列入 §17.2、且"零工具"未被断言 |
| **G-03** | 审批原子性本体 **NOT RUN**（无 Spring 事务代理） |
| **口径更正 1** | 链轴改用 **chainId**；"requestId 由本轮 traceId 派生"在现契约不可达（`ToolInvocationRequest` 仅 4 组件） |
| **口径更正 2** | `attemptCount` **不外显于模型面视图**（`ToolCallLedgerEntry` 无该字段）；§5 判定落执行记录面 =1 |
| **口径更正 3** | S14 判据与 matrix v7 冲突 ⇒ 改取 CONTEXT/ROLE/SCOPE 三支 |
| **口径更正 4** | 超时判定权威是 catalog `spec.timeoutMillis`，`app.tool` 全局键压不过它 |
| **申报 1（已消解）** | 曾出现「320 全量日志（`full-run3.log`）早于 `boundaries` 文案补丁；补丁后仅重跑 `ModelFaceDbAcceptanceTest`（6/6 绿）+ 演示步（`MountSetGuardTest`/`StubModelToolLoopTest` 全绿），**未再跑 320 全量**。变更仅限该测试内报告文案常量，无生产码改动 |
| **申报 2** | `e2e-toolcalling-report.json` 为测试生成件，随 JVM 默认 **CRLF**（159 处）、无 BOM，属原始证据，未改写 |
| **申报 3** | 真模型演示臂 **NOT RUN**（D-05 乙），文档与报告均未写成已跑 |
| **申报 4** | 本代**未生成录屏**；`media\D54\D54-toolcalling-demo.mp4` 须由用户执行演示脚本自行录制 |
| **卫生债** | 本代自造的 `ApprovalProbe.java`/`ApprovalProbe2.java`/`probe-approval*.ps1` 内含 yml 默认口令字面值（虽属在册默认值，仍违"禁明文入代码"纪律）；已改用 `D54DemoDbProbe.java` 现场取 yml 且不打印口令。**旧件未删**（temp_docs 禁自动删，交用户处置） |

## 5 待用户拍板 / 追认（7 条，与文档 1 §8.4 同步）

1. `E2eScenarioRunner` 连带改动（`:159` notRun 分支）是否追认；
2. chainId 链轴口径是否接受（真链轴注入须授权改 L1 契约）；
3. 是否授权改写 `E2eScenario.java` 的 S14 枚举文案以对齐 matrix v7；
4. D-05 是否改判甲并提供 `AI_API_KEY`（外呼与费用）；
5. `two_ticket_approval` 历轮残留行（全表现值 20）是否授权清理（DML 逐项）；
6. `logs\D54\` 内 M3 跨仓残留（约 411 KB）与 `temp_docs\D54\` 含明文口令探针是否由用户删除；
7. G-02 第 7 出口断言是否纳入 D55。

## 6 交付件清单

```
docs\proj_docs\D54\D54-01_ToolCalling阶段验收全量信息与操作.md   20008 B / 283 行 / LF / 无 BOM
docs\proj_docs\D54\D54-02_ToolCalling验收实践指南与演示脚本手册.md 18855 B / 223 行 / LF / 无 BOM
docs\evidence\D54\verify\acceptance-checklist.md                11090 B / 18 项判据
docs\evidence\D54\verify\catalog-appendix.md                     6203 B / 现读生成
docs\evidence\D54\scan\baseline.md + dep-tree-full.txt
docs\evidence\D54\test\surefire-summary.md
docs\evidence\D54\startup\ + db\ + chain\ + observability\ + git\
docs\evidence\D54\demo\step1..4.json + stub-tool-calls-raw.json + transcript.md
docs\evidence\D54\verify\e2e-toolcalling-report.json + s13..s18-*.json + scenario-summary.txt
docs\temp_docs\D54\d54-demo-walkthrough.ps1 + 全部补丁脚本与 mvn 日志（含失败史，未删）
```

## 7 下一步建议（D55）

优先级顺序：① 审批原子性真事务臂（含四码触发臂）② 第 7 出口断言补全 ③ 链轴正规化
（须授权改 `ToolInvocationRequest`）④ 仓卫生三件（catalog `module` 错值、logback
`LOG_HOME` 跨仓默认、`d53.e2e.*` 死配置）⑤ locale 臂与 A19 ⑥ 台账 `git rm --cached`（D-04 丙）。
