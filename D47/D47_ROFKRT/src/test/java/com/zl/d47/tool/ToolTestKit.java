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

    /**
     * 检索服务替身（整改一同步）：stub 双参重载并<b>真实应用 candidateFilter</b>——
     * 替身语义与生产一致（不可见候选不出现在返回列表），PF 断言才不降级为
     * "检索后过滤"的假绿；单参面保留（既有 HTTP 轨语义）。
     */
    public static KnowledgeRetrievalService retrievalReturning(List<KnowledgeChunk> chunks) {
        KnowledgeRetrievalService service = Mockito.mock(KnowledgeRetrievalService.class);
        Mockito.when(service.search(Mockito.anyString(), Mockito.any()))
                .thenAnswer(inv -> {
                    java.util.function.Predicate<KnowledgeChunk> f = inv.getArgument(1);
                    return chunks.stream().filter(f).toList();
                });
        Mockito.when(service.search(Mockito.anyString())).thenReturn(chunks);
        return service;
    }

    /**
     * 归因端口替身（整改三）：表命中按登记态返回；miss→<b>UNKNOWN</b>——
     * "没登记"不再等同"公共放行"（旧 portOf 的 Optional.empty 语义已废）。
     */
    public static DocumentAttributionPort portOf(Map<String, DocumentAttribution> table) {
        return documentId -> table.getOrDefault(documentId, DocumentAttribution.unknown(documentId));
    }

    /** 全公共端口（整改三：PUBLIC 必须显式登记，本替身模拟表内无主登记行）。 */
    public static DocumentAttributionPort publicOnlyPort() {
        return documentId -> DocumentAttribution.publicOf(documentId, null);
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
    }    /**
     * 越权 guard：抛<b>真实同型异常</b>（整改扫描发现——R01 版曾抛裸
     * RuntimeException"同型"自述失实，被当时的 catch(RuntimeException) 一把吞
     * 掩盖；整改四异常分类规范化后必须用 RetrievalException+AUTH_FORBIDDEN，
     * 否则按新纪律会被上抛为系统异常——假夹具暴露本身即整改四的正向证据）。
     */
    public static AccessGuard denyingGuard() {
        AccessGuard guard = Mockito.mock(AccessGuard.class);
        Mockito.doThrow(new com.zl.d47.knowledge.retrieval.RetrievalException(
                        com.zl.d47.common.ResultCode.PARAM_INVALID, "无权访问该文档", "AUTH_FORBIDDEN"))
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
