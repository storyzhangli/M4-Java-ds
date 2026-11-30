package com.zl.d47.tool.port;

import com.zl.d47.tool.port.model.DocumentAttribution;

import java.util.Optional;

/**
 * 文档归因回读端口（D47/D-05 新增唯一端口——复活 F03 死分支的数据桥）。
 *
 * <p>口径：{@code Optional.empty()}＝该 documentId 不在 knowledge_document
 * （如 classpath 教学语料）＝公共语料，显式放行并留痕 {@code PUBLIC_UNATTRIBUTED}；
 * 非空＝带归因命中，必须交 {@code AccessGuard.requireDocumentVisible} 判定（KP1）。</p>
 *
 * <p>异常纪律（KP3）：回读层故障（DB 不可达等）必须上抛，禁吞成 empty——
 * "归因不可判定"≠"无归因"，前者走 UPSTREAM_ERROR 通道，不得让越权命中借
 * empty 语义漏过过滤（fail-closed 取向）。</p>
 */
public interface DocumentAttributionPort {

    Optional<DocumentAttribution> resolve(String documentId);
}
