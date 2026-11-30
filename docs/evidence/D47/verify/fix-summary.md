# D47 整改轮修复清单（fix-summary，2026-11-30）

> 基线锚：HEAD=`0b717e0`（R01+R02 全量，dirty=0）→ 整改 commit（本轮，§14 授权）。
> 终态：mvn run6 `57/57 全绿 BUILD SUCCESS`；启动冒烟 Started 6.034s。

## 1. 主码修复（9 文件，任务书 §4-§7/§11）

| # | 文件 | 修复 | 级别 |
|---|---|---|---|
| 1 | `tool/port/model/AttributionStatus.java` | 新增枚举 PUBLIC/ATTRIBUTED/UNKNOWN | P1（整改三） |
| 2 | `tool/port/model/DocumentAttribution.java` | 重写为六字段 record + unknown()/publicOf()/attributed() 工厂 | P1 |
| 3 | `tool/port/DocumentAttributionPort.java` | 签名去 Optional，恒返非空 UNKNOWN 语义显式化 | P1 |
| 4 | `tool/port/KnowledgeDocumentAttributionReader.java` | 表驱动三态：无记录/status≠COMPLETED/DELETED→**UNKNOWN fail-closed**（修复"empty≠公共混同"）；三列全 NULL→PUBLIC（DB 实测 18 行语料即此形态，零 DDL） | P1 核心 |
| 5 | `knowledge/KnowledgeRetrievalService.java` | 新增 `search(query, Predicate<KnowledgeChunk>)` 重载——**权限/参数谓词在评分与 maxSources 截断之前生效**；原签名 18 调用方零连坐 | P1 核心（整改一） |
| 6 | `tool/adapter/KnowledgeManualSearchAdapter.java` | 重写：candidateFilter 下传；仅 `"AUTH_FORBIDDEN".equals(errorCode)` 计 denied，**其余异常上抛**（整改四）；DecisionMemo 文档粒度；`mode=LEXICAL hits/denied/blocked/visible/docsPublic/docsAttributed/docsUnknown q#sha8` 可观测行（整改二） | P1 |
| 7 | `tool/port/model/ManualHitView.java` | 新增 **sourceId=docId#chunkId**（第 4 位，可反解幂等） | P2（整改五） |
| 8 | `tool/ToolInvokeService.java` | FIX-A：ledger.write 返回值不再丢弃——失败 `LOG.error`（§11 静默台账） | P1（§11） |
| 9 | `tool/config/ToolAssemblyConfiguration.java` | FIX-B：`@Bean(destroyMethod="shutdown")`，删除只有注释的空壳 `@PreDestroy`（§11 虚拟线程空壳；service.shutdown() 内含 shutdownNow 自此真正可达） | P1（§11） |

## 2. 契约同步（三件，SHA 见 contract-hashes.md 新锁）

- catalog v4：permissionRule 重写（前移/三态/LEXICAL）+ **maxArgLength 128→200**（闭合"129-200 字符必拒"口径矛盾）+ 修 module 错字；
- schema v4：新增 `x-permission-rule` 与 catalog 逐字一致；
- matrix v3：新增 T-P11（前移名额回收）/T-P12（UNKNOWN fail-closed）用例行；notImplemented 补"pgvector 未接入本工具"与"真实 ChatModel=0"两项；历史 v3 台账行保留。

## 3. 测试面（11 类 57 例 = 迁移 27 + 整改新增 30，明细 cases/refactor-v4-cases.md）

- 新增 4 类：Prefilter 5 / AttributionState 5 / ChatClientMock 4 / AuditLifecycle 3；
- 改造 6 类 + CT4 新建替换 CT3 旧文件（V3 契约类删除，历史证据在 0b717e0 内可查）；
- **KP9 纪律**：全部关键路径用调用次数断言（times/never/计数器），禁结果码假绿。

## 4. 三轮红→绿修复史（run3 9 红三类根因）

| 根因 | 定性 | 修法 |
|---|---|---|
| ① `ToolTestKit.denyingGuard()` 抛裸 RuntimeException 而非真实 `RetrievalException(AUTH_FORBIDDEN)` | **R01 假夹具**——当时 adapter `catch(RuntimeException)` 一把吞恰好掩盖；整改四规范化分类后正确暴露（假夹具被真纪律打回，属整改四的正面证据，非新缺陷） | 夹具换真实同型异常（含 import） |
| ② PF-05 用真语料"报警检查"构不出"基线 top3 含被拒+可见≥3" | 用例设计缺陷（真实语料命中分布不可控） | 改**合成语料**（KnowledgeCorpus 子类覆写 allChunks，5 文档全命中、chunkId 定序）——场景可控且断言更强（回填铁证差==被拒数） |
| ③ ChatClient 3 红：`Mockito.mock(ChatModel)` 无工具循环 | **框架事实误判**（1.1.8 javap 实证循环在 ChatModel 实现侧，无 AbstractChatModel/ToolCallingAdvisor） | ScriptedChatModel implements ChatModel + 真实 DefaultToolCallingManager（见 e2e/mock-chatclient-tool-call.md §1） |

另：run1 编译败（缺 `.repository` import）；run2 全红——**PS 行替换给 policy JSON 误加尾逗号**（R02 同型教训再犯），已按纪律 `ConvertFrom-Json` 回验修复并固化进 contract-hashes.md 校验条款；run4 编译败（PrefilterTest 缺 `chunk` static import）。**mvn 预算 6/7。**

## 5. 启动冒烟（"回归绿≠接线绿"纪律执行，R01 DEFECT-1 教训）

本轮动了 `@Bean(destroyMethod)` 与装配类，必须容器级验证：

- `mvn -o spring-boot:run -Dspring-boot.run.arguments=--app.tool.enabled=true`：**Started 6.034s**，Tomcat 9090，无 BeanCurrentlyInCreation/UnsatisfiedDependency（日志 docs/evidence/D47/logs/d47-r3-boot-smoke.log）；
- 端点三门禁臂实测（`POST /api/v1/tools/invoke`）：
  - 合法 v4 请求 → `TOOL_DENIED_CONTEXT`（HTTP 面身份接线为 D48 遗留，**门禁顺序正确**：G1 args/版本过→G2 身份拒）；
  - `catalogVersion:"v9"` → `TOOL_ARGS_INVALID`（KP10 生效）；
  - 未注册工具名 → `TOOL_UNKNOWN`；
- 冒烟额外发现：请求体字段名为 **args**（非 arguments），Jackson 对未知属性宽容→null→G1 拒——行为正确（fail-closed），登记为 API 文档注意点；
- 优雅关闭 destroyMethod 未用强杀进程验证（taskkill /F 不走 shutdown hook），**由 AF2/AF3 单元级覆盖**，如实区分。

## 6. 本轮未动面（如实登记，禁算 PASS）

- 真实模型调用：**0 次 NOT_RUN**（e2e/real-model-tool-call.md 阻碍实证）；
- 向量路端到端：工具保持 LEXICAL 声明；PG two_vector_store=8 行真实存在但未接入（matrix v3 notImplemented 登记）；
- HTTP 面 TOOL_OK 全链路：端点身份接线遗留 D48；
- D46 继承 33 类连坐债务、跨租户 PG 0 行场景：沿袭 D48（与 R02 口径一致）。
