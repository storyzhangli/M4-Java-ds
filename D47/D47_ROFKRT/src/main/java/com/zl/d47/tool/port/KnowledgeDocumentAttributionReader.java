package com.zl.d47.tool.port;

import com.zl.d47.knowledge.document.KnowledgeDocument;
import com.zl.d47.knowledge.document.repository.KnowledgeDocumentRepository;
import com.zl.d47.tool.port.model.DocumentAttribution;

import java.util.Optional;

/**
 * 生产归因读取器（D47/D-05，唯一新增 IO 桥，只读 H2/KP2）。
 *
 * <p>委托既有 {@code KnowledgeDocumentRepository.findByDocumentId(String)}
 * （F05：MybatisKnowledgeDocumentRepository 回填三列），零新 SQL、零新表。</p>
 *
 * <p><b>R02/D-47R2-01 fail-open 消除</b>：仓储改为必需注入（fail-fast）。
 * 旧实现用 ObjectProvider 缺席时返回 {@code Optional.empty()}——把"归因机制不可用"
 * 误标为"无归因公共语料"，违反 {@link DocumentAttributionPort} javadoc 的 KP3 纪律
 * （"归因不可判定"≠"无归因"，前者必须让调用方可区分）。现缺席即启动失败，运行期
 * {@code empty} 只剩唯一语义：该 documentId 确实不在 knowledge_document。</p>
 *
 * <p>回读故障（DataAccessException）仍不 catch——上抛走 TOOL_UPSTREAM_ERROR 通道。</p>
 */
public class KnowledgeDocumentAttributionReader implements DocumentAttributionPort {

    private final KnowledgeDocumentRepository repository;

    public KnowledgeDocumentAttributionReader(KnowledgeDocumentRepository repository) {
        if (repository == null) {
            throw new IllegalStateException("KnowledgeDocumentRepository 未装配：归因判定不可用（KP3 禁 fail-open）");
        }
        this.repository = repository;
    }

    @Override
    public Optional<DocumentAttribution> resolve(String documentId) {
        if (documentId == null || documentId.isBlank()) {
            return Optional.empty();
        }
        return repository.findByDocumentId(documentId)
                .map(doc -> new DocumentAttribution(doc.getTenantId(), doc.getDeptId(),
                        doc.getDeviceId()));
    }
}
