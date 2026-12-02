# D49 Phase 0 缺陷前置修复留痕（G-0 门禁）｜2026-12-02

- 锚点：`86f3beb`（未 commit，A7 未授权）
- Shell：PowerShell 7（pwsh）；mvn：`D:\SoftwareInstall\Apache\Maven\apache-maven-3.9.16\bin\mvn.cmd`（JAVA_HOME=JDK21）
- 完整输出：`docs/temp_docs/D49/phase0-red-mvn.log` / `phase0-green-mvn.log`（本文件只摘录判定行）
- 纪律：G-0 = P0-1…P0-4 全绿 + P0-5 登记后，禁在缺陷未绿时开始备件功能代码（H12）

## 0. 前置核对（执行轮基线）

| 项 | 命令/方式 | 实测结果 |
|---|---|---|
| git 索引态 | `git status --short` | ` M .gitignore` + 3 条 `D `（D47/D48/D49 ledger staged deletion）＝R2.1 后预期态；**未 restore、未 re-add**（G-8） |
| 磁盘 ledger | `Test-Path` + 行数 | 三份均 True / 8 行（出库≠删除，符合 A4 口径） |
| 主码/契约/配置 | `git diff HEAD -- "*/src/*"` | 0 行（开轮前零改动；Phase 0 改动见下） |
| D48 构建回归（P0-5③） | `mvn -o -q -f D48\D48_WOQADT\pom.xml test-compile` | **EXIT=0** → 骨架删 `<groupId>` 未破坏 D48 编译面（只测编译，未跑 D48 用例——参照轮纪律，其 42 例不算本轮成绩） |
| 库面复核（只读） | SpareProbe / TwoTableCheck / RecheckStockTable / CollationProbe（JDBC，information_schema + count） | `d49_table_extract/row` 不存在；`two_spare_part_stock` 存在 / **0900_ai_ci** / 0 行 / `stock_quantity`+`data_as_of` 可空；`knowledge_document` 18 行且三键列 0900_ai_ci。原始输出 `docs/evidence/D49/scan/db-table-probe.md` |
| 库面偏差登记 | 同上 | ai_db 现 **48 表**（编制轮 C13 时 45 表）——环境动态新增，不影响本轮对象；如实登记禁按旧数推断 |

## P0-1｜TableQueryHit.documentId 恒空串（最高价值缺陷，F09）

- **缺陷现场**：`TableRecordRepository.queryByColumnValue` SELECT 列清单原为
  `te.id AS table_id, te.page_number, te.table_index, te.version, tr.row_index, tr.cells_json`（无 `te.document_id`）；
  `TableRecordService` 原 L341 `row.getOrDefault("documentId","")`（camelCase 键名，与 SQL 列风格双错配）。
- **修复**（合计 2 行语义改动 + 注释）：
  - Repository：SELECT 增投 `te.document_id`（现 L137-138）；
  - Service：hit 构造键名改 `document_id`（现 L340-342）。
- **回归锁** `TableDocumentIdRegressionTest`（夹具 2 表×2 行=4 行，JDBC 边界子类替身，行投影按 SQL 列清单现场推导——真库"没 SELECT 就拿不到"同型）：
  - **RED（改前）**：`Tests run: 4, Failures: 3`
    - `joinSqlMustProjectDocumentIdColumn`：Expecting actual not to be null（join SQL 从未投列）
    - `everyHitDocumentIdNonBlankAndEqualsInput`：Expected size: 4 but was: 0（mockito varargs 匹配缺陷导致空返回——测试基座问题，换子类替身后复跑）
    - 说明：RED 轮两次 testCompile 失败（全角引号被写成 ASCII、AssertJ 方法名拼写）为测试自身缺陷，修正后取得的 RED 才是有效证据（教训已登记 D49-02 文档 §常见问题）。
  - **GREEN（改后）**：`Tests run: 4, Failures: 0`（P0-1a/b 转绿；c/d 为现状绿锁臂）。

## P0-2｜表格档存在性探测闸（d49_table_* 无表态，F07/F19）

- **缺陷**：主 yml `KNOWLEDGE_TABLE_ENABLED:true` 默认开，但库内无 `d49_table_*`——一触库即 SQLSyntaxError，极易被上层 catch 洗成"无库存"。
- **修复**：新建闸件 `tool/spare/TwoSparePartStockRepository.java`（Phase 0 骨架：`STOCK_TABLE` 常量 + `tableExists()` 只读 information_schema 探测；Phase 1 扩查询面）。**未建任何 `d49_*` 表**（D-12/A5 废止）。
- **回归锁** `SpareTableProbeAbsentTest`：
  - 臂 a（现状绿）：表缺失态 BadSqlGrammarException 原样上抛、不吞成空集（断言穿透 cause 锁 `doesn't exist`——真库 message 在 SQLException 层，修正过一次断言层级）。
  - 臂 b/c（**改前 RED**：`Tests run: 3, Failures: 2`，ClassNotFoundException: TwoSparePartStockRepository）→ **GREEN**：闸件存在、`STOCK_TABLE=="two_spare_part_stock"`、探测 SQL 只读且 count=0→false。
