# D47-R01 权限过滤案例集（G-1/T-P05）

测试类：`KnowledgeToolPermissionFilterTest`（7/7 绿）。夹具：1 公共片段 + 2 带归因片段
（DOC-X1/DOC-X2 → tenant=T-X, dept=D-X, device=dev:x-1/x-2），调用方身份 T-A。

| 用例 | 场景 | 判据 | 实测 |
|---|---|---|---|
| PF1 | denyingGuard + 2 归因命中 | 仅公共命中入结果；结果无 LEAK-MARK 子串 | PASS（1 条） |
| PF2 | 同上 | `verify(guard, times(2))` ——G-1 硬判据 | PASS |
| PF3 | 全公共语料 + spy 真 guard | `verify(guard, never())` ——归因判定零空转 | PASS |
| PF4 | allowingGuard + 2 归因命中 | 3 条全保留且 tenantId/deptId/deviceId 如实回填（非 null 假面） | PASS |
| PF5 | 全越权 | INFO 行 `hits=3 dropped=2 visible=1 attributionSource=MIXED`；query 原文/越权内容禁入日志 | PASS |
| PF6 | guard 缺席（@Tool 直调面） | 带归因命中 fail-closed 丢弃，公共保留 | PASS |
| PF7 | allow vs deny 对照 | 同输入同端口，结果差异只来自 guard 行为（H5 适配器零自比） | 3 vs 1 PASS |

## 真实 guard 交叉验证（测试过程副产品，值得留档）

初版 PF4 用 `permissiveGuard()`（真 AccessGuard+scope=ALL 哨兵）跑出 **1 而非 3**：
`requireDocumentVisible("T-X","D-X",...)` 对身份 T-A **真实抛出**——行级判定代数
（`PermissionScope.allows`，缺失键 fail-closed）按预期工作，证明复活分支不是"调用了
但恒放行"的二级假绿。PF4/PF7 遂改用 stub guard 表达"guard 通过"支路，越权支路由
PF1/PF2/PF5 覆盖。两面分开后，**通过/拒绝/缺席/空转四类 guard 行为全部有独立断言**。

## 部分可见语义（D-05 裁决落地）

越权命中仅 `dropped++ continue`，不整体拒——与 catalog v3 permissionRule
"AUTH_FORBIDDEN→仅丢弃该命中"逐字对应；全部越权时结果空→service 判 EMPTY
（totalCount=0），状态码语义与"无命中"同型（KP4 不泄露存在性）。
