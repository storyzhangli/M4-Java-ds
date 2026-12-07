# D54 §15 验收判据逐项件级定位（18 项，禁"未发现"空断言）

- 判据源：`docs\temp_docs\D54\D54-项目迭代任务书Prompt-ToolCalling阶段验收.md` §15（L462–L481）。
- 状态码含义：**PASS**=已执行并通过；**FAIL**=已执行但失败；**NOT RUN**=未执行；
  **PARTIAL**=判据的一部分有件级证据、另一部分待用户追认或未断言。四码不互洗（L0）。
- 全量回归终值：**320 例（移植 215 + 本代新建 105），0 失败 0 错误 0 跳过，BUILD SUCCESS**（终版 `full-run4.log`，晚于 boundaries 文案补丁后重跑复现 320/0F/0E/0S），
  日志与控制台/XML 双口径对账见 `..\test\surefire-summary.md`。

| # | 判据（原意摘述） | 状态 | 件级定位 |
|---|---|---|---|
| 1 | F01「零挂载」在 D54 终态必须被证实为已改：`model-facing=true` 时 options 确实携带 7 枚回调；`=false` 时与骨架逐字段零差异 | **PASS** | `StubModelToolLoopTest#authorizedExitCarriesExactlySevenCallbacks`（T-L-1）+ `#zeroDiffWhenProviderAbsent`（T-L-5，逐字段比对）；容器面 `ModelFacingSmokeTest#bridgeMountsWhenBothSwitchesOn`（SMOKE-2）；注入点 `DeepSeekAiChatService:397` |
| 2 | 挂载集名集 == catalog 7 枚，且 `Disabled*` 零抢注 | **PASS** | `MountSetGuardTest` 42 例（含 C-8 catalog 名集对账、T-B 挂载名集全等、Disabled 排除）；真进程守卫日志行 `..\demo\step1-mount.json` 的 `guardLogLineMounted` |
| 3 | 模型面每次调用在 21 列台账有行、在执行记录有行、两者同 traceId | **PASS** | `StubModelToolLoopTest#threeWayTraceIdConsistency`（T-H-3）；逐跳证据 `..\chain\chain-trace.jsonl`（4 行）；S13 断言明细「双账同 traceId 且链账一致」见 `e2e-toolcalling-report.json` |
| 4 | `create_ticket_draft` 经模型面 attempt 恒 1（I7）且落 `PENDING_APPROVAL`（I6） | **PASS（含口径更正）** | 真库臂 `ModelFaceDbAcceptanceTest#dbArmOneCreatesDraftThroughModelFace`（DB-1）与 `#dbArmTwoIdempotentReplayThroughModelFace`（DB-2）；`attemptCount=1` 落**执行记录面** `ToolExecutionRecord#attemptCount`——模型面视图不外显该键（`CatalogBackedToolCallback` 类注释已申报，报告 boundaries 同步） |
| 5 | 六场景全部有 E2E 枚举项 + 四态判定 + 归因码 | **PASS（附 1 项待追认）** | `E2eScenario` 扩 S13–S18（12→18）；判定件 `..\verify\e2e-toolcalling-report.json`（summary PASS=6/FAIL=0/BLOCKED=0/NOT_RUN=0）+ 逐场景 `s13-*.json..s18-*.json`。**待追认**：`E2eScenarioRunner:159` 的 `notRun` 分支系扩枚后的编译必需连带改动，§17.4 未列（见下第 15 项） |
| 6 | 无权限场景端口 `callCount` 不涨（负向必证"没执行"） | **PASS** | `CatalogCallbackInvokeTest` 预算拒臂（取许可阶段即拒，端口零调用，`callCount` 期望实测改 1）+ `StubModelToolLoopTest#modelFaceWriteWithoutIdentityIsRefused`（AUTH-1：无身份 → 写端口零调用、草稿视图不出现）；S14 三支（CONTEXT/ROLE/SCOPE）见 `verify\s14-auth-denial.json` |
| 7 | 空检索 `status=EMPTY` 且 `items=[]`，禁 OK 伪装 | **PASS** | `StubModelToolLoopTest#emptySearchArmWritesEvidence`（CHAIN-2）+ 证据 `..\chain\negative-empty.jsonl`；S15 判定件 `verify\s15-empty-search.json` |
| 8 | 工具失败映射既有 `ToolReasonCode`，零新码（I3） | **PASS** | S16 判定件 `verify\s16-fault-both-faces.json`（模型面与 HTTP 面码同源同值）+ `..\chain\negative-fault-model-face.jsonl`；`ToolReasonCode` 基数 12 零扩值（`ToolContractConsistencyTest` 13 例在册断言） |
| 9 | 重复请求真库对账：第二次零新增行 + 同 `draftId`，给出 `SELECT COUNT(*)` 前后值 | **PASS** | DB-2 臂 + 逐轮对账行 `..\db\db-recon.txt`（`countBefore`/`countAfter`/`draftId`/`rowCountByKey`）；S17 判定件 `verify\s17-idempotent-replay.json`。注：本项"重放"指**工具面幂等键重放**（`reused=true`），与第 10 项的**审批面 201 重放**是两个不同轴，已分列取证 |
| 10 | 审批拒绝场景审计双载体各追加一行且不可改 | **PASS（原子性 NOT RUN）** | S18 判定件 `verify\s18-approval-reject.json`（rejectCode=200/stored=REJECTED/台账行数）+ JSONL `..\db\approval-ledger-<RUN_TAG>.jsonl` + 库面 `two_ticket_approval` 行（`..\db\approval-literal-gate.txt` 四臂实测）；append-only 由 `ToolExecRecordLedgerTest` 与前代审计断言在册。**原子性 NOT RUN**：测试直 new `TicketApprovalWriter`，`@Transactional` 无代理生效 |
| 11 | 桩模型臂走真实 `ChatClient`/`ToolCallingManager` 回路（禁手工调 callback） | **PASS** | `StubModelToolLoopTest` 全族以真 `DefaultToolCallingManager` 执行工具（桩 `ChatModel` 只实现 `call(Prompt)`，零反射零 mock 框架）；容器臂 `ModelFacingSmokeTest` 经真 `DeepSeekAiChatService` 出口。手工调 `callback.call()` 的形态本代明禁且未出现（死路 13） |
| 12 | 冒烟 ≥4 含两枚"必炸"负向，炸因逐字入证据 | **PASS（超额）** | `ModelFacingSmokeTest` **7 臂真容器**：SMOKE-1 缺省关、SMOKE-2 双开关挂载、**SMOKE-3 越界预算键必炸**、**SMOKE-4 缺凭据必炸**、**SMOKE-5 第二 provider 守卫必炸**、SMOKE-6 互锁不静默挂、SMOKE-7 U12 defaultOptions 零工具（离线）。炸因原文 `..\startup\second-provider-rejected.txt`、`startup\u12-default-options.txt`、`..\startup\mount-log-line.txt |
| 13 | 零外呼断言通过；若跑演示臂 B 须单独记录外呼事实与 key 来源 | **PASS（演示臂 B = NOT RUN）** | D53 移植族 215 例含零外呼断言；本代 `ModelFaceDbAcceptanceTest#realChatModelDefaultOptionsCarryNoTools`（SMOKE-7）离线取 defaultOptions 零网络；真模型臂按 D-05 乙未执行，报告 boundaries 第 3 条明示 NOT RUN，未写成已跑（L0） |
| 14 | 验收报告由 `E2eReportWriter` 产出（UTF-8 无 BOM JSON），四态计数与逐项判定自洽 | **PASS** | `ModelFaceDbAcceptanceTest:12/275/645` → `E2eReportWriter#writeJson("verify/e2e-toolcalling-report.json", report)`；字节校验：无 BOM，`summary={PASS:6,FAIL:0,BLOCKED:0,NOT_RUN:0}` 与 `records` 6 条逐项判定一致；换行 CRLF 随 JVM 生成件默认（原始证据未改写） |
| 15 | 工作区 diff 无越界、`temp_docs` 未删、两份文档 + 演示脚本 + 目录附录齐，并显式声明"录屏由用户执行" | **PARTIAL（待追认 1 处连带改动）** | `..\git\porcelain-after.txt`：M=6 / ??=48（终态追加件 `porcelain-final.txt`：M=6 / ??=66，增项全为本代文档与证据），pom、catalog、matrix、schema、logback、Disabled*Adapter **全部零命中**；越界项唯一是 `E2eScenarioRunner.java`（§17.4 未列，扩枚 S13–S18 后穷尽 switch 编译失败，补 `:159` notRun 分支——请追认或下令回退）。交付齐件：`docs\proj_docs\D54\D54-01*.md`、`D54-02*.md`、`docs\temp_docs\D54\d54-demo-walkthrough.ps1`、`..\demo\transcript.md`、`..\verify\catalog-appendix.md`。`temp_docs` 未删除任何文件。**显式声明：本代未生成录屏**，`media\D54\D54-toolcalling-demo.mp4` 须由用户执行脚本产生 |
| 16 | T-L 双向断言齐：授权出口回调集 == catalog 7 枚；未授权出口回调集恒空；provider bean 计数守卫通过 | **PARTIAL（第 7 出口未断言，G-02）** | 授权侧 T-L-1（恰 7 枚）+ T-L-2（`toolNames` 恒空，I10 正证）；未授权侧 T-L-3（`chat(String)`）+ T-L-4（`chat(ChatInvocation)` 单参）+ 容器 SMOKE-1/SMOKE-6；守卫 SMOKE-5 + `ToolRegistrationGuard#verifyMount` 四不变量。**更正**：本代实扫模型出口为 **7 个**（4 授权 + 4 未授权，任务书 §17.2 写的是 4+3）——`streamChat(ChatInvocation)`（`:185`）未列入且**未被断言**（桩模型不实现 `stream(Prompt)`），登记为缺口 G-02 |
| 17 | T-K 三断言齐：`throw-exception-on-error=true` 在册、回喂体无内部细节泄漏、异常后轮次 ≤1 | **PASS** | `StubModelToolLoopTest#ymlPinsThrowOnModelError`（T-K1-1，并断言 yml 位置在 `spring:` 与 `app:` 段之间）+ `#frameworkSeesStructuredJsonNotRawThrowable`（T-K2-5，回喂即桥接件结构化 JSON）+ `#noRoundAmplificationAfterToolError`（T-K3-1，**直接对应需求②"无无限 Agent 循环"**）；另 T-K2-1b/1c 证模型面与 HTTP 面码同源同值 |
| 18 | D54 自身 `dependency:tree` 已复现 `spring-ai-autoconfigure-model-tool:compile` 在路（禁沿用 D53 数字） | **PASS** | `..\scan\dep-tree-full.txt`（17508 B，本代现跑）逐字含 `org.springframework.ai:spring-ai-autoconfigure-model-tool:jar:1.1.8:compile` → **裁决八适用性成立**；pom 本代零改动（porcelain 无 pom 条目） |

