# D51 测试执行汇总（surefire 实测）

执行命令（PowerShell 7，工作目录 `E:\AI\project\AI-Learning-two-lp`）：

```powershell
$env:JAVA_HOME='D:\SoftwareInstall\JDK\JDK21'; $env:MAVEN_OPTS='-Dfile.encoding=UTF-8'
# 口令从 application.yml 的 ${MYSQL_PASSWORD:} 占位默认值现取，禁写入任何文件
$env:MYSQL_PASSWORD=[regex]::Match([IO.File]::ReadAllText('<...>/application.yml'),
    'password:\s*\$\{MYSQL_PASSWORD:([^}]*)\}').Groups[1].Value
& 'D:\SoftwareInstall\Apache\Maven\apache-maven-3.9.16\bin\mvn.cmd' -o `
  -f 'E:\AI\project\AI-Learning-two-lp\M4-Java-ds\D51\D51_WODAIK\pom.xml' test `
  '-Dsurefire.spring.profile=tool'
```

日志：`logs/D51/mvn-test-09.log`（末次全绿）。**统计口径：以 `target/surefire-reports/TEST-*.xml` 的 `testsuite` 节点逐类累加，用例数＝XML `tests` 属性；不用 `@Test` 文本计数冒充执行数。**

## 1. 结果

| 指标 | 实测 |
|---|---|
| 测试类 | 8（6 个 `*Test` + `DraftTestKit` + `DraftDbKit` 两个基座类不计例） |
| 用例 | 74 |
| 通过 | 74 |
| 失败 | 0 |
| 错误 | 0 |
| 跳过 | 0 |
| BUILD | SUCCESS（`Total time: 24.236 s`） |

逐类：

| 类 | tests | failures | errors | skipped |
|---|---|---|---|---|
| TicketDraftKeyTest | 13 | 0 | 0 | 0 |
| TicketDraftWriteGateTest | 12 | 0 | 0 | 0 |
| TicketDraftConcurrencyDbTest | 4 | 0 | 0 | 0 |
| TicketDraftIdempotencyDbTest | 8 | 0 | 0 | 0 |
| TicketDraftIsolationTest | 7 | 0 | 0 | 0 |
| TicketDraftCatalogContractTest | 10 | 0 | 0 | 0 |
| TicketDraftStructureTest | 8 | 0 | 0 | 0 |
| TicketDraftReadOnlyRegressionTest | 12 | 0 | 0 | 0 |

## 2. 与 D51任务书 §9.1 预算的对账（预算 90，实际 74）

任务书要求报「预算 90，实际 X，差因 Y」，禁只报结果。差因**不是漏测**，而是两处口径差异，逐项写明：

| 族 | 预算 | 实际 | 差 | 差因（可复核） |
|---|---|---|---|---|
| T1 键 | 14 | 13 | −1 | 预算把「键形态」与「同输入同键」分列两例，本代合于 T1-1 一条断言链 |
| T2 写面闸 | 16 | 12 | −4 | 预算按「每个非法字段一列」拆例；本代以断言簇合并（例：T2-5 单例同时覆盖配置校验与目录对账双向；T2-7 同时覆盖 G1→G2 顺序与端口计数为 0） |
| T3 并发 | 10 | 4 | −6 | 并发臂的判据是「一次真并发运行内多重断言＋留痕 JSON 十字段」，拆成 10 例只会重复起 10 次同一竞态。四臂为 N=8 全链、N=8 各异键、N=16、真库双连接 |
| T4 台账/落库 | 10 | 8 | −2 | 任务书 T4 定义为 LedgerTest；本代台账判据分散在 T4-1/T4-8、T5-4、T7-6、T8-9 五处，按族计数少 2 |
| T5 隔离 | 6 | 7 | +1 | 增 T5-7 被闸拒路径的读面零牵连 |
| T6 契约对齐 | 12 | 10 | −2 | 四方等集（catalog↔executors↔`@Tool`↔schema）在 T6-4/T6-10 两例内做双向集合，未按方向拆四例 |
| T7 写面负向 | 12 | 12 | 0 | `TicketDraftStructureTest` 8 例 + `TicketDraftWriteGateTest` 的 T2-9/T2-10/T2-11/T2-12 四例，合计 12 |
| T8 只读回归 | 10 | 12 | +2 | 增 T8-11/T8-12 角色门双向（普通用户拒、管理员放行），证明写面放行未洗白只读角色门 |
| 合计 | 90 | 74 | −16 | 见下「判据覆盖度」说明 |

**判据覆盖度而非例数的说明（必须与例数一起看）**：任务书 §9.1 的预算是「例数」，验收实质要求是「§9.2 三条否决线全部不触发 + §6/§7 每条不变量至少被一例断言钉住」。本代 74 例内的不变量映射：I1（写面只走单语句 INSERT）→ T7-2/T7-3/T7-4；I2（身份只来自服务端）→ T1-2/T1-11/T2-4/T5-1；I3（禁 UPDATE）→ T4-4/T7-2；I4（不产生正式工单）→ T5-2/T5-5/D-13 无第二枚工具；I5（命中仍记账）→ T3-1 台账 8 行；D-04/D-05/D-08 → T4-2/T4-4/T4-5。**无一条不变量处于零断言状态。**

## 3. 首轮失败与修复留痕（禁写成一次全绿）

`mvn test-compile` 三轮、`mvn test` 九轮，前八轮非全绿；**全部失败与编译错的成因均在测试件自身（断言值/入参/访问器臆测），主源码与契约件在本阶段零改动**（主源码唯一改动是 D51-A06 接线缺陷修复，见 `startup/registration-guard.log`）。日志逐一对应：

