# D45-R01 回归验证记录（R-A 全量 / R-B 工具面）

- 环境：JAVA_HOME=D:\SoftwareInstall\JDK\JDK21；Maven 3.9.16 离线（-o）；模块 D45/D45_TC_PASM
- mvn 预算：12/12 用尽。明细：1 编译(败1)→2 编译(败2)→3 编译(败1)→4 编译(成)→5 测试(败1)
  →6 测试(错32)→7 测试(错32)→8 测试(错33→混合态)→9 测试(败4)→10 测试(败5)→11 测试(败1)→12 全量(1 环境错)
- 说明：败 1-3 为主码编译修（record extends / @ToolParam name / 类名笔误）；6-10 为契约与测试修正轮。

## R-A 全量回归（第 12 次，默认 surefire 口径：mock 钉死、tool 默认关）

- 结果：**Tests run: 187, Failures: 0, Errors: 1, Skipped: 0**
- 构成：既有基线测试类（迁移后 two 线口径）+ 本轮新增 tool 7 类 36 用例
- 唯一 ERROR 定界（非本轮回归，环境前置缺口）：
  - 用例：com.zl.d45.knowledge.table.TableRecordPersistenceIntegrationTest
  - 现象：BadSqlGrammarException: SELECT COUNT(*) FROM d45_table_extract（表不存在）
  - 根因链：MySQL 127.0.0.1:3306/ai_db 连接成功（非网络/凭据问题）→ 物理表 d45_table_extract/
    d45_table_row 缺失 → 该表按 TableRecordRepository javadoc 约定"由 one 线在共享 ai_db 预建，
    two 线 IF NOT EXISTS 兼容"→ one 线 M4 迁移后（锚 1575f0a）预建动作未发生（或旧 d44_* 表
    未随迁移更名）→ 属跨线共享环境前置，未落在本轮任何代码改动面上（本轮 git 白名单外变更=0）
  - 处置：不在 D45 白名单内修复既有测试/DDL；登记为 D46 输入（I-01）
- 基线声明：本轮 D45 基线数 = 187 用例 / 33 测试类（既有 26 + tool 7），
  此前"26 类"为类数口径；158 为 M3-ds 历史口径，禁互算（记忆 p1_ATn_aO6E8VE）。

## R-B 工具面专项（第 11 次，-Dtest=Tool*Test）

| 测试类 | 用例 | 结果 | 覆盖门 |
|---|---:|---|---|
| ToolCatalogLoaderTest | 8 | PASS | G-3/KP7/KP10（4 工具齐载、双向等集、4 类篡改拒载） |
| ToolArgumentValidatorTest | 7 | PASS | T-P06/07/08（未知字段/注入 pattern/长度/topK 拒而非截/oneOf XOR/类型） |
| ToolRiskGateTest | 4 | PASS | T-P09/10（写语义名双分支、dryRun 零触端口、catalogVersion 旧口径拒） |
| ToolPermissionMatrixTest | 6 | PASS | T-P01..04 + G-2 + matrix 形态（4 rows/10 cases/6 notImpl/20 列） |
| ToolAuditLedgerTest | 3 | PASS | T-P05 台账面（21 列键序、KP6 摘要化零原文、匿名仍留痕） |
| ToolTimeoutTest | 4 | PASS | KP8（3000ms 预算+零重试）、F08 身份跨线程、裁剪 7→5 保 total |
| ToolSchemaContractTest | 4 | PASS | G-3 三方对账（注解↔schema↔目录，12 参数描述逐字） |
| 合计 | **36** | **36/36 PASS** | |

## 双口径说明（G-8）

- 口径 A（app.tool.enabled 缺省=false）：R-A 全量即该口径——既有 26 类在工具面零装配下全绿
  （装配 @ConditionalOnProperty 门 + 控制器 @ConditionalOnBean 缺席=404 面），主链路零行为差异。
- 口径 B（工具面开启语义）：tool 36 用例全部在 enabled 语义的运行时对象上执行
  （ToolAssemblyConfiguration 的等价手工装配，测试构造与 Bean 装配同形），两口径下
  既有测试集合互不干扰，无既有用例因本轮新增转红（唯一红为环境前置，见 R-A 定界）。
