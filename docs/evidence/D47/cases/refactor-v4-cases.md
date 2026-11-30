# D47 整改轮 v4 用例集（57 例 × 11 类）

> 口径：本文档为**整改轮终态**用例全集，来源=测试源码 `@DisplayName` 实提（非手写清单）。
> 历史 R01 v1 用例集（`permission-filter-cases.md`）与 R02 文档保留不改写，本表为最新权威。
> 结果：run5/run6 `Tests run: 57, Failures: 0, Errors: 0, Skipped: 0`（日志 logs/d47-r3-run5-final.log、surefire-r3/ 11 类台账）。

## 1. KnowledgeToolPrefilterTest（整改一：权限前移，5 例）

| 用例 | 判据要点 | 对应任务书 |
|---|---|---|
| PF-02 | 谓词作用于全部片段（评分/截断**前**），调用数==语料规模 | §4.1 前移 |
| PF-05/06 | 拒 D2 后 Top-3 满员回填 D1/D3/D4；旧检索后过滤仅 2 条（铁证差=被拒数） | §4.1 名额回收 |
| PF-03 | 全部命中未登记（UNKNOWN）→ adapter 结果空（旧实现会全量放行） | §4.3 fail-closed |
| PF-04 | 语料显式 PUBLIC 登记→正常出结果且谓词先行 | §4.2 三态 |
| PF-10 | documentId/section 参数过滤进入检索谓词（同受截断前移红利） | §4.1 同病修复 |

## 2. KnowledgeToolAttributionReaderTest（整改三 Reader 侧，5 例）

| 用例 | 判据要点 |
|---|---|
| RD1 | 有效登记+有主→ATTRIBUTED，三列+version 逐字映射（不加工不补造） |
| RD2 | 有效登记+三列全 NULL→PUBLIC（DB 实测语料 3 篇即此形态） |
| RD3 | 表 miss/空参→UNKNOWN（**没登记≠公共**，整改三核心）；回读异常上抛 |
| RD4 | 登记失效→UNKNOWN：status≠COMPLETED 或 lifecycle=DELETED |
| RD5 | 构造 fail-fast：null 仓储直接拒绝（锁定 R02/D-47R2-01） |

## 3. KnowledgeToolAttributionStateTest（整改三主链侧+整改四，5 例）

| 用例 | 判据要点 | 对应任务书 |
|---|---|---|
| ATTR-A | UNKNOWN 唯一命中→TOOL_EMPTY（禁 OK 假面，禁按公共放行） | §4.2 |
| ATTR-B | AUTH_FORBIDDEN→拒绝面部分可见：唯一命中被拒→EMPTY 且 guard==1 | §4.2/§7 |
| ATTR-C | 权限服务 DB 故障→TOOL_UPSTREAM_ERROR，禁伪装越权 | §7.2 精确分类 |
| ATTR-D | 非 AUTH_FORBIDDEN 的 RetrievalException 同样上抛（**禁一把吞回归锁定**） | §7.2 |
| ATTR-E | UNKNOWN 丢弃在台账留痕 resultCount=0（EMPTY 行可审计，非无痕） | §7.1 |

## 4. KnowledgeToolAuditLifecycleTest（§11 历史复核 FIX-A/FIX-B，3 例）

| 用例 | 判据要点 |
|---|---|
| AF1 | FIX-A：台账不可写→主链仍 OK（可用性权衡）且 ERROR 日志可见（**禁静默**，Q:\不存在盘符触发） |
| AF2 | FIX-B：toolInvokeService bean 声明 destroyMethod=shutdown（容器关闭真回收，替代 R02 空壳 @PreDestroy） |
| AF3 | shutdown 幂等且不反噬既有结果对象 |

## 5. KnowledgeToolChatClientMockTest（整改六第一层，4 例）

> 实现基座：ChatClient + ScriptedChatModel（implements ChatModel，响应脚本化）+ **真实 DefaultToolCallingManager**（Spring AI 1.1.8 javap 实证：无 AbstractChatModel/ToolCallingAdvisor，循环契约在 ChatModel 实现侧）。工具函数体桥接 ToolInvokeService（与 HTTP 同门禁同台账）。

