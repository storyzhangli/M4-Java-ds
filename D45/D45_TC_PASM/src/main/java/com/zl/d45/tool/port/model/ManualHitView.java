package com.zl.d45.tool.port.model;

/**
 * 手册命中视图（KnowledgeChunk 白名单裁剪 + 归因三列，F11）。
 *
 * <p>归因三列（tenantId/deptId/deviceId）：词面轨静态语料恒为 null（=公共教学
 * 语料，评审 Q3/D10 显式放行裁决）；未来 DB/向量轨命中带归因值后，
 * 适配器逐命中委托 {@code AccessGuard.requireDocumentVisible} 过滤（H5）。</p>
 *
 * @param documentId      文档编号
 * @param documentVersion 文档版本
 * @param chunkId         片段 id
 * @param title           篇标题
 * @param section         章节
 * @param page            页码（可空）
 * @param excerpt         片段原文（引用面）
 * @param url             溯源 url（可空）
 * @param tenantId        归因租户（null=公共语料）
 * @param deptId          归因部门
 * @param deviceId        归因设备
 * @param relevance       词面相关分
 */
public record ManualHitView(
        String documentId,
        String documentVersion,
        String chunkId,
        String title,
        String section,
        Integer page,
        String excerpt,
        String url,
        String tenantId,
        String deptId,
        String deviceId,
        int relevance
) {
}
