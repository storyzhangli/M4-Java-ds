package com.zl.d47.tool;

import com.zl.d47.access.AccessGuard;
import com.zl.d47.access.AccessPolicyService;
import com.zl.d47.access.AccessPolicyService.PermissionScope;
import com.zl.d47.access.AuthContext;
import com.zl.d47.knowledge.KnowledgeChunk;
import com.zl.d47.knowledge.KnowledgeRetrievalService;
import com.zl.d47.rag.config.RagProperties;
import com.zl.d47.tool.port.DocumentAttributionPort;
import com.zl.d47.tool.port.model.DocumentAttribution;
import org.springframework.beans.factory.ObjectProvider;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * D47 工具轨测试工装（纯 JVM 直构，禁 @SpringBootTest 全量上下文——D46 教训：
 * tool profile 全 false × 条件装配缺席需 5 枚 @MockitoBean，成本高于收益）。
 */
public final class ToolTestKit {

    private ToolTestKit() {
    }

    /** ObjectProvider 替身：固定返回给定实例（可为 null=缺席分支）。 */
    @SuppressWarnings("unchecked")
    public static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = Mockito.mock(ObjectProvider.class);
        Mockito.when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }

    /** 检索服务替身：固定返回给定命中列表。 */
    public static KnowledgeRetrievalService retrievalReturning(List<KnowledgeChunk> chunks) {
        KnowledgeRetrievalService service = Mockito.mock(KnowledgeRetrievalService.class);
        Mockito.when(service.search(Mockito.anyString())).thenReturn(chunks);
        return service;
    }

    /** 归因端口替身：Map 命中即有归因，否则公共语料。 */
    public static DocumentAttributionPort portOf(Map<String, DocumentAttribution> table) {
        return documentId -> Optional.ofNullable(table.get(documentId));
    }

    /** 全公共语料端口（无归因）。 */
    public static DocumentAttributionPort publicOnlyPort() {
        return documentId -> Optional.empty();
    }

    /** 放行 guard（scope=ALL，不抛）。 */
    public static AccessGuard permissiveGuard() {
        AccessPolicyService policy = new AccessPolicyService() {
            @Override
            public PermissionScope scopeFor(AuthContext context) {
                return new PermissionScope(context.tenantId(), Set.of("ALL"), Set.of("ALL"),
                        context.isAdmin());
            }
        };
        return Mockito.spy(new AccessGuard(policy));
    }    /** 越权 guard：对 tenant=T-X 抛既有 AUTH_FORBIDDEN 同型异常。 */
    public static AccessGuard denyingGuard() {
        AccessGuard guard = Mockito.mock(AccessGuard.class);
        Mockito.doThrow(new RuntimeException("无权访问该文档"))
                .when(guard).requireDocumentVisible(Mockito.eq("T-X"), Mockito.any(), Mockito.any());
        return guard;
    }

    public static RagProperties ragWithExcerpt(int maxChars) {
        RagProperties rag = new RagProperties();
        rag.getCitation().setExcerptMaxChars(maxChars);
        return rag;
    }

    /** 12 字段全参 chunk（无归因列，F07 事实）。 */
    public static KnowledgeChunk chunk(String docId, String chunkId, String title, String section,
                                       Integer page, String excerpt) {
        return new KnowledgeChunk(docId, null, chunkId, title, "MANUAL", section, page,
                null, null, excerpt, null, "");
    }

    public static AuthContext auth(String userId, String tenantId) {
        return new AuthContext(userId, tenantId, "D-1", Set.of("ALL"), AuthContext.ROLE_USER);
    }
}
