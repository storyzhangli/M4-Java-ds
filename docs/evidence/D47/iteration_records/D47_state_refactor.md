# D47 状态 · 整改轮（refactor）——2026-11-30

- 模块：`D47/D47_ROFKRT`｜基线锚 HEAD=`0b717e0`（R01+R02）→ 整改 commit（本轮，任务书 §14 授权）
- 任务书：《D47 专项整改任务书：只读故障知识检索工具》（16 节，URL aka.doubaocdn.com/s/VneTTyV9V4）
- 终态：**57/57 全绿（11 类）** BUILD SUCCESS（run6 终版）｜启动冒烟 Started 6.034s｜真实模型 **NOT_RUN 0 次**｜向量端到端 NOT_RUN
- mvn 预算：6/7｜启动冒烟：1 次（tool 开关，非 e2e profile——O-07 组合陷阱规避）

## 交付物索引

| 件 | 路径（docs/evidence/D47/ 除注明） |
|---|---|
| 扫描 | scan/pre-fix-code-scan.md |
| 设计 | design/retrieval-security-redesign.md |
| 用例集 v4 | cases/refactor-v4-cases.md |
| e2e | e2e/mock-chatclient-tool-call.md（PASS）/ e2e/real-model-tool-call.md（NOT_RUN） |
| 验证 | verify/fix-summary.md / verify/gates-refactor-v4.md / verify/final-regression-report.md（统一口径） |
| 契约锁 | contract/contract-hashes.md（v4 三件 + 历史保留）+ 三件 v4 副本 |
| 日志 | logs/d47-r3-boot-smoke.log + logs/surefire-r3/×11；仓根 logs/D47/d47-r3-run1~6 |
| 双文档 | docs/proj_docs/D47/D47-01 §8、D47-02 §8（整改轮追加节） |

## 代码变更面（整改 commit 内容）

主码 9 文件（port 三态四件 / RetrievalService 重载 / adapter 重写 / ManualHitView+sourceId /
ToolInvokeService FIX-A / ToolAssemblyConfiguration FIX-B）+ 契约 3 件 v4 + 测试 11 类
（新增 4 + 改造 6 + CT4 替换 V3，V3 类文件删除）+ ET 注释修正。

## 遗留（D48 权威清单）

端点 HTTP 身份接线（当前 DENIED_CONTEXT 封顶）→ 真实 ChatModel 适配层 → pgvector 接入
（权限进 metadata filter）→ 凭据表 → D46 33 类连坐 → .gitattributes D47 夹具路径 →
INFO 行 traceId 字段。详见 final-regression-report.md §6。
