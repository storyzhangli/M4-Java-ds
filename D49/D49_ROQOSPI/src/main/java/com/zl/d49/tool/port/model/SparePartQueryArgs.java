package com.zl.d49.tool.port.model;

/**
 * 备件查询入参（deviceModel 必填；partKeyword 可选）。
 */
public record SparePartQueryArgs(String deviceModel, String partKeyword) {
}
