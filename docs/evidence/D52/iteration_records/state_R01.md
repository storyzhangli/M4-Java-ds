# D52 state_R01（two 线｜人工审批与审计）

- 时间：2026-12-05｜基线 HEAD `af560b7`（master）｜**未 commit（无授权）——交付终态=等用户验收**
- 需求：草稿待审核/批准/驳回 + 认证用户审批入口（模型不可自行批准）+ 五类测试 + 状态图/审核 API/审计样例

## 结果

| 项 | 实测 |
|---|---|
| 主码 | 新增 15 件 + 改 7 件（清单见 D52-01 §2）；compile run2 绿 |
| 测试 | **64/64 全绿 Skipped=0 BLOCKED=0**（run1 10 失败→run2 3→run3 绿，三轮均断言校准）；十族 T1–T10 |
| 建表 | two_ticket_approval：18 列 utf8mb4_0900_ai_ci，statement_count=1，重跑 delta=0，终态 0 行 |
| 冒烟 | 5 次启动三态齐：mock 绿（4031 fail-closed）/ real 拒 / deepseek 无 key fail-fast / tool.enabled guard_ok v7 / 注入 approve_ticket_draft → J1 逐字炸 exit=1 |
| 并发 | T5 真并发×5 轮：casWinDelta=1/effective=1/败者留痕——抢审无双胜 |
| 契约 | matrix v6→v7（forbiddenFields 16→18）；catalog 零动作 v7/7（I1 正确结果）；src↔target hash MATCH |
| 证据 | 16 件 × 12 目录（db/contract/git/startup/test/security/verify 前缀件/audit/concurrency/cost/iteration_records/scan 预留） |
| 文档 | D52-01（状态图/分列表/九行码表全译/A1-A19 回填）+ D52-02（ADR×8+双答辩）纯 LF |
| 预算 | mvn 11 / boot 7 / mysql 6 / pg 0 / **model 0（结构性证明非缺测）** |

## 申报（H0-4 汇总）

M-A guard 缺件 4031 拒绝（偏离 F18 放行）；M5 CAS 先行写序；§6.3 HTTP 码→Result.code 号段翻译（D-02 裁决）；台账 16 列并集；草稿表 COMMENT 失真不改；审批 Bean 不挂 tool.enabled；TTL 双读单源；A2 并入 A3；A8b 接口 javadoc 重写。

## 未决/风险

1. ADMIN 端到端 HTTP 审批链未冒烟（two_auth_principal 未建，沿 D49）——码语义全为单元+真库臂实证。
2. access.enabled=true 态未跑（同依赖 auth 表）。
3. D53 候选：auth seed 后 E2E、audit-trail 分页、TTL 租户差异化、AI 建议通道（须另立，契约已注）。

## D49 线状态（隔离，勿混）

D49 two 线 R01 完成待验收未 commit（锚 86f3beb，65/65）；D49 one 线已闭环（链 cd6264d 未 push）。本轮零触碰两线既有交付。
