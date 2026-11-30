# D47 检索安全整改设计（retrieval-security-redesign）

- 基线：commit `0b717e07`（R01+R02）；扫描证据：`../scan/pre-fix-code-scan.md`。
- 本文档是任务书§16 第二步交付物：先定方案与裁决，再动代码。

## 1. 整改一：权限过滤前移到检索阶段（P0）

### 1.1 现状缺陷（实测）

`KnowledgeRetrievalService.search()` 内部 `scored.stream().limit(maxSources)`（生产 maxSources=3）——**截断先于归因/guard**。adapter 循环里的 topK break 只是二次截断：被丢弃的越权命中已消耗候选名额，排名 4-N 的合法命中在到达 adapter 前就被服务层截掉了。R01/R02 夹具（≤4 条）低于 limit，未暴露此缺陷——登记为**扫描新发现（加重项）**。

### 1.2 目标形态与实现

```mermaid
graph TD
    A["searchManual(args, auth)"] --> B["构建 candidateFilter（documentId/section 参数谓词 + 归因可见性谓词）"]
    B --> C["KnowledgeRetrievalService.search(query, candidateFilter)"]
    C --> D["corpus.allChunks() 逐片段：先过 filter，不可见者不进评分"]
    D --> E["评分 + 排序 + limit(maxSources)"]
    E --> F["adapter 复核环（防元数据漂移）"]
    F --> G["excerpt 裁剪 + sourceId + topK"]
```

- 检索服务新增重载 `search(String query, Predicate<KnowledgeChunk> candidateFilter)`，谓词作用于 L47 评分循环**之前**；原 `search(String)` 委托（Predicate.alwaysTrue），18 处既有调用方零连坐。
- adapter 的 documentId/section 参数过滤**合并进同一谓词**（现状也是截断后过滤，一并前移）。
- 归因按 documentId 粒度 memo（每次调用一个 `Map<String, DocVerdict>`），一个文档一次 resolve——**G-1 判据随之修订**：`resolve 次数 == 候选涉及的不同 documentId 数`；`requireDocumentVisible 次数 == ATTRIBUTED 命中所在文档数`。
- 复核环：service 返回后 append 前查 memo 终态（防判定中途失效），任务书§4.3-7 要求保留。

### 1.3 PF 用例映射（PF-01~10）

| 用例 | 断言 | 载体 |
|---|---|---|
| PF-01 越权文档不入候选 | 结果与 LEAK 串零出现（三面 substring=0 沿用 T-P05） | PF 类改造 |
| PF-02 filter 先于评分生效 | 真语料+真 service：谓词计数=全 chunk 数；被拒 doc 的 chunk 不进 scored | 新 PrefilterTest |
| PF-05 越权不占 Top-K 名额 | maxSources=3，拒最高分组文档→返回=其余文档 3 条（旧流程必 <3） | 新 PrefilterTest |
| PF-06 低相关合法文档回填 | rank-4 合法命中出现在结果（旧流程被截断丢失） | 新 PrefilterTest |
| PF-07 guard 缺席 | ATTRIBUTED/UNKNOWN 全 fail-closed，仅 PUBLIC 可出 | PF 类改造 |
| PF-08 权限服务异常 | 非 AUTH_FORBIDDEN → 上抛 → service TOOL_UPSTREAM_ERROR（**不是**静默丢弃） | 新 AttributionStateTest |
| PF-09 伪造租户参数 | args 含 tenantId → UNKNOWN_FIELD 拒绝（既有 G1 门禁，契约断言保留） | CT 类保留 |
| PF-10 部分可见语义 | denied 丢弃不阻断其余命中 | PF 类改造 |

## 2. 整改二：检索类型边界如实声明（P1）

实测三层证据：

1. **词面轨**：`KnowledgeRetrievalService` bigram 评分，零 Embedding/零网络（既有 C10 证据）。
2. **向量能力存在但未接入 tool**：`SimilarityRetrievalService`（`knowledge.retrieval.service`）真调 `VectorStore.similaritySearch`+`FilterExpression`，但仅 HTTP 轨入口；`tool` 包 grep 其类名 = 0 命中。PG 实连：`vector_store`=30 行、`two_vector_store`=8 行（非空；语料 chunk 与向量行的一致性未核对）。
3. **裁决（任务书§5 允许路径②）**：本工具保持 LEXICAL，**不把词面包装成向量**；契约 permissionRule/矩阵 scopeAxes/schema x-permission-rule 三处逐字声明「检索类型：词面（LEXICAL）；向量检索（VectorStore/pgvector）在 M3 链路真实存在但未接入本工具，接入为未完成能力」；matrix `notImplemented` 追加向量接入项（含"如接入，权限条件必须进 SQL metadata filter 而非检索后过滤"的前置要求）。

## 3. 整改三：归因三态（P1）

### 3.1 关键 DB 实况（本轮 JDBC 实测）

语料 3 篇在 `knowledge_document`（18 行表内）**全部登记**：status=COMPLETED、lifecycle=ACTIVE、tenant/dept/device **全 NULL**、version=1。

### 3.2 三态定义（数据驱动，零 DDL，零硬编码 documentId）

