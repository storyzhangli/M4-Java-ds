package com.zl.d51.tool.draft;

/**
 * 工单草稿状态（任务书 D51 §7.1 N3）。
 *
 * <p><b>单值封闭枚举</b>：本轮需求只生成「待审批草稿」，不存在第二条流转路径
 * （D51任务书 §5.2 I4「状态单调只进待审批」、§14 D-13「不提供审批/取消工具」）。
 * 因此本枚举刻意只有 {@link #PENDING_APPROVAL} 一个常量——<b>不是占位，而是范围声明</b>：
 * 任何新增取值都等于在本轮内偷偷打开工单流转面，属越界（D51任务书 §6.5 自造闭环防线）。</p>
 *
 * <p><b>禁名 {@code DRAFT}</b>（D51任务书 §4-F14）：{@code DRAFT} 字面在本仓 main 已有
 * 4 处命中，全部指知识库侧 {@code DocumentLifecycleStatus.DRAFT}（文档生命周期态），
 * 同名不同义会让「草稿」一词在日志/台账/断言里失去唯一指向。</p>
 *
 * <p>落库口径：列 {@code two_ticket_draft.status} 为 {@code VARCHAR(32) NOT NULL}，
 * 写入值恒等于本枚举 {@code name()}；仓储面无 UPDATE 路径（D51任务书 §5.2 I3），
 * 故列值在全轮内不可能偏离 {@code PENDING_APPROVAL}（由
 * {@code TicketDraftWriteGuardNegativeTest} 以反射断言「无 update/delete 方法」锁死）。</p>
 */
public enum TicketDraftStatus {

    /** 待审批：草稿已落库，尚未进入任何工单流转（本轮唯一合法态）。 */
    PENDING_APPROVAL;

    /** 与既有枚举一致的机器码口径（{@code ToolReasonCode#code()} 同形：name 即码）。 */
    public String code() {
        return name();
    }
}