## 汇总

| 状态 | 项数 |
|---|---|
| PASS（含附口径更正） | 16 |
| PARTIAL（须用户追认 / 存在未断言出口） | 2（第 15、16 项） |
| FAIL | 0 |
| NOT RUN（单列，不计入通过） | 真模型演示臂 B；审批原子性；`APPROVAL_FORBIDDEN`/`_DRAFT_NOT_FOUND`/`_TICKET_EXPIRED`/`_AUDIT_UNAVAILABLE` 四码触发臂；`chainBudgetMillis` 接线（matrix `notImplemented` 在册） |

## 本轮红→绿根因（唯一一处，须完整留痕）

`full-run1.log`：`ModelFaceDbAcceptanceTest#approvalRejectLiteralGate` 报
`PersistenceException ... Duplicate entry AP-fa979c10... for key uk_two_ticket_approval_id`。
排查链（全为实测）：

1. 库面现读：该行 `idempotency_key == approval_id`（同一 SHA 串），键轴写法无异常。
2. `TicketApprovalService:128` 的重放回读**逻辑正确**——前代轮次在同轴上确实返回过 201。
3. 差异在装配：`D54TestKit` 的多连接手工装配让 `draftRepository`/`approvalRepository`/writer
   各占一条物理连接，且 `TicketApprovalWriter#persist` 的 `@Transactional` 在无 Spring 代理时失效；
   重放臂在自己那条连接上既读不到刚提交的审批行、也读不到已翻转的草稿态（`statusBefore` 仍
   `PENDING_APPROVAL`），于是再走一次 INSERT，撞唯一索引。
4. 处置：新增 `D54TestKit#approvalServiceShared`（单会话/单连接，对齐生产事务语义）用于 §5
   断言；**保留**多连接口径 `approvalService()` 以持续暴露该边界；生产码零回改。修后 6/6 绿。
5. 定性：属**测试装配边界**，不是重放判定缺陷；但"写面幂等只在同事务内成立"这一点值得在
   生产侧补一条真 `@SpringBootTest` + `@Transactional` 的回归臂（建议 D55 承接）。

## 另有 2 处跨轮残行污染（已用运行位消除，机理须记）

- 夹具 `faultCode` 固定 + `draftId` 由幂等键**确定性派生** → 跨轮同轴；`cleanupFixtureDrafts()`
  只删 `two_ticket_draft`，**不删 `two_ticket_approval`**（本代未获授权对该表 DML）→ run6/7/8 的
  「首裁落 201」「改判臂落 SUCCESS」均为残行组合所致，非生产路径（生产无草稿删除通道）。
- 修法：审批臂夹具码与台账文件名都带 `RUN_TAG`（分钟级运行位），当轮轴必为全新；失败史日志
  全部保留（证据只追加）。审批历史行全表现值 20 行为历轮累积，登记为遗留清理项。