```java
enum AttributionStatus { PUBLIC, ATTRIBUTED, UNKNOWN }
record DocumentAttribution(AttributionStatus status, String documentId,
        String tenantId, String deptId, String deviceId, String documentVersion)
```

| 表状态 | 判定 | 依据 |
|---|---|---|
| 无记录 | **UNKNOWN** → fail-closed 丢弃 | 「表里没有」≠「公共」——原缺陷正是把两者混同 |
| 有记录但 status≠COMPLETED 或 lifecycle=DELETED | **UNKNOWN**（登记失效） | ATTR-06：已删文档残留 chunk 不得作为有效来源 |
| 有效 + 归因三列全 NULL | **PUBLIC** | 明确数据依据=登记行本身（部署方在表内显式登记无主公共资料） |
| 有效 + 任一归因列非空 | **ATTRIBUTED** → guard 判定 | KP1 判定权威唯一 |
| 回读 DB 异常 | **上抛**（非 empty 非放行） | ATTR-05 → TOOL_UPSTREAM_ERROR |

- 端口签名 `Optional<DocumentAttribution> resolve` → `DocumentAttribution resolve`（恒非空，状态内置），彻底消除 empty 歧义。
- 生产行为核对：语料 PUBLIC 结果码不变（OK/EMPTY 语义保留），**行为差异仅在"表缺记录"场景**（原放行→现拒绝）——这是整改目标本身，不是回归。
- `documentVersion` 自表列回填（首次获得权威值 "1"）。

## 4. 整改四：异常精确分类

adapter 判定环 `catch (RetrievalException e)`：仅 `"AUTH_FORBIDDEN".equals(e.getErrorCode())` → denied++ 丢弃（部分可见语义）；**其余 RetrievalException 与非 RetrievalException 一律上抛**——service 分码既有：其他 AUTH_*→DENIED_*、非 Retrieval 异常→`TOOL_UPSTREAM_ERROR`（实测 L193-207 分支在位）。禁止再把权限服务故障伪装成"该命中越权"。

## 5. 整改五：sourceId 追溯契约

`ManualHitView` 增 `sourceId`（chunkId 之后，record 12→13 字段）：值=`documentId + "#" + chunkId`。性质：稳定（同源恒等）、可反解（首个 `#` 分割→定位 document/chunk）、跨文档不碰撞（documentId 字符集不含 `#`，schema pattern `[A-Za-z0-9._:-]{1,128}` 实测无 #）。兼容：新增字段不破坏既有 accessor（H7 输入面 allowedFields 不变；契约 bump v3→v4 声明结果面字段）。

## 6. 整改六：ChatClient 工具回环两层测试

- **第一层（必做，纯 JVM）**：`ChatClient.builder(mock ChatModel)` + `FunctionToolCallback`（function 体桥接 **ToolInvokeService.invoke**——保证模型环路与 HTTP 环路走同一安全门+台账，不是裸调 adapter）。脚本：轮 1 返回 tool_call（search_fault_manual + JSON 参数），轮 2 断言 Prompt 含 `ToolResponseMessage`（工具结果回传）并返回终答。五断言：工具真实执行、结果进入二轮上下文、台账计数+1、未选工具时执行数=0、非法参数经门拒（TOOL_ARGS_*）。
- **第二层（真实模型）**：**NOT_RUN**。实测阻碍：全仓 `ChatModel` 实现 = 0（`DeepSeekAiChatService` implements 自定义 `AiChatService`，toolCall/tools 命中 0），真实模型 Tool Calling 协议层不存在——尽管 DEEPSEEK/DASHSCOPE key 在位也无法产生真实工具环。接入自研 ChatModel 适配器 = D48 工程。禁止伪造真实调用日志。

## 7. 历史遗留修复（§11 点查结论）

- **FIX-A 审计写失败静默**：`ToolInvokeService` L311 丢弃 `ledger.write()` 返回值。修复：`boolean auditWritten` + 失败 `LOG.error`（traceId/tool/status），主链不阻断（只读工具可用性权衡，失败策略=尽力写入+失败可见，写入契约 notes）。
- **FIX-B 虚拟线程执行器生命周期**：`@PreDestroy shutdownToolExecutor()` 方法体只有注释（实测），`service.shutdown()`（L370 shutdownNow）从不在容器关闭时执行。修复：`@Bean(destroyMethod = "shutdown")` 真接线，删除空壳方法。

## 8. 契约与测试同步口径

- catalog v3→**v4**、matrix v2→**v3**、schema 不变结构仅 x-permission-rule 三方逐字串同步；SHA 重锁 `contract-hashes.md`；ledger 历史 v3 行保留不改写（基线纪律）。
- 既有 7 类 34 用例：**保留全部安全断言语义，适配新构造器/新三态**（portOf 显式 PUBLIC 表、retrievalReturning 改为真正应用谓词）；新增 3 类（Prefilter / AttributionState+Exception / ChatClientMock）+ 审计与生命周期并入；总数以实测为准。
- mvn 预算：本轮自宣 ≤7；启动冒烟 +1（tool profile，R01 教训「回归绿≠接线绿」——动 @Bean/构造器必须冒烟）。
