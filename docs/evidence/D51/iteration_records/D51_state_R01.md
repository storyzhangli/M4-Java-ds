# D51 迭代状态件｜轮次 R01

主题：工单草稿与幂等键（第 7 枚工具 `create_ticket_draft`，受限写面首次解禁）
模块：`D51/D51_WODAIK`　包根：`com.zl.d51`　基线：`git HEAD 9f2e7e798c3662296462c76e95486a53909adc54`（提交 19）

## 1 R01 定位

D51 是「工具面只读」到「工具面受控可写」的转折代。R01 一轮内完成 P0 重扫 → P3 建表 → P4 落码 → P5 测试族 → P6 契约对账 → P8 文档与证据，未分轮次整改（无 R02）。

## 2 结果快照

| 项 | 值 | 口径 |
|---|---|---|
| 测试总数 | **74**（首基线，D51 骨架继承用例实测 0） | surefire XML 逐类累加＝静态 `@Test` 计数＝末轮日志 `Tests run: 74` |
| 全量 | **74 / F0 / E0 / S0｜BUILD SUCCESS｜24.236 s** | `logs/D51/mvn-test-09.log`，非首轮即绿（首轮 4 失败，共 9 轮，逐轮留痕） |
| 测试类 | 8 个（6 测试族 + `DraftTestKit` + `DraftDbKit` 两基座） | `src/test/java/com/zl/d51/tool/draft/` |
| 预算对账 | 任务书预算 90 → 实际 74（−16） | 差因逐族见 `test/surefire-summary.md` §2；不变量映射零缺口 |
| 主源码 | 新增 8 java（N1–N8）＋DDL＋schema；修改 6 java（M1–M6）＋3 资源 | `git diff --stat`：**9 files changed, 454 insertions(+), 23 deletions(-)** |
| 契约 | catalog `v6→v7`（7 tools）、matrix `v5→v6`（7 rows／32 testCases）、新 schema 1 件 | blob 三方法互证只读 6 枚零改动 |
| 库面 | `two_ticket_draft` 已建，collation `utf8mb4_0900_ai_ci`，4 索引，夹具行归零 | 真库 MySQL 9.7.0-commercial |
| 真并发 | N=8 同键：1 行／8 台账行／`duplicateCaught=7`／draftId 全等 | `concurrency/parallel-evidence.json` |
| 冒烟 | G2 首轮 **FAIL**（D51-A06 双 Bean）→ 修复后 PASS | `startup/registration-guard.log` |
| 门禁 | G0–G8 **全 PASS**，其中 G2 经一次真实返工；6 项降级/未达成如实列 | `verify/delivery-gates.md` §2 |

## 3 主码变更（R01）

