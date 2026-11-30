package com.zl.d47.tool;

import com.zl.d47.knowledge.document.KnowledgeDocument;
import com.zl.d47.knowledge.document.repository.KnowledgeDocumentRepository;
import com.zl.d47.tool.port.KnowledgeDocumentAttributionReader;
import com.zl.d47.tool.port.model.DocumentAttribution;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R02/D-47R2-07：生产 Reader 的映射与 fail-fast 契约（R01 遗留测试空白——
 * 生产 bean 此前仅由 fake 端口间接覆盖，本体映射逻辑 0 断言）。
 */
class KnowledgeToolAttributionReaderTest {

    @Test
    @DisplayName("RD1 knowledge_document 命中→三列逐字映射（不加工、不补造）")
    void mapsThreeColumns() {
        KnowledgeDocument doc = new KnowledgeDocument();
        doc.setTenantId("T-9");
        doc.setDeptId("D-9");
        doc.setDeviceId("dev:x:9");
        KnowledgeDocumentRepository repo = Mockito.mock(KnowledgeDocumentRepository.class);
        Mockito.when(repo.findByDocumentId("DOC-R")).thenReturn(Optional.of(doc));
        KnowledgeDocumentAttributionReader reader = new KnowledgeDocumentAttributionReader(repo);
        Optional<DocumentAttribution> hit = reader.resolve("DOC-R");
        assertTrue(hit.isPresent());
        assertEquals(new DocumentAttribution("T-9", "D-9", "dev:x:9"), hit.get());
    }

    @Test
    @DisplayName("RD2 表 miss/空参→empty（=公共语料唯一语义）；回读异常上抛（KP3 禁吞）")
    void emptyAndThrowContract() {
        KnowledgeDocumentRepository repo = Mockito.mock(KnowledgeDocumentRepository.class);
        Mockito.when(repo.findByDocumentId("DOC-GONE")).thenReturn(Optional.empty());
        Mockito.when(repo.findByDocumentId("DOC-DBERR"))
                .thenThrow(new IllegalStateException("DB unreachable"));
        KnowledgeDocumentAttributionReader reader = new KnowledgeDocumentAttributionReader(repo);
        assertTrue(reader.resolve("DOC-GONE").isEmpty());
        assertTrue(reader.resolve(null).isEmpty());
        assertTrue(reader.resolve("  ").isEmpty());
        assertThrows(IllegalStateException.class, () -> reader.resolve("DOC-DBERR"),
                "回读故障必须上抛，禁吞成 empty（fail-open 通道）");
    }

    @Test
    @DisplayName("RD3 构造 fail-fast：null 仓储直接拒绝（R02/D-47R2-01 修复锁定）")
    void constructorFailFast() {
        assertThrows(IllegalStateException.class,
                () -> new KnowledgeDocumentAttributionReader(null));
    }
}
