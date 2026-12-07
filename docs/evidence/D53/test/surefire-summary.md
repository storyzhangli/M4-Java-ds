# D53 测试族执行汇总（surefire 实测 · R02 复核版）

> 本件取代同路径早期版本（当时记 `189` 例 / `A10` 6 例）。变更原因：`D53DbTimeoutSideEffectTest`
> 新增 A10-6（无身份被拒）与 A10-7（dryRun）两条**反向取证臂**，使 §15-5「出现/未出现都记」成立；
> 早期版本的其余结论未被推翻，数值以本件为准。

## 1. 执行命令与总体结果

```powershell
# PowerShell 7；JAVA_HOME=D:\SoftwareInstall\JDK\JDK21；MAVEN_OPTS=-Dfile.encoding=UTF-8
& 'D:\SoftwareInstall\Apache\Maven\apache-maven-3.9.16\bin\mvn.cmd' -o `
  -f 'E:\AI\project\AI-Learning-two-lp\M4-Java-ds\D53\D53_TTLAFR\pom.xml' test `
  '-Dsurefire.spring.profile=tool'
```

实测输出（原始日志：`docs/temp_docs/D53/full-test-suite.log`）：

```
[INFO] Results:
[INFO] Tests run: 191, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
[INFO] Total time:  01:02 min
```

`-o`（离线）生效：本轮**未新增任何依赖**，`pom.xml` 零改动（依赖树见 `scan/dep-tree-full.txt`）。
日志内出现两行 `at org.springframework.boot.builder.SpringApplicationBuilder.run(...:149)` 堆栈，
来自容器臂 3/4 的**预期启动失败**（负向臂真炸），不是测试错误——同批 `Failures: 0, Errors: 0` 即为证。

## 2. 统计口径（必须分开计，禁混用）

| 口径 | 数值 | 说明 |
|---|---|---|
| `src/test/java` 下 `.java` 文件数 | **11** | 现场 `Get-ChildItem -Recurse -Filter *.java` 计数 |
| 其中测试类（含 `@Test`/`@ParameterizedTest`） | **8** | 下表 8 行 |
| 其中支撑件（非测试类） | **3** | `D53TestKit`（基座）、`FaultInjectingToolPortExecutor`（注入器）、`D53FaultInjectionTestConfiguration`（测试装配面） |
| 测试用例数（`<testcase>` 级） | **191** | surefire 汇总行；与逐 XML `tests` 属性求和一致（见 §3 合计列） |
| 前代在册测试类 | **0** | 开工基线实测 `test java / @Test = 0 件 / 0 例`（`scan/baseline.md` §1，测试资产断代第 4 次复现） |

**回归口径声明**：本模块前代测试资产断代（0 件在册），故本轮 `mvn -o test` 的 191 例＝本代新增全部用例，
**不构成"跑通了前代测试"意义上的回归**。前代行为的等价性由三类在册证据代偿：

1. `ToolRetryLoopServiceTest` T1——默认 `max-attempts=1` 下端口调用次数、状态码、原因码与改造前逐字一致；
2. `ToolContractConsistencyTest` C-1…C-13——catalog/matrix/台账 21 列/枚举基数零漂移（含"不重试"契约文本命中面）；
3. `D53DbTimeoutSideEffectTest` A10-1…A10-7——真库（`ai_db.two_ticket_draft`）写面链路可用、
   幂等口径未变，且被拒/试运行路径零库面痕迹。

## 3. 逐类明细（数值取自 `target/surefire-reports/TEST-*.xml` 与同批 txt 报告）