| 用例 | 判据要点 | 对应任务书 |
|---|---|---|
| TOOL-1 | 闭环：脚本 tool_call→真实框架执行→**第二轮 Prompt 含 ToolResponseMessage**→终答；端口恰 1 次 | §9.2 必做断言组 |
| TOOL-2 | 模型环路调用在主链同一台账落 1 行（actorUserId/traceId≥16 字符） | §9.2 审计联动 |
| TOOL-3 | 未选工具→端口 0 次执行、台账 0 行 | §9.2 |
| TOOL-4 | 模型给非法参数（query minLength=2 违例）→G1 拒、ARGS_INVALID 回传模型、端口零执行 | §9.2 门禁先于端口 |

## 6. KnowledgeToolContractV4Test（契约互锁，8 例）

| 用例 | 判据要点 |
|---|---|
| CT1 | 版本同步三处：catalog v4 / matrix.catalogVersion v4 / matrixVersion v3 |
| CT2 | allowedFields==schema.properties 键集且序一致；requiredFields==required |
| CT3 | **maxArgLength(200)≥string 域上限(200)**（整改闭合 128 vs 200 矛盾）；topK.maximum==5==maxResultItems |
| CT4 | 工具主描述四方逐字一致：catalog==schema==@Tool |
| CT5 | topK 字段描述逐字一致：schema==@ToolParam，1-5 口径 |
| CT6 | 权限声明逐字一致 + 整改语义在位：三态/fail-closed/Top-K 名额/**LEXICAL** |
| CT7 | 不变量守恒：四工具名/dataAvailability 集不变；matrix 每行 sideEffect NONE+身份字段全禁 |
| CT8 | v4 新增：matrix T-P11/T-P12 用例在位 + 审计失败策略/destroyMethod 入 notes |

## 7-11. 沿袭类（R01/R02 迁移，改造适配 v4 语义）

| 类 | 例数 | 整改轮适配点 |
|---|---|---|
| KnowledgeToolPermissionFilterTest | 8 | PF2 G-1 计数改 times(ATTRIBUTED 文档数)；PF3 增 PUBLIC≠ATTRIBUTED≠UNKNOWN 分列；PF6 语义=guard 缺席仅显式 PUBLIC 保留；PF8 UNKNOWN 三面零出现 |
| KnowledgeToolTraceabilityTest | 7 | 新增 **TR6/TR7 sourceId**（docId#chunkId 恒等可反解、跨文档不碰撞、幂等稳定键）——整改五 |
| KnowledgeToolEmptyStateTest | 6 | ES2/ES3 断言收紧为 UPSTREAM_ERROR 禁降级（整改四口径） |
| KnowledgeToolEndToEndTraceTest | 3 | ET2 台账 21 列恒等沿用；注释更新（模型回环已建成，不再是 NOT RUN） |
| KnowledgeToolExcerptLimitTest | 3 | 零改动全绿（回归面） |

## 覆盖矩阵小结（任务书 §4-§9 判据 → 用例）

| 任务书判据 | 用例锚点 | 状态 |
|---|---|---|
| 权限检查在检索阶段前移 | PF-02/PF-05/PF-10 | PASS |
| PUBLIC/ATTRIBUTED/UNKNOWN 三态，禁 empty=公共 | RD1-4/ATTR-A/ATTR-E/PF8 | PASS |
| 越权丢弃不静默、日志可观测 | PF5/ATTR-E | PASS |
| 异常精确分类禁一把吞 | ATTR-C/ATTR-D/ES2/ES3 | PASS |
| sourceId 追溯 | TR6/TR7 | PASS |
| ChatClient 闭环集成测试 | TOOL-1~4 | PASS（第一层） |
| 真实模型调用 | — | **NOT_RUN**（§9.3 阻碍见 e2e/real-model-tool-call.md） |
| 台账写失败非静默 | AF1 | PASS |
| 资源释放非空壳 | AF2/AF3 + 启动冒烟 | PASS |
| 向量/词面边界如实声明 | CT6 + catalog v4 permissionRule | PASS |
