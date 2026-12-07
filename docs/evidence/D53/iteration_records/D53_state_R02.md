# D53 迭代状态记录 · R02（缺陷扫描整改轮）

时间：2026-12-07　仓库 HEAD：`8cfa00e49fd3509965aa32bd48706565d6ab49ad`（零 git 写）
本轮授权范围：缺陷扫描 + 明显缺陷最小修复 + 质量报告。**不含**建表/ALTER、契约面变更、
封闭枚举扩值、前代冻结件原文改动、git 写、pom 变更。

## 一、结论

1. 扫描命中 7 项（Q1–Q7）：真缺陷 4（Q1 门禁取值不同源／Q2 词面误触放宽 allowlist／
   Q6 I6 生产侧零观测／Q7 locale 静默失效），一致性 1（Q3 钳制口径分裂），
   文档型 1（Q4 注释失实 3 处），命中但否决 1（Q5 与在册裁决 V-7 冲突 → 修法已回滚）。
2. 修后全量重跑：**`Tests run: 215, Failures: 0, Errors: 0, Skipped: 0` / BUILD SUCCESS**，
   两次现跑（01:20 min `q-fix-full-suite.log`；终态 01:06 min `q-fix-final.log`，8 类加和核对一致）。
3. 真进程 4 臂复验全 PASS，其中 R6 臂直接证明 Q1 修复抓到了旧全局不等式会放行的越界组合。
4. 本轮**未引入**任何新配置键、新依赖、新端点、新错误码；catalog/matrix/21 列台账零改动。

## 二、文件面（本轮）

主源码 6 件：`ToolRetryPolicy`(+66) `ToolFailureClassifier`(+40) `ToolRegistrationGuard`(+27)
`ToolInvokeService`(+33) `ToolProperties`(+11，实为 Q5 回滚后的裁决登记注释) `ToolExecutionRecord`(+1，注释)。
测试 3 件：`ToolRetryPolicyTest` 25→30　`ToolFailureClassifierTest` 59→76　`ToolRetryLoopServiceTest` 33→35。
文档 2 件同步口径：`docs/proj_docs/D53/D53-01`（24494→29349 B）`D53-02`（14699→17029 B）。
证据新增：`defect/defect-scan.md`、`verify/quality-report.md`、`startup/q-smoke-*-result.txt`(4) +
`q-smoke-arms.json`；追加节：`test/surefire-summary.md`(R03)、`startup/smoke-summary.md`、`verify/delivery-gates.md`。
临时件（禁自动删除）：`docs/temp_docs/D53/` 下 `q-fix-targeted-{1,2,3}.log`、`q-fix-full-suite.log`、
`d53-q-smoke.ps1`、`patch-docs-Q.ps1`、`patch-docs-Q2.ps1`、`write-q-evidence.ps1`、
`q-smoke-R2-exec-record.jsonl`；日志 `logs/D53/q-smoke-*.log|-err.txt`。

## 三、遗留（待用户拍板，本轮不自行扩展）

1. O-1：默认态（`n=1`）单工具超时贴链预算的问题不在本轮门禁覆盖内（门控在 `n>1`，理由已入注释与文档）。
   若要默认态也校，等于给现网新增可失败面，需单独授权。
2. 注入器是否移至生产侧 `@ConditionalOnProperty`（决定 §15-11「注入开」真进程臂能否 NOT RUN → PASS）。
3. `catalog.module` 错值（O-4）、matrix v7→v8、`d53.e2e.*` 死配置、`ToolStatus.java:25`/`ToolReasonCode.java:20`
   KP8 注释扩写、凭据在册形态处置——均沿用前轮挂账，本轮零动作。
4. O-5：Q7 的 locale 独立进程臂（需 tr/az 缺省 locale 的真 JVM）。