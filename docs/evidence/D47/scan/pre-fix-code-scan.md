# D47 整改前代码扫描报告（pre-fix-code-scan）

- 扫描基线：commit `0b717e0714d45cda2e6a0345d52fca7e9de34c28`「D47 项目迭代」（= R01+R02 已入库），`git status --porcelain` = 0，HEAD 实测与任务书声明一致。
- 扫描方式：逐文件 Read + Select-String 实测（不凭 R02 记忆行号）；DB 实况经单文件 JDBC 探针 `D47Probe.java`（mysql-connector-j 8.0.31 + postgresql 42.7.2，JDK21）。
- Maven 结构实测：**repo 根无聚合 pom**（`Test-Path M4-Java-ds\pom.xml` = False），`mvn clean test` 按模块执行，本整改在 `D47/D47_ROFKRT` 模块内运行（任务书§12"多模块先确认聚合结构"→ 实况为单模块独立运行，如实登记）。

## §3.4 扫描表（任务书六行格式）

| # | 检查项 | 当前证据（文件:行，实测） | 整改项 | 风险级别 | 判定 |
|---|--------|--------------------------|--------|----------|------|
| 1 | 权限过滤发生在哪一步 | `KnowledgeRetrievalService.search()` L56-57 在**服务内部** `limit(maxSources)` 截断；`KnowledgeManualSearchAdapter.searchManual()` L75-110 在返回结果之后才做归因/guard/丢弃 | 整改一 | **P0（比任务书预估更严重）** | 违反。任务书§4.1"越权文档占 Top-K 名额"成立且加重：生产 `max-sources=3` 时截断先于归因，adapter 循环里的 topK 只是二次截断——合法但排名 4-5 的可见文档**永远回不来**。R01/R02 未暴露因测试夹具 ≤4 条 < limit。documentId/section 参数过滤同病（截断后过滤）。 |
| 2 | 候选是否先排序截断再过滤 | 同 #1：排序(L53)→截断(L57)→归因过滤(adapter L84-99) | 整改一 | P0 | 违反。修复后权限谓词必须进入 `corpus.allChunks()` 评分循环**之前**（新增 `search(query, Predicate<KnowledgeChunk>)` 重载）。 |
| 3 | 检索类型是什么 | adapter 委托 `KnowledgeRetrievalService`（bigram 词面，L37-60，无 Embedding）；`SimilarityRetrievalService`（`knowledge\retrieval\service`，L18-21 真调 `VectorStore.similaritySearch`+`FilterExpression`）仅 HTTP 轨入口，**未被 tool 包引用**（grep `SimilarityRetrieval` 于 tool\ = 0） | 整改二 | P1 | 现状描述如实（catalog 已写"词面相关度"），但缺显式 LEXICAL 声明与向量能力边界登记。修复：契约声明 `retrievalMode=LEXICAL` + 向量未接入声明 + 未完成能力登记。 |
| 4 | UNKNOWN 是否等同 PUBLIC | `KnowledgeDocumentAttributionReader`（R02 版）：`findByDocumentId` miss → `Optional.empty()`；adapter L98-99 `empty → publicSeen=true` **放行** | 整改三 | **P1** | 确认违规。"表无记录"（UNKNOWN）与"登记为公共"（PUBLIC）当前同码。修复：`AttributionStatus{PUBLIC,ATTRIBUTED,UNKNOWN}` 三态；UNKNOWN fail-closed 丢弃。 |
| 5 | 异常是否被笼统吞掉 | adapter L94 `catch (RuntimeException filtered) { dropped++; continue; }` 一把吞：AUTH_FORBIDDEN、权限服务 DB 故障、NPE 全部变成"越权丢弃" | 整改四 | P1 | 确认。修复：仅 `"AUTH_FORBIDDEN".equals(e.getErrorCode())`（`RetrievalException extends EmbeddingException`，getErrorCode 实测存在）→ 丢弃；其余上抛 → service 分码（权限服务故障=系统异常，不得伪装成权限拒绝）。 |
| 6 | 结果是否可追溯 | `ManualHitView` 12 字段含 documentId/chunkId，**无 sourceId**；`ToolCallLedger.write()` L29 javadoc 承诺"调用侧登记，不吞不抛主链"，但 `ToolInvokeService` L311 `ledger.write(entry);` **返回值丢弃** = 注释承诺与行为不一致（R02 教训同型复发） | 整改五 + §11.1 | P1/P2 | 确认两项。修复：视图加 `sourceId`（`documentId#chunkId`，可反解定位）；写失败 ERROR 日志带 traceId（失败策略=尽力写入+失败可见，只读工具不阻断主链的理由在设计文档说明）。 |

## DB 实况（JDBC 探针实测，2026-11-30 03:11）

**MySQL `ai_db.knowledge_document` = 18 行；语料 3 篇全部已登记**：