| # | 测试类 | 例数 | 耗时 | 覆盖任务书条目 |
|---|---|---|---|---|
| 1 | `com.zl.d53.tool.config.ToolRetryPolicyTest` | 25 | 0.052 s | §5.1 不等式、边界、退避序列、写面硬顶、`TOOL_CONFIG_INVALID` 文案 |
| 2 | `com.zl.d53.tool.ToolFailureClassifierTest` | 59 | 0.103 s | §4 分级授权矩阵（含 4×6 sideEffect×kind 全参数化）、cause 深度 8 层、DUPLICATE 保护 D51 文案 |
| 3 | `com.zl.d53.tool.ToolRetryLoopServiceTest` | 33 | 14.464 s | §7 T1–T10 故障矩阵（默认等价 / 只读重投 / 写面恒 1 / 结构性不可达 / 越权短路 / 四门零尝试 / 超时三臂 / 中断双臂 / 记录账三臂） |
| 4 | `com.zl.d53.tool.audit.ToolExecRecordLedgerTest` | 14 | 0.940 s | §7 L-1…L-14：15 列键序、80 线程并发无撕裂、跨账 4 键 JOIN、21 列在册台账零漂移 |
| 5 | `com.zl.d53.tool.config.ToolConfigValidationTest` | 32 | 0.236 s | §5.2 配置面：主 yml 与 tool 轨键覆盖、越界即抛、不等式违规即抛、快照一致性 |
| 6 | `com.zl.d53.tool.ToolContractConsistencyTest` | 13 | 0.700 s | §6 契约对账（catalog v7 零改动、matrix 结构键 7、枚举运行时基数、KP8 5 处） |
| 7 | `com.zl.d53.tool.D53StartupWiringTest` | 7 | 25.892 s | §11 A15 容器臂 1–5＋注入器不进生产图＋记录账非 Bean＋前置目录自检 |
| 8 | `com.zl.d53.tool.fault.D53DbTimeoutSideEffectTest` | 8 | 7.990 s | §11 A10 真库超时副作用**双向**取证（A10-0 裸探针…A10-7） |
| | **合计** | **191** | 全量 01:02 min | 与汇总行一致 |

第 7 行的 7 例＝嵌套类 `Arm1SpringBootTestDefault` 2 例 ＋ 外层 5 例（臂 2/3/4/5 ＋ `recordDirectoryIsUsable`）。
口径提示：该类 `txt` 报告首行显示 `Tests run: 0`（JUnit `@Nested` 聚合展示），
`TEST-*.xml` 的 `tests="7"` 才是真实例数——本表取 XML，总数与 surefire 汇总行闭合。

## 4. 真库臂判定（禁与单测混记）

`D53DbTimeoutSideEffectTest` 走**真 MySQL**（连接参数唯一取自 `application-tool.yml`，
口令优先环境变量 `MYSQL_PASSWORD`，缺失才回落主 yml 占位符冒号后默认值；本轮实测环境变量已设，
全过程**零口令字面**落盘）。数值取自末次全绿运行（`ts` 08:32:19–08:32:26Z）：

| 臂 | 结局（实测） | attemptCount | 库面行数 | 结论 |
|---|---|---|---|---|
| A10-0 裸端口探针 | `OK views=[DraftView[draftId=DR-9a4c…, status=PENDING_APPROVAL, reused=false, bucket=499058]]` | 0（不经 service） | 1 | 真件可写可查。本臂首跑曾因 MyBatis 原生 `Configuration` 不注入 BaseMapper CRUD 而炸 `Invalid bound statement: TwoTicketDraftMapper.selectList`，改用 MP 的 `MybatisConfiguration`+`MybatisSqlSessionFactoryBuilder` 后通——两条记录都在证据件里，未删 |
| A10-1 写面基线 | `OK / TOOL_OK`，`draftId=DR-ec560ca5…` | 1 | 1 | 一次业务写＝一行草稿 |
| A10-2 端口拖 4200 ms（timeout=3000） | `TIMEOUT / TOOL_TIMEOUT`，`draftId=DR-bcc6bfea…` | **1**（配置 max-attempts=3 仍只投一次） | **1** | **超时不等于无副作用；写面不重投 ⇒ 无重复行** |
| A10-3 超时后同参恢复 | `OK / TOOL_OK`，`reused=true`，同 `draftId=DR-e7c3bdd…` | 1 | 1 | 恢复路径不产生第二行 |
| A10-6 无身份（`signOut()`） | `DENIED / TOOL_DENIED_CONTEXT` | 0 | **0** | 鉴权在写之前，被拒不留库面痕迹 |
| A10-7 `dryRun=true` | `OK / TOOL_OK`，端口调用次数=0 | 0 | **0** | 试运行不触端口、不是写 |
| A10-5 夹具清理 | 删除 4 行（仅 `fault_code LIKE 'D53-TTLAFR-%'`） | n/a | n/a | 清理面可寻址、无全表 DELETE |

