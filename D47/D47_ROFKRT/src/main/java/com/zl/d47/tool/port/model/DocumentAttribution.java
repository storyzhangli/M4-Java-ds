package com.zl.d47.tool.port.model;

/**
 * 文档级归因三元组（D47/D-05，F05：复用 knowledge_document 既有三列，零 DDL）。
 *
 * <p>语义纪律（KP1/H2）：本 record 只是数据搬运，不做任何可见性判定；
 * 判定唯一权威是 {@code AccessGuard.requireDocumentVisible}（既有 5 处调用点同构）。</p>
 *
 * @param tenantId 租户（可 null=缺失键，guard 侧 fail-closed 拒）
 * @param deptId   部门（词面轨接入期暂传 null，F05 列存在但检索链不供）
 * @param deviceId 设备（同上）
 */
public record DocumentAttribution(String tenantId, String deptId, String deviceId) {
}