| document_id | status | lifecycle_status | tenant_id | dept_id | device_id | version |
|---|---|---|---|---|---|---|
| DOC-CNC-COOLING-001 | COMPLETED | ACTIVE | NULL | NULL | NULL | 1 |
| DOC-SERVO-TROUBLE-002 | COMPLETED | ACTIVE | NULL | NULL | NULL | 1 |
| DOC-WORKORDER-SPEC-003 | COMPLETED | ACTIVE | NULL | NULL | NULL | 1 |

→ **PUBLIC 的"明确数据依据"已存在**（任务书§6.3 要求）：表内登记 + status=COMPLETED + lifecycle=ACTIVE + 归因三列全 NULL = 显式公共登记，**无需配置白名单、无需硬编码 documentId**。三态映射改为纯数据驱动：
- 表无记录 → UNKNOWN（fail-closed 丢弃）
- 记录存在但 status≠COMPLETED 或 lifecycle=DELETED → UNKNOWN（登记失效，覆盖 ATTR-06 已删文档）
- 记录存在且有效且三列全 NULL → PUBLIC
- 记录存在且有效且任一归因列非空 → ATTRIBUTED（guard 判定）

副作用（正面）：`documentVersion` 首次获得权威真值（表列 version=1）。DB 连接注意：JDBC 需 `allowPublicKeyRetrieval=true`（caching_sha2_password）。

**PostgreSQL `192.168.200.153/spring_ai`**（env PG_VECTOR_PASSWORD 在位，驱动 42.1.4 不支持 scram 认证、42.7.2 可用）：`vector_store` = **30 行**、`two_vector_store` = **8 行**（非空），另有 d30~d47/one_* 历史表 25+ 张（`d47_vector_store` 存在）。→ 整改二证据：向量存储本体真实可用，但 **tool 链路未接入**（tool 包零引用 SimilarityRetrievalService），且语料 chunk 是否已入向量表未核对——工具声明 LEXICAL，向量接入列未完成能力。

## §11 历史遗留复核结论（本轮实测，不假设已解决）

| 遗留项 | 实测证据 | 结论 | 处置 |
|---|---|---|---|
| 审计写失败处理 | `ToolCallLedger.write` L29-40 catch IOException→return false；`ToolInvokeService` L311 返回值丢弃 | **未解决**（静默吞，注释承诺"登记"未兑现） | 本轮修复 FIX-A |
| 虚拟线程生命周期 | `ToolInvokeService` L66 `newVirtualThreadPerTaskExecutor()`，L370 `shutdown(){virtualThreads.shutdownNow();}` 存在；但 `ToolAssemblyConfiguration.shutdownToolExecutor()`（@PreDestroy）方法体**只有注释**，未调用 shutdown | **未解决**（接线空壳，容器关闭不触发 shutdownNow） | 本轮修复 FIX-B：@Bean(destroyMethod="shutdown") 真接线，删除空壳 |
| ChatClient 真实工具环 | `DeepSeekAiChatService` L50 implements **自定义 `AiChatService`**，非 Spring AI `ChatModel`；grep toolCall/ToolCall/tools 于该类 = 0 命中（全仓 ChatModel 实现 = 0） | **未建立**（真实模型 Tool Calling 无协议实现） | 第一层 Mock ChatModel 集成测试必做；第二层真实模型 **NOT_RUN**（阻碍：仓内无 Spring AI ChatModel 实现，真实模型经自研 HTTP 服务不支持 tool 协议；接线属 D48，禁止伪造日志） |
| D46 设备面回归 | D46 模块代码零改动（H12）；D47 测试链 7 类 34 用例基线在 0b717e0 | 保持 | 整改后 `mvn clean test` 全量含继承用例，如实登记 |

## 其他实测（勿重扫面）

- `ToolProperties`（prefix=app.tool）现有 7 字段，无 publicDocumentIds——按 DB 实况**不需要**该字段（PUBLIC 依据在表内）。
- `service.search()` 调用方全仓 18 处（HybridSearch/Orchestrator/E2E runner/Controllers…）→ **只加重载不动原签名**，零连坐。
- `RetrievalException(ResultCode, message, errorCode)` 三参构造 + `getErrorCode()` 实测存在；guard 拒绝码字符串 = `"AUTH_FORBIDDEN"`（R01 实测沿认）。
- `KnowledgeDocument` 域对象含 `version/status/lifecycleStatus/tenantId/deptId/deviceId` ✓ 三态所需列齐全，零 DDL 维持。
- 环境密钥：DEEPSEEK_API_KEY/DASHSCOPE_API_KEY/PG_VECTOR_PASSWORD 用户级存在（True）；MYSQL_PASSWORD 不存在，走 yml 兜底 123456（本地测试库，按项目规则§2.6 不作本轮重点）。