跨运行稳定性（顺带证据）：A10-1/2/3 三次独立运行的 `draftId` 完全相同
（键含 `floorDiv(epochMillis, windowMillis)` 窗口桶，同窗口内同身份同业务轴 ⇒ 同键），
即幂等键在**进程重启后**仍成立，非进程内缓存假象。

## 5. 未执行项（NOT RUN，不得记成通过）

| 项 | 状态 | 原因 |
|---|---|---|
| 真进程面故障注入（§15-11「注入开」臂） | **NOT RUN** | §14-D06 甲案：注入器只存在于测试源（`test/.../fault/`），生产 classpath 无此类，故真进程无法开注入。等价证据由容器臂（A15-2/A15-3）与单测层 T2–T6 承担 |
| E2E 真模型轨（`d53.e2e.run`） | **NOT RUN** | `pom.xml` 内 `d53.e2e.run=false`/`d53.e2e.drill=false` 经全测试树扫描**零消费者**（死配置，已记入扫描事实），不存在可跑的 E2E 入口 |
| HTTP 端点级冒烟 | **NOT RUN** | §14-D09 甲案本轮零新端点；工具链 HTTP 面属前代在册件 |
| `ToolStatus.java` / `ToolReasonCode.java` 的「不重试（KP8）」注释扩写 | **未做** | 属动前代冻结件注释面（L1 语义灰区），本轮未擅自改，列为待用户授权项 |
| pgvector 侧真库取证 | **NOT RUN** | 本轮主题不涉向量面；且 §3 冒烟已实测该开关组合的启动耦合 |
---

## R03 复核（缺陷扫描整改后全量重跑 · 本轮实测）

```powershell
mvn -o -f D53/D53_TTLAFR/pom.xml test
```

→ `Tests run: 215, Failures: 0, Errors: 0, Skipped: 0` / BUILD SUCCESS / **01:20 min**（`q-fix-full-suite.log`）
终态复跑（其后再追加 1 处 javadoc 注释更正）→ 同 215/0/0/0 / BUILD SUCCESS / **01:06 min**（`q-fix-final.log`）；
R02 及更早的 191 例日志 `full-test-suite.log` **保留不覆盖**，四份日志并存。

口径不变：例数取 `target/surefire-reports/TEST-*.xml` 的 `tests` 属性（`D53StartupWiringTest.txt` 因嵌套类报 0）。

| 类 | R02 | R03 | 增量 | 增量来源 |
|---|---|---|---|---|
| `ToolRetryPolicyTest` | 25 | 30 | +5 | Q3-1／Q3-2／Q1-1／Q1-2／Q1-3 |
| `ToolFailureClassifierTest` | 59 | 76 | +17 | Q2-1…Q2-6（参数化，含数字误触与 socket 收窄双臂） |
| `ToolRetryLoopServiceTest` | 33 | 35 | +2 | T8d／T8e（生产侧迟到完成计数正负向） |
| `ToolConfigValidationTest` | 32 | 32 | 0 | Q5 修法回滚，V-7 在册断言原样保持 |
| `ToolContractConsistencyTest` | 13 | 13 | 0 | — |
| `ToolExecRecordLedgerTest` | 14 | 14 | 0 | — |
| `D53StartupWiringTest` | 7 | 7 | 0 | — |
| `D53DbTimeoutSideEffectTest` | 8 | 8 | 0 | — |
| **合计** | **191** | **215** | **+24** | 加和核对 30+76+35+32+13+14+7+8 = 215 ✓ |

过程中的一次真实失败（保留，不删）：`q-fix-targeted-1.log` 报 `Tests run: 106, Failures: 2`——
两条失败均为**本轮新写测试自己的算式/期望值写错**（`clampAttempts(-5)` 期望误填 3；Q1-1 把 AUDIT_ONLY 3000
当成 n=3 不越界，实测 10750 > 10000 应计入越界），修的是断言，生产代码零回改。复跑 `q-fix-targeted-2.log` 起全绿。