| 件 | 变更 | 实测字节／行 |
|---|---|---|
| `tool/draft/TicketDraftIdempotencyPolicy.java` | 净新增（N1）：`bucketOf/keyOf/draftIdOf/evaluate/parseInstantOrNull/parseableInstant` + GATE_* 常量 + 区间常量 | 13962／247 |
| `tool/draft/TicketDraftDecision.java` | 净新增（N2）：6 组件，构造期 4 条不变量，工厂 `created/reused/keyBuilt/rejected` | 6843／117 |
| `tool/draft/TicketDraftStatus.java` | 净新增（N3）：单值 `PENDING_APPROVAL`（禁与既有 `DRAFT` 撞名） | 1583／29 |
| `tool/draft/TicketDraftRepository.java` | 净新增（N4）：端口**只有 3 个方法名**（insertReturningExisting/findByKey/countByKey），无 update/delete | 3003／54 |
| `tool/draft/TwoTicketDraftPO.java` | 净新增（N5）：14 字段，`statusColumnValue()` 单源 | 3685／83 |
| `tool/draft/mapper/TwoTicketDraftMapper.java` | 净新增（N6）：`@Mapper` 零自定义 SQL | 1406／25 |
| `tool/draft/MybatisTicketDraftRepository.java` | 净新增（N7）：check→insert→catch DuplicateKey→read-back；`LongAdder` 四计数；cause 链下探 8 层 | 10624／209 |
| `tool/adapter/CreateTicketDraftToolAdapter.java` | 净新增（N8）：主面 + `@Tool/@ToolParam` 平铺面 + `DraftView`（7 组件，无正文） | 12641／241 |
| `tool/ToolRiskLevel.java` | 末位追加 `R4_WRITE_SCOPED`（既有三值名与序数零改） | 1797／37（+18 行 diff） |
| `tool/ToolCatalog.java` | `WRITE_ALLOWED_TOOLS`＋写面构造重载＋两条装载期新校验＋`isWriteAdmitted/writeAdmittedTools`＋`reconcileWriteWhitelist` | 19012／378（+112 行 diff） |
| `tool/ToolInvokeService.java` | G2 加 `&& !catalog.isWriteAdmitted(name)`（两条 if 拆分、R3 文案逐字保留）；新增 `LedgerTarget` + `targetRef` 重载并在 `finishSpecless` 单点接入 | 30387／567（+69 行 diff） |
| `tool/ToolArgumentValidator.java` | 新增 `format` 分支（date-time 日历合法性；未知 format fail-closed），解析权威委托 policy 单源 | 9032／197（+31 行 diff） |
| `tool/config/ToolProperties.java` | 新增 `writeAllowedTools/ticketDraftWindowMillis`；`requireValid()` 三条件校验替换「allow-write 恒 false」禁令 | 8942／160（+62 行 diff） |
| `tool/config/ToolAssemblyConfiguration.java` | catalog bean 增 `ToolProperties+Environment` 入参与 `isProdProfile()`；`Map.of` 追加第 7 键；新增 `ticketDraftPort` bean 与 `ticketDraftExecutor` 双面执行器。**R01 内返工一处**：删除与 `@Repository` 扫描重复的 `@Bean ticketDraftRepository`（D51-A06） | 19405／373（+83 行 diff） |

## 4 契约与资源变更（R01）

| 件 | 变更 | 实测字节／行 |
|---|---|---|
| `tool-catalog/tool-catalog.json` | v7；module 事实性更正 `D51_TSAID→D51_WODAIK`；`riskLevels` +R4；`writeToolsRegistered` 0→1（件内为计数，非布尔）；新增 `writeAllowedTools/ticketDraftWindowMillis`；notes 仅追加 v7 段；第 7 枚条目 maxArgLength=512 | 19993／174（+27 −6） |
| `schema/create_ticket_draft.schema.json` | 净新增；description 与 catalog 逐字等值（实测 `-ceq True`）；`additionalProperties=false`；`faultOccurredAt` 带 `format: date-time`；5 properties | 3211／49 |
| `tool-catalog/permission-side-effect-matrix.json` | v6；catalogVersion v7；rows 6→7；testCases 26→32（T-P27..T-P32）；`columnOrder` **零改动**（20 列，D51-A05 申报） | 31464／241（+40 −5） |
| `resources/application.yml` | 追加 `app.tool` 段（enabled／allow-write／write-allowed-tools／ticket-draft-window-millis，全 fail-closed 默认） | 23470／405（+24） |
| `resources/db/schema-two-ticket-draft.sql` | 净新增；`uk_two_ticket_draft_key` + `uk_two_ticket_draft_id` 双唯一；`ON UPDATE CURRENT_TIMESTAMP(6)`（D-09） | 3808／46 |
| `src/test/resources/application-draft.yml` | 写面 profile（三闸齐开）；无明文凭据；`tool` 单 profile＝负向臂 | 1533／25 |

## 5 本代自决与申报项（未擅自动冻结面）

| 编号 | 内容 | 处置 |
|---|---|---|
| D51-A03 | §7.4 DDL 无 `category` 列 vs §7.5 schema 含 `category` | 不声明该字段，matrix `forbiddenFields` 封之；备选为 ALTER 增列（L1，未做） |
| D51-A04 | §8.3 称 `writeToolsRegistered` 为布尔 | 件内实测为计数 → 写 `1`；断言取运行时值 |
| D51-A05 | matrix `columnOrder` 20 列 vs 4 行实际 21 键（`forbiddenResultCodes`） | 继承缺陷，本代不改列序，测试固定现状并申报 |
| D51-A06 | 装配点 `@Bean` 与 `@Repository` 扫描双注册 → 容器启动失败 | **真进程冒烟捕获并修复**；单测 74 绿与 compile 三绿均不可见 |
| D51-R01..R06 | P0 重扫偏差 6 项（含 module 残留、tools/schema 计数、测试基线为 0） | `scan/D51-rescan-facts.md` §2 |
| 执行序偏离 | P1 ADR 晚于 P4/P3 落地 | 理由与影响在文档 2 §10 申报 |