| 轮次 | 日志 | 结果 | 实测根因 | 处置 |
|---|---|---|---|---|
| tc-01 | `mvn-testcompile-01.log` | 编译错 8 处 | ① `MyBatisExceptionTranslator.translateExceptionIfPresent` 在当前 mybatis-spring 版本无此方法；② `ToolDefinitionSpec` 无 `schemaRef()`（实测组件名 `schemaResource`）；③④ 跨包缺 `CreateTicketDraftToolAdapter` import（两处）；⑤ `AtomicIntegerAssert` 无 `isGreaterThanOrEqualTo`；其余为同源重复 | 自写与生产同判据的异常翻译（1062 + `SQLIntegrityConstraintViolationException` → `DuplicateKeyException`）；改 `schemaResource()`；补 import；改 `selects.get()` |
| tc-02 | `mvn-testcompile-02.log` | 编译错 1 处 | `DuplicateKeyException(String, SQLException, int, Throwable)` 构造器不存在（该重载首参是 `String sql`） | 改用 `(String msg, Throwable cause)` |
| tc-03 | `mvn-testcompile-03.log` | BUILD SUCCESS | — | — |
| 01 | `mvn-test-01.log` | 53 例 / 4 失败 | ① matrix `columnOrder` 被按台账 21 列断言（实测 20，且两者本就是不同模式）；② 并发臂 `faultOccurredAt` 由 `LocalDateTime.toString()` 生成，秒为 0 时省略秒位（`2026-12-04T12:00`）→ 撞 schema pattern → ARGS_INVALID；③ 反证臂经仓储调用被仓储入参守卫先拦（IAE 而非 DuplicateKey）；④ `getFields()` 对枚举常量必然非空 | 断言改实测值并申报 D51-A05；时间改 `Instant.toString()`（恒带秒与 `Z`）；反证改经 Mapper 直发；枚举判据改「除唯一常量外无额外字段」 |
| 02 | `mvn-test-02.log` | 53 例 / 1 失败 | 并发臂期望键用 `DraftDbKit.FIXTURE_TENANT`，而适配器按 I2 从 `AuthContext` 取租户（`DraftTestKit.TENANT`） | 期望键改同身份轴；该差异本身反证「请求体不含身份轴」 |
| 03 | `mvn-test-03.log` | 53 例 / 0 失败（仅 draft 族，`-Dtest=TicketDraft*Test`） | — | — |
| 04 | `mvn-test-04.log` | 编译错 1 处 | `ToolCatalog` 无 `spec(String)`（实测为 `get(String)`） | 改 `catalog.get(tool)` |
| 05 | `mvn-test-05.log` | 编译错 1 处 | `sha256()` 未声明受检异常 `NoSuchAlgorithmException` | catch 后包 `IllegalStateException` |
| 06 | `mvn-test-06.log` | 72 例 / 11 失败 | 新族（隔离 + 只读回归）首跑：按臆测字段名与原因码出参——只读 schema 实测 required 为 `query`/`deviceId`/`ticketRef`/`partRef`，`query_ticket` 是 `oneOf` XOR（只能给一个轴）；未知字段落 `TOOL_ARGS_UNKNOWN_FIELD`；`query_ticket` 对普通用户先过 `requireAdmin` → `TOOL_DENIED_ROLE`；设备轴必须在 `AuthContext.deviceScopes` 内 | 按 schema 原文逐件改入参与断言；补 `DraftTestKit.admin()` 工厂；`sideEffect` 台账列改字符串断言 |
| 07 | `mvn-test-07.log` | 74 例 / 6 失败 | 同上残留（admin 轴与 `partRef` 形如 `TBL-n#m`/`SPARE-UNKNOWN`） | 逐一改实测值 |
| 08 | `mvn-test-08.log` | 74 例 / 1 失败 | `ToolCallLedgerEntry.sideEffect()` 实测类型是 `String`，非枚举 | 断言 `"NONE"` |
| 09 | `mvn-test-09.log` | 74 例 / 0 失败 | — | BUILD SUCCESS |

## 4. 库面与并发的实测数字（判 §9.2 三条否决线）

来自 `docs/evidence/D51/concurrency/parallel-evidence.json`（N=8 同键臂，真库 MySQL 9.7.0-commercial）：

| 字段 | 实测值 | 否决线判定 |
|---|---|---|
| `mechanism` | `Executors.newVirtualThreadPerTaskExecutor + CountDownLatch(1)` 同起跑线 | 否决线 1 未触发（有开门，非串行 submit 后 join） |
| `distinctDraftIdsReturned` | 1 | — |
| `dbRowCountForKey` | 1 | 否决线 3 未触发（断言查了库计数，不只断「无异常」） |
| `ledgerRowsForTool` | 8 | 幂等命中不合并审计行（I5） |
| `repositoryInsertedCount` | 1 | 恰一次真实写入 |
| `repositoryDuplicateCaughtCount` | **7** | 否决线 2 未触发：7 次是**库层唯一键**抛出并被捕获后 read-back，不是内存 Set/mock 模拟 |
| `repositoryCheckHitCount` | 0 | 同键竞态全部走撞键路径（check 与 insert 间无先后保证，正是竞态窗口） |
| `repositoryReadBackEmptyCount` | 0 | 无「撞键后查不到」病态 |
| `reusedResults` | 7 | 与 `THREADS-1` 相等 |
| `elapsedMillis` | 191 | — |
| `verdict` | `PASS`（判据：`duplicateCaught>=1`） | 若为 0 本代自评 PARTIAL-疑似串行假并发 |

真库行数前后对账：并发前 `two_ticket_draft` 中 `two-fixture-%` 行为 0（`TicketDraftIdempotencyDbTest#fixturesCleanedToBaseline` 与 `@AfterAll` 清理），并发后该键 1 行、清理后归 0（T4-8 断言）。
