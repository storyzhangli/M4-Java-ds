package com.zl.d47.tool.adapter;

import com.zl.d47.access.AccessGuard;
import com.zl.d47.knowledge.KnowledgeChunk;
import com.zl.d47.knowledge.KnowledgeRetrievalService;
import com.zl.d47.rag.config.RagProperties;
import com.zl.d47.rag.support.CitationText;
import com.zl.d47.tool.port.DocumentAttributionPort;
import com.zl.d47.tool.port.FaultManualSearchPort;
import com.zl.d47.tool.port.model.DocumentAttribution;
import com.zl.d47.tool.port.model.ManualHitView;
import com.zl.d47.tool.port.model.ManualSearchArgs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 手册检索适配器——本迭代唯一 REAL 数据面（F11/F12）。
 *
 * <p><b>D47/D-05 决定性修复（F03 死分支复活）</b>：旧实现 {@code hasAttribution()}
 * 恒 false，catalog 声称的"逐命中 requireDocumentVisible"从未执行。现接入
 * {@link DocumentAttributionPort}（生产实现委托既有 knowledge_document 三列，
 * 零 DDL）：有归因命中必过 {@code AccessGuard.requireDocumentVisible}
 * （KP1 判定权威唯一，H2 零第二套比较）；越权仅丢弃该命中（保持部分可见语义），
 * 归因不可得＝公共教学语料显式放行（D10 沿用）并以日志面区分（§7.5）。</p>
 *
 * <p>引用片段（KP4/D-04）：{@code excerpt} 统一经 {@link CitationText#excerpt}
 * 截取（代理对安全，上限 {@code app.rag.citation.excerpt-max-chars} 默认 200），
 * 禁自造 substring。guard 缺席 fail-closed：有归因命中丢弃（service 层 G3 已先
 * DENIED_CONTEXT，本分支仅护 @Tool 直调面）。</p>
 */
public class KnowledgeManualSearchAdapter implements FaultManualSearchPort {

    private static final Logger LOG = LoggerFactory.getLogger(KnowledgeManualSearchAdapter.class);

    private final ObjectProvider<KnowledgeRetrievalService> retrievalProvider;
    private final ObjectProvider<AccessGuard> guardProvider;
    private final DocumentAttributionPort attributionPort;
    private final ObjectProvider<RagProperties> ragPropertiesProvider;

    public KnowledgeManualSearchAdapter(ObjectProvider<KnowledgeRetrievalService> retrievalProvider,
                                        ObjectProvider<AccessGuard> guardProvider,
                                        DocumentAttributionPort attributionPort,
                                        ObjectProvider<RagProperties> ragPropertiesProvider) {
        this.retrievalProvider = retrievalProvider;
        this.guardProvider = guardProvider;
        this.attributionPort = attributionPort;
        this.ragPropertiesProvider = ragPropertiesProvider;
    }

    @Override
    public List<ManualHitView> searchManual(ManualSearchArgs args) {
        KnowledgeRetrievalService service = retrievalProvider.getIfAvailable();
        if (service == null) {
            // 词面轨 @Service 缺席=装配异常（不是数据面缺失），显式上报
            throw new IllegalStateException("KnowledgeRetrievalService 未装配");
        }
        AccessGuard guard = guardProvider.getIfAvailable();
        int excerptMax = resolveExcerptMaxChars();
        List<ManualHitView> out = new ArrayList<>();
        int rank = 0;
        int hits = 0;      // documentId/section 过滤后的原始命中数
        int dropped = 0;   // 越权丢弃数
        boolean attributedSeen = false;
        boolean publicSeen = false;
        for (KnowledgeChunk chunk : service.search(args.query())) {
            if (args.documentId() != null && !args.documentId().equals(chunk.documentId())) {
                continue;
            }
            if (args.section() != null
                    && (chunk.section() == null || !chunk.section().contains(args.section()))) {
                continue;
            }
            hits++;
            Optional<DocumentAttribution> attribution = attributionPort.resolve(chunk.documentId());
            if (attribution.isPresent()) {
                attributedSeen = true;
                if (guard == null) {
                    dropped++; // fail-closed：归因命中无判定权威可用，丢弃（KP1）
                    continue;
                }
                try {
                    guard.requireDocumentVisible(attribution.get().tenantId(),
                            attribution.get().deptId(), attribution.get().deviceId());
                } catch (RuntimeException filtered) {
                    dropped++; // 仅丢弃该命中，整体结果保持"部分可见"语义（D-05）
                    continue;
                }
            } else {
                publicSeen = true; // 公共教学语料显式放行（D10 沿用）
            }
            rank++;
            out.add(new ManualHitView(chunk.documentId(), chunk.documentVersion(), chunk.chunkId(),
                    chunk.title(), chunk.section(), chunk.page(),
                    CitationText.excerpt(chunk.excerpt(), excerptMax), chunk.url(),
                    attribution.map(DocumentAttribution::tenantId).orElse(null),
                    attribution.map(DocumentAttribution::deptId).orElse(null),
                    attribution.map(DocumentAttribution::deviceId).orElse(null), rank));
            if (args.topK() != null && out.size() >= args.topK()) {
                break;
            }
        }
        // §7.5 可观测单行：只打计数与 query 哈希前 8 位，禁打原文（防 PII/注入内容入日志）
        LOG.info("tool=search_fault_manual hits={} dropped={} visible={} attributionSource={} q#{}",
                hits, dropped, out.size(), attributionSource(attributedSeen, publicSeen, hits),
                sha8(args.query()));
        return List.copyOf(out);
    }

    /** 裁剪上限权威：RagProperties 在场取其配置值，缺席回退 CitationText 默认（D-04）。 */
    private int resolveExcerptMaxChars() {
        RagProperties rag = ragPropertiesProvider.getIfAvailable();
        return rag == null || rag.getCitation() == null
                ? CitationText.DEFAULT_EXCERPT_MAX_CHARS
                : rag.getCitation().getExcerptMaxChars();
    }

    private static String attributionSource(boolean attributed, boolean unattributed, int hits) {
        if (hits == 0) {
            return "NONE";
        }
        if (attributed && unattributed) {
            return "MIXED";
        }
        return attributed ? "ATTRIBUTED" : "PUBLIC_UNATTRIBUTED";
    }

    private static String sha8(String query) {
        if (query == null) {
            return "00000000";
        }
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(query.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                sb.append(String.format("%02x", d[i]));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return "ffffffff";
        }
    }

    /** @Tool 平铺参数（描述与 catalog/schema 三处逐字一致，O-R2-3 闭合）。 */
    @Tool(name = "search_fault_manual",
            description = "检索设备故障维护手册知识库，返回按词面相关度排序的手册片段（章节/页码/摘要/引用）。何时用：回答设备故障排查、维护规程、告警含义等需要引用手册原文的问题。何时不该用：查询设备实时状态、工单进度或备件库存时（请用对应工具）。")
    public List<ManualHitView> searchManualTool(
            @ToolParam(description = "检索问题或关键词，2-200 字符，禁止控制字符。") String query,
            @ToolParam(required = false, description = "可选：限定手册文档编号（如 DOC-CNC-COOLING-001）。") String documentId,
            @ToolParam(required = false, description = "可选：限定章节关键字（中英文、数字、空格与 . _ -），最长 64。") String section,
            @ToolParam(required = false, description = "返回条数 1-5，默认 5；越界拒绝而非截断。") Integer topK) {
        return searchManual(new ManualSearchArgs(query, documentId, section, topK));
    }
}