## 6 交付物索引

| 类别 | 路径 |
|---|---|
| 文档 1 | `docs/proj_docs/D51/D51-01_工单草稿与幂等键-项目迭代全量信息与操作.md` |
| 文档 2（含 ADR 八节） | `docs/proj_docs/D51/D51-02_幂等设计ADR与技术实践指南.md` |
| 扫描留痕 | `docs/evidence/D51/scan/D51-rescan-facts.md`（210 行，§11 为落码期追加） |
| 库面 | `docs/evidence/D51/db/{ddl-and-collation-proof.md,ddl-apply-stdout.txt,unique-key-violation-log.md,unique-key-violation-raw.txt}` |
| 并发 | `docs/evidence/D51/concurrency/parallel-evidence.json` |
| 契约 | `docs/evidence/D51/contract/{v7-sha256-manifest.txt,contract-sha-reconcile.md,diff-*.txt,tool-catalog.v7.json,permission-side-effect-matrix.v6.json}` |
| 启动 | `docs/evidence/D51/startup/registration-guard.log` |
| 测试 | `docs/evidence/D51/test/surefire-summary.md` |
| 门禁自检 | `docs/evidence/D51/verify/delivery-gates.md` |
| 开销账 | `docs/evidence/D51/cost/r01-cost-ledger.jsonl`（28 条） |
| 工作区 | `docs/evidence/D51/git/{status-porcelain.txt,diff-stat.txt,diff-name-only.txt}` |
| 临时件（禁自动删除） | `docs/temp_docs/D51/{D51DbDdlApply.java,D51DbUniqueProbe.java,D51-contract-sha-reconcile.ps1,D51-contract-sha-reconcile-v2.ps1}` |
| 日志 | `logs/D51/`（compile×3、testcompile×3、test×9、startup×5） |

## 7 下一轮候选（不在本轮授权范围，需另行拍板）

1. 跨 JVM 双进程同键竞态实测（需两实例或独立进程夹具）。
2. `columnOrder` 补齐第 21 列（动冻结契约结构，L1）。
3. `perTurn` 跨仓禁词专项轮（D-10 遗留债）。
4. 草稿→正式工单的审批工具面（D-13 明令本轮不做，属未来独立需求）。
## 8 交付后自检补记（同轮 R01，追加不覆盖）

1. 交付前对全仓做凭据明文扫描（三方法互证）。结果：本代首版 `scan/D51-rescan-facts.md` §2-D51-R04 行含 yml 占位默认口令明文 **1 处** → 已就地脱敏并在该件追加 §12 留痕；终态本代四目录（53 件）**独立成词命中 0**（巧合 14 处为夹具 `draft_id` 长串内等长子串，判非泄露）。明细与判据：`security/credential-scan.md`（5797B／59 行）。
2. 同类明文在**前代既存 25 处**（7 个各代 `application.yml:22` + 1 测试件 + 5 前代证据件，其中 `evidence/D45/security/credential-scan.txt` 自身 4 行 + 3 前代交付文档 + 9 前代 temp 脚本/记忆件）。前代件属 L1 冻结面，本代**未擅改**，A/B/C/D 处置选项待拍板；清单 `docs/temp_docs/D51/credential-scan-prev.json`。
3. 顺带修正一处证据件缺陷：`contract/diff-*.txt` 的相对路径首字符被截（`oncurrency/…`），根因是 `-f` 格式化串以反斜杠结尾把后续引号转义；已重生成并复核终态路径正确。
4. 快照口径修正（防自计数矛盾）：本件与 ``cost/r01-cost-ledger.jsonl`` 属**自计数件**——写入即改变目录合计，故不纳入合计口径。稳定口径终态实测为：静态证据 **20 件／159776 B**（不含本件与账本；含追加捕获件 git/status-porcelain-final.txt 1397 B）。两自计数件不计入口径——本件与账本每次补记都会改变绝对合计，故只报可复算的稳定量。``docs/proj_docs/D51`` **2 件／40376 B**。§2 结果快照中的 169345 B 为追加前旧值，保留不删（证据只追加）。
