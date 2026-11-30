# D47 统一终版回归报告（final-regression-report，整改轮封板口径）

> 任务书 §7-P2"统一 final-regression-report"交付件：**一个文件回答"D47 现在到底什么状态"**，
> 取代此前分散的 R01 三轮报告与 R02 质量报告口径（两文件保留为历史，禁改写）。
> 生成时间：2026-11-30；代码锚：整改 commit（父=0b717e0）；mvn 预算 6/7；模型调用 0 次。

## 1. 终态数字（run6 终版全量）

| 维度 | 数值 | 证据 |
|---|---|---|
| 全量回归 | **Tests run: 57, Failures: 0, Errors: 0, Skipped: 0 / BUILD SUCCESS** | `%TEMP%\d47-r3-run6.log` 归档 logs/d47-r3-run5-final.log + surefire-r3\ 11 类台账 |
| 测试类 | 11（R01 六类改造 + 整改新增 4 + ET 沿用） | cases/refactor-v4-cases.md |
| 启动冒烟 | Started 6.034s / Tomcat 9090 / 三门禁臂 200 且语义正确 | logs/d47-r3-boot-smoke.log + fix-summary §5 |
| 契约 | catalog v4 + schema v4 + matrix v3，源↔副本逐字节一致 | contract/contract-hashes.md 新锁 |
| 真实模型 | **NOT_RUN（0 次）** | e2e/real-model-tool-call.md |
| 向量端到端 | **NOT_RUN（未接入，声明 LEXICAL）** | matrix v3 notImplemented |

## 2. 任务书十六节完成度总账

| 节 | 要求 | 状态 | 锚点 |
|---|---|---|---|
| §3 P1-1 权限前移 | 检索阶段过滤，名额回收 | **PASS** | Prefilter 5 例（PF-05 铁证差=被拒数） |
| §3 P1-2 边界声明 | 词面≠向量如实 | **PASS** | catalog v4 LEXICAL + CT6 + SimilarityRetrievalService 零引用证据 |
| §3 P1-3 归因三态 | PUBLIC/ATTRIBUTED/UNKNOWN，禁 empty=公共 | **PASS** | Reader 三态表驱动 + ATTR-A/B/E（DB 18 行实测支撑，零 DDL） |
| §7 P2-1 异常分类 | 禁一把吞 | **PASS** | ATTR-C/D + ES2/3/4 收紧 |
| §7 P2-2 sourceId | 可追溯 | **PASS** | TR6/TR7 |
| §7 P2-3 ChatClient 闭环 | mock 必做+真实有条件 | **PASS + NOT_RUN** | TOOL-1~4 / real-model 文档 |
| §7 P2-4 统一报告 | 本文件 | **PASS** | — |
| §11 台账静默 | FIX-A | **PASS** | AF1 |
| §11 @PreDestroy 空壳 | FIX-B | **PASS** | AF2/AF3 + 装配注解 |
| §13 R01/R02 复核 | 恒假短路/死分支历史结论仍成立 | **PASS** | PF2 G-1 计数 + deadcode 文档沿袭 |
| §14 交付物 | scan/design/cases/e2e/verify/双文档/state/commit | **PASS** | 本目录树 |
| §15 封板四条 | 见下 §3 | **PASS** | — |
| §16 禁令自查 | 见下 §4 | **全部未触碰** | — |

## 3. §15 封板判据逐条

1. **全量回归绿**：57/57，run6 实测（非 run5 复用——ET 注释修正后重跑）；
2. **P1 三项各自有独立测试类证明**：Prefilter / AttributionState+Reader / catalog 声明+CT6；
3. **ChatClient mock 闭环 4 例绿**：且 TOOL-1 断言第二轮含 ToolResponseMessage（真回传，非挡板）；
4. **证据链完整**：扫描→设计→代码→契约→测试→冒烟→hash 对账，跨文件 SHA/口径互锁。

## 4. §16 禁令自查（逐条否定式核验）

| 禁令 | 自查结果 |
|---|---|
| 禁只改文档不改代码 | 主码 9 文件真实变更，57 例含 30 例新断言面 |
| 禁删安全断言凑绿 | 历史安全断言全保留且**收紧**（PF2 计数口径升级、ES 禁降级、PF8 三面零出现）；唯一删除文件=CT v3 契约类，由 v4 类 8 例上位替代（任务书要求版本升级，非删安全面） |
| 禁 mock 冒充生产 | 本层自称"框架协议层闭环"；真实模型/向量/HTTP 全链路三处 NOT_RUN 显式登记 |
| 禁词面称向量 | 代码、日志行、catalog、matrix、设计文档五处统一 LEXICAL |
| 禁 NOT_RUN 写 PASS | 本报告所有未做项均标 NOT_RUN 并给阻碍证据 |

## 5. 三轮演进关系（历史口径合并）

- **R01（证真轮）**：工具轨从无到有，169→D47 六类 31 例，死分支复活；
- **R02（扫修轮）**：7 项扫修（fail-fast/悬空路径/陈旧注释等），7 类 34 例；
- **整改轮（本轮）**：架构级三 P1（前移/声明/三态）+ P2 全量 + §11 复核，11 类 57 例；
- 数字变化根因：R01/R02 夹具≤4 条低于 maxSources=3 截断线，**前移缺陷当时不可见**；
  本轮合成语料使其可证伪（PF-05）——这正是任务书§4.1 判断被代码级证实+超越（服务内部截断比 adapter 丢弃更早）。

## 6. 遗留清单（D48 输入，权威版）

1. 端点 HTTP 面身份接线（当前 DENIED_CONTEXT 封顶）→ TOOL_OK 全链路 curl 证据；
2. 真实 ChatModel 适配层（DashScope/DeepSeek）→ 模型自主选工具闭环；
3. pgvector 向量路接入本工具（权限条件进 SQL metadata filter）；
4. 凭据表（MYSQL_PASSWORD 未设，yml 兜底 123456）；
5. D46 继承 33 类连坐债务；跨租户 PG 端到端（0 行场景）；
6. `.gitattributes` D47 夹具路径补齐；INFO 可观测行无 traceId 字段。
