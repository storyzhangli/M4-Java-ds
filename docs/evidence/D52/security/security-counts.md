# D52 安全面实测计数（2026-12-05 21:28:52）

## 审批端点（本轮新增）
- 代码声明：TicketApprovalController.java:46 base=/api/v1/ticket-drafts；68 POST {draftId}/approval；106 GET {draftId}/approval；123 GET {draftId}/audit-trail = **3 端点**
- 冒烟实测（arm1）：POST/GET approval → HTTP 200 + code=4031（AccessGuard 未装配 fail-closed；M-A 偏离前代放行实证）
- 判定链：body 白名单(decision,comment) → 身份键(approverUserId/approver/role/tenantId/actor/userId)=4031 → 未知键=4003 → requireAdmin → service 仅收 AuthContext 身份

## requireAdmin 审批域分层计数（禁单数字口径）
- hits=7 files=1（approval 包 7 件内）

## 模型不可达三层（I1/I8）
- P-1 契约面：7 名与 J1 动词集零交集（T1-2）
- P-2 装配面：ToolRegistrationGuard 第五方排除集（T2-8/9 双臂）
- P-3 运行面：5 越界名混合码（approve/reject/decide/signoff=TOOL_UNKNOWN；close_ticket=TOOL_SIDE_EFFECT_FORBIDDEN）+ 真库状态零变化对账（T1-5）

## 审计不可复用实锤
- d51/d52_admin_audit 不存在（D52DbProbe）→ two_ticket_approval 新建必要性成立；诱饵表 java_demo.ai_m1_stock 禁用令沿用