- 适配器档位映射（false→TOOL_DATA_UNAVAILABLE、出栈禁 IN_STOCK/OUT_OF_STOCK/0）在 Phase 2 `SpareEmptyVsUnavailableTest` 双写承接。

## P0-3｜collation 注释失准（F22）

- **修复**：`TableRecordRepository.findOrphanRecords` javadoc 更正为"历史 d41–d44_table_extract 为 general_ci；knowledge_document 实测 0900_ai_ci（执行轮列级复核 §4）；新表一律 0900_ai_ci"。SQL 本体未动（H9）。
- **对账**：建表后列级 collation 三键与 knowledge_document 同校 ✓（见 db-table-probe.md §3/§4；表为 A2 编制轮所建，本轮实测复核非声称）。

## P0-4｜module 错字 + 手抄计数锚点（D-09/D-03，第 2 次复发项）

- **修复**（现契约文件内改值，v5 版本号保留至 Phase 1 升 v6）：
  - `tool-catalog.json` L4：`"module": "D49/D49_WOQADT"` → `"D49/D49_ROQOSPI"`
  - catalog spare `evidenceAnchor`：`F12 备件关键词仅 2 处文本` → `D49/D-03 现算：语料 备件 1 处（DOC-WORKORDER-SPEC-003-C02…）、库存 0 处（3388B/8 片段实测）`
  - matrix spare 行 `evidenceAnchor`：同类改写（备件 1 处/库存 0 处）
- JSON 改后 `ConvertFrom-Json` 回验 ✓（见 Phase 1 契约取证节）。
- 断言锁 `SpareToolContractV6Test`（Phase 1）：module 等值 + doesNotContain("WOQADT") + 语料计数现算等值双臂。

## P0-5｜卫生与跨代构建（登记结案项，不阻塞 G-0）

| 子项 | 状态 |
|---|---|
| `.gitignore` D49 条目 | R2.1 已做，本轮核对未回滚 ✓（G-8） |
| 三份 ledger staged deletion | 预期态保留，**未 restore/未 re-add** ✓ |
| D48 test-compile | EXIT=0 ✓（红则登记不修——未红） |
| pdfbox fontcache | ENV-01：命令统一 `-Dpdfbox.fontcache=docs/temp_docs/D49/pdfbox-cache`（pom 的 D28 死路径不改，H9） |

## G-0 判定

| 项 | 判据 | 结果 |
|---|---|---|
| P0-1 | RED(3/4)→GREEN(4/4)，双行修复+等值断言 | ✅ |
| P0-2 | RED(2/3)→GREEN(3/3)，闸件+只读探测+禁建 d49_* | ✅ |
| P0-3 | 注释更正+建表后 collation 对账输出 | ✅ |
| P0-4 | module/锚点改值+JSON 回验（断言锁 Phase 1 物化） | ✅（锁在 v6 轮） |
| P0-5 | D48 回归绿 + staged 态核对 | ✅ 登记结案 |

**Phase 0 全绿（11/11，BUILD SUCCESS，EXIT=0）→ 允许进入 Phase 1 功能轮。**
改动面核对：主码 2 文件（Phase 0 各 ≤5 行语义改动）+ 1 新闸件文件；无 service/枚举/依赖/pom 改动。

## 追加节 R01（Phase 1/2 执行轮，2026-12-02 晚）——新暴露缺陷增量

Phase 0 修复面后续零回滚（11 例在终态 65 中复绿）。功能轮再暴露 5 项，详见
`security/spare-negative-test-report.md` §2 与 `cases/` 各件，摘要：

- **D49-E1** 契约：stock description 202 字超 200 守卫 → 三方同步减 2 字。
- **D49-E2** 主码（service 公共面）：非 AUTH_ RetrievalException 被洗成 DENIED →
  AUTH_ 前缀闸（白名单偏差登记于 cases/budget-and-whitelist-deviations.md）。
- **D49-E3** 主码文案：档② stockNote 含「库存 0 处」数字相邻 → 零数字改写。
- **D49-E4** 库面：`updated_at NOT NULL` 无默认值（§7.3 未列第 15 列）→ 登记不改表。
- **D49-E5** 测试件：IT 前缀误写 `two-fix-` → 真库残留 2 行，Purge 精确清除
  （before=2/deleted=2/after=0），前缀纪律守卫有效性反证。

**UnitTyping 行为偏差（正式登记，裁决=不修）**：`"12 件"→string/null`（CJK 不在
NUMBER_UNIT 单位字符类），任务书 §8.1 期望 number/「件」不成立；按 H2 权威原则
测试改断真实行为，中文单位=「单位未识别」合法负例。多语言单位扩类留待专题轮。

**终态**：65/65 BUILD SUCCESS（logs/phase2-green-summary.md）；G-0…G-8 判定见
verify/gates-G0-G8.md（G-7 档位日志臂 NOT RUN 如实）。
