package com.zl.d46.tool.port.model;

/**
 * 备件视图（契约齐备、结构化库存未实现——D4/UNAVAILABLE）。
 */
public record SparePartView(
        String partCode,
        String deviceModel,
        String partName,
        String sectionRef,
        String stockNote
) {
}
