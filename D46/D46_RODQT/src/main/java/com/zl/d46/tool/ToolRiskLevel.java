package com.zl.d46.tool;

import com.zl.d46.tool.ToolCatalog;

/**
 * 工具风险等级（契约冻结级，任务书 §6.1）。
 *
 * <p>R3_WRITE_FORBIDDEN 仅存在于分类学：任何目录条目声明 R3 将在
 * {@link ToolCatalog} 构造期被拒绝（KP7 注册期零写面），运行期不可达。</p>
 */
public enum ToolRiskLevel {

    /** 只读、静态语料面（无跨租户资源标识入参，仍过全部门禁）。 */
    R1_READONLY_STATIC,

    /** 只读、含可寻址资源标识（设备/工单），跨租户敏感，设备轴精确命中。 */
    R2_READONLY_SCOPED,

    /** 写语义。不注册、不装配、无端点；请求即 TOOL_SIDE_EFFECT_FORBIDDEN。 */
    R3_WRITE_FORBIDDEN
}
