package com.zl.d48.tool;

import com.zl.d48.tool.ToolReasonCode;
import com.zl.d48.tool.ToolStatus;
import com.zl.d48.tool.audit.ToolCallLedgerEntry;

import java.util.List;

/**
 * 工具执行结果（任务书 §6.1）。
 *
 * <p>items 为端口视图 record 的裁剪后列表（≤maxResultItems）；拒绝路径
 * items 恒为空列表（G-4"拒绝+零执行+台账"三条件之一，T-P02/03/04 断言面）。
 * totalCount 记录裁剪前命中数。</p>
 *
 * @param toolName      工具名
 * @param status        七态状态（传输层）
 * @param reasonCode    机器码（12 码，KP5 三分码）
 * @param items         结果视图（拒绝必空）
 * @param totalCount    裁剪前命中数
 * @param elapsedMillis 实际耗时
 * @param timeoutMillis 生效超时预算
 * @param auditEntry    本次调用台账行（内存镜像，与 JSONL 落盘一致）
 */
public record ToolExecutionResult(
        String toolName,
        ToolStatus status,
        ToolReasonCode reasonCode,
        List<?> items,
        int totalCount,
        long elapsedMillis,
        int timeoutMillis,
        ToolCallLedgerEntry auditEntry
) {

    /** 拒绝/异常态统一空结果面（KP4 与不存在同型 + G-4 零数据出栈）。 */
    public static List<Object> emptyItems() {
        return List.of();
    }
}
