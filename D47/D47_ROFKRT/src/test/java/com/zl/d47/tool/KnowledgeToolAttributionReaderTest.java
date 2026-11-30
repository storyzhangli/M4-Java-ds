package com.zl.d47.tool;

import com.zl.d47.knowledge.document.KnowledgeDocument;
import com.zl.d47.knowledge.document.repository.KnowledgeDocumentRepository;
import com.zl.d47.knowledge.document.KnowledgeDocumentStatus;
import com.zl.d47.tool.port.KnowledgeDocumentAttributionReader;
import com.zl.d47.tool.port.model.AttributionStatus;
import com.zl.d47.tool.port.model.DocumentAttribution;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 生产 Reader 的三态映射与 fail-fast 契约（R02/D-47R2-07 建立；整改三升级）。
 *
 * <p>v4 语义：resolve 恒非空；表 miss/登记失效→UNKNOWN（不再 empty=公共）；
 * 有效+三列 NULL→PUBLIC（登记行=明确数据依据）；有效+有主→ATTRIBUTED。</p>
 */
class KnowledgeToolAttributionReaderTest {

    private static KnowledgeDocument doc(KnowledgeDocumentStatus status, String lifecycle,
                                         String tenant, String dept, String device, String version) {
        KnowledgeDocument d = new KnowledgeDocument();
        d.setStatus(status);
        d.setLifecycleStatus(lifecycle);
        d.setTenantId(tenant);
        d.setDeptId(dept);
        d.setDeviceId(device);
        d.setVersion(version);
        return d;
    }

    private static KnowledgeDocumentAttributionReader readerWith(String id, KnowledgeDocument d) {
        KnowledgeDocumentRepository repo = Mockito.mock(KnowledgeDocumentRepository.class);
        Mockito.when(repo.findByDocumentId(id)).thenReturn(Optional.ofNullable(d));
        return new KnowledgeDocumentAttributionReader(repo);
    }

    @Test
    @DisplayName("RD1 有效登记+有主→ATTRIBUTED，三列+version 逐字映射（不加工不补造）")
    void mapsAttributed() {
        KnowledgeDocumentAttributionReader r = readerWith("DOC-R",
                doc(KnowledgeDocumentStatus.COMPLETED, "ACTIVE", "T-9", "D-9", "dev:x:9", "3"));
        DocumentAttribution hit = r.resolve("DOC-R");
        assertEquals(AttributionStatus.ATTRIBUTED, hit.status());
        assertEquals("DOC-R", hit.documentId());
        assertEquals(new DocumentAttribution(AttributionStatus.ATTRIBUTED, "DOC-R",
                "T-9", "D-9", "dev:x:9", "3"), hit);
    }

    @Test
    @DisplayName("RD2 有效登记+三列全 NULL→PUBLIC（DB 实测语料 3 篇即此形态，version 透传）")
    void ownerlessIsPublic() {
        DocumentAttribution hit = readerWith("DOC-P",
                doc(KnowledgeDocumentStatus.COMPLETED, "ACTIVE", null, null, null, "1"))
                .resolve("DOC-P");
        assertEquals(AttributionStatus.PUBLIC, hit.status());
        assertEquals("1", hit.documentVersion());
        assertEquals(null, hit.tenantId());
    }

    @Test
    @DisplayName("RD3 表 miss/空参→UNKNOWN（整改三核心：没登记≠公共）；回读异常上抛（KP3）")
    void unknownAndThrowContract() {
        KnowledgeDocumentRepository repo = Mockito.mock(KnowledgeDocumentRepository.class);
        Mockito.when(repo.findByDocumentId("DOC-GONE")).thenReturn(Optional.empty());
        Mockito.when(repo.findByDocumentId("DOC-DBERR"))
                .thenThrow(new IllegalStateException("DB unreachable"));
        KnowledgeDocumentAttributionReader r = new KnowledgeDocumentAttributionReader(repo);
        assertEquals(AttributionStatus.UNKNOWN, r.resolve("DOC-GONE").status());
        assertEquals(AttributionStatus.UNKNOWN, r.resolve(null).status());
        assertEquals(AttributionStatus.UNKNOWN, r.resolve("  ").status());
        assertThrows(IllegalStateException.class, () -> r.resolve("DOC-DBERR"),
                "回读故障必须上抛，禁吞成 UNKNOWN（ATTR-05：系统故障≠数据缺失）");
    }

    @Test
    @DisplayName("RD4 登记失效→UNKNOWN：status≠COMPLETED 或 lifecycle=DELETED（ATTR-06/07）")
    void revokedRegistrationIsUnknown() {
        assertEquals(AttributionStatus.UNKNOWN, readerWith("DOC-F",
                doc(KnowledgeDocumentStatus.FAILED, "ACTIVE", "T-1", null, null, "1"))
                .resolve("DOC-F").status(), "导入失败文档不得放行");
        assertEquals(AttributionStatus.UNKNOWN, readerWith("DOC-P2",
                doc(KnowledgeDocumentStatus.PENDING, "ACTIVE", null, null, null, "1"))
                .resolve("DOC-P2").status(), "未完成导入不得按公共放行");
        assertEquals(AttributionStatus.UNKNOWN, readerWith("DOC-D",
                doc(KnowledgeDocumentStatus.COMPLETED, "DELETED", "T-1", null, null, "2"))
                .resolve("DOC-D").status(), "已删文档残留 chunk 禁作有效来源（ATTR-06）");
    }

    @Test
    @DisplayName("RD5 构造 fail-fast：null 仓储直接拒绝（R02/D-47R2-01 修复锁定）")
    void constructorFailFast() {
        assertThrows(IllegalStateException.class,
                () -> new KnowledgeDocumentAttributionReader(null));
    }
}
