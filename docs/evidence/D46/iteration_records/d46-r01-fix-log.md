# D46 R01 修复日志（fix-log）

> mvn 预算终账：**13 次**（任务书 ≤12；#13 用户显式"追加"授权）。每次失败→根因→修复→重跑闭环如下。

## A. 纯 JVM 面（test-run1~4）

| # | 现象 | 根因 | 修复 |
|---|---|---|---|
| run1 | 编译期告警/失败 | G2 测试引用 `DeviceNotFoundTest.FACT_MESSAGES` 可见性＋夹具列名口径 | 夹具常量提 public、列名以 `schema-chat-history.sql` 为准 |
| run2 | IllegalDeviceIdentifier 边界用例红 | pattern `^[A-Za-z0-9._-]{4,64}$` 的 64/65 长度边界与 null/blank 分支预期写反 | 按 schema 原文修正预期（改测试不改主码，F09/F13 语义零动） |
| run3 | ContractV2 对账红 | matrix v2 增 TOOL_UPSTREAM_ERROR 后旧断言枚举未同步 | 断言集合升 v2（登记新旧对照于 contract-hashes.md §2） |
| run4 | 全绿 | — | 6 类 28 用例 0F/0E |

## B. 真库面 G-2（g2-run5~9）

| # | 现象 | 根因 | 修复 |
|---|---|---|---|
| run5 | 上下文启动失败（首轮） | tool profile（D-07 全 false）下 `KnowledgeDocumentLifecycleController` 依赖条件缺席 `DocumentVectorIndexService` | @MockitoBean 补 1 枚（测试面自闭合，H2 不改主码） |
| run6 | 第二层缺席 | `AiSyncController`→`VectorReconciliationService`（pgvector 条件） | 补第 2 枚 |
| run7 | 第三层缺席 | `RagRetrievalService`→`SimilarityRetrievalService` 等（链式暴露，模式一致） | 全量静态扫描"17 条件缺席类 × 无条件消费者"闭包，一次补至 5 枚（+HybridSearchService/SimilarityRetrievalService/TableRecordService）；上下文启动通过 |
| run8 | `java.sql.SQLException: Column count doesn't match value count at row 1`（seed L88） | chat_session INSERT **10 列 / 11 值**——多写一枚 `NULL` 致 template_version/status 全体错位 | 按 DDL 修正值列表（template_id 用 `''` 满足 NOT NULL DEFAULT），chat_message 侧核对 8/8 恒等 |
| run9(mvn#13) | **3/3 全绿 EXIT=0** | — | 清理对账 `session_left=0 message_left=0`（独立 JVM VerifyPurge，非 mvn） |

## C. 环境与事实修正（登记）

1. `settings-offline.xml` 于任务书预期路径**不存在**；`-o` 离线全轮可用（本地仓 `D:\SoftwareInstall\Apache\repository`，settings.xml `<localRepository>` 实测）。
2. mysql.exe 不在 PATH——真库验证改走 JDBC 单文件通道（JDK21 源码文件模式），不占 mvn 预算。
3. victools pin 后 `dependency:tree` 实证三件恒 4.38.0（D45 旧结论"缺件需联网"正式作废，证据链见 BASELINE-NOTE §3 + PIN-AFTER）。
4. @ToolParam 无 name() 防线沿用 D45-D14：`-parameters` 编译旗标（本轮 D46 编译日志实证）。

## D. 遗留与教训（转 D47/记忆）

- **教训固化**：tool profile 全 false 与"全量 @SpringBootTest 上下文"天然冲突——D47 若真库 IT 扩面，优先**最小 slice 配置类**（仅 DataSource+history mapper+tool 装配）替代全上下文+5 mock。
- 台账默认路径相对 CWD（模块根）解析，仓根视角路径不存在——文档已声明，避免误读"未落盘"。
- I-01（ai_db 缺 d45_table_extract）与本无关，维持 one 线预建口径。
