package com.zl.d45.tool.adapter;

import com.zl.d45.access.AccessGuard;
import com.zl.d45.knowledge.KnowledgeChunk;
import com.zl.d45.knowledge.KnowledgeRetrievalService;
import com.zl.d45.tool.port.FaultManualSearchPort;
import com.zl.d45.tool.port.model.ManualHitView;
import com.zl.d45.tool.port.model.ManualSearchArgs;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.List;

/**
 * 手册检索适配器——本迭代唯一 REAL 数据面（F11/F12）。
 *
 * <p>检索算法零自造：委托 {@code KnowledgeRetrievalService.search(String)} 词面轨
 * （classpath 语料，零远程零外呼）。命中过滤委托 {@code AccessGuard
 * .requireDocumentVisible}（H5 零第二套逻辑）：词面轨静态语料归因三列恒 null＝
 * 公共教学语料显式放行（评审 Q3/D10），带归因命中越权即滤（T-P05 LEAK=0）。</p>
 *
 * <p>@Tool 标注仅生成模型侧 inputSchema（与手写 schema.json 一致性由
 * ToolSchemaContractTest 双向守门，G-3/KP10）；执行链走 ToolInvokeService，
 * 不经 ChatClient（D6）。</p>
 */
public class KnowledgeManualSearchAdapter implements FaultManualSearchPort {

    private final ObjectProvider<KnowledgeRetrievalService> retrievalProvider;
    private final ObjectProvider<AccessGuard> guardProvider;

    public KnowledgeManualSearchAdapter(ObjectProvider<KnowledgeRetrievalService> retrievalProvider,
                                        ObjectProvider<AccessGuard> guardProvider) {
        this.retrievalProvider = retrievalProvider;
        this.guardProvider = guardProvider;
    }

    @Override
    public List<ManualHitView> searchManual(ManualSearchArgs args) {
        KnowledgeRetrievalService service = retrievalProvider.getIfAvailable();
        if (service == null) {
            // 词面轨 @Service 缺席=装配异常（不是数据面缺失），显式上报
            throw new IllegalStateException("KnowledgeRetrievalService 未装配");
        }
        AccessGuard guard = guardProvider.getIfAvailable();
        List<ManualHitView> out = new ArrayList<>();
        int rank = 0;
        for (KnowledgeChunk chunk : service.search(args.query())) {
            if (args.documentId() != null && !args.documentId().equals(chunk.documentId())) {
                continue;
            }
            if (args.section() != null
                    && (chunk.section() == null || !chunk.section().contains(args.section()))) {
                continue;
            }
            // 归因三列 null=公共语料（D10 显式裁决）；非 null 必过 requireDocumentVisible
            if (guard != null && hasAttribution(chunk)) {
                try {
                    guard.requireDocumentVisible(attributionTenant(chunk), null, null);
                } catch (RuntimeException filtered) {
                    continue;
                }
            }
            rank++;
            out.add(new ManualHitView(chunk.documentId(), chunk.documentVersion(), chunk.chunkId(),
                    chunk.title(), chunk.section(), chunk.page(), chunk.excerpt(), chunk.url(),
                    null, null, null, rank));
            if (args.topK() != null && out.size() >= args.topK()) {
                break;
            }
        }
        return List.copyOf(out);
    }

    /** @Tool 平铺参数（显式 name=，不依赖编译 -parameters 旗标）。 */
    @Tool(name = "search_fault_manual",
            description = "检索设备故障维护手册知识库，返回按词面相关度排序的手册片段（章节/页码/摘要/引用）。何时用：回答设备故障排查、维护规程、告警含义等需要引用手册原文的问题。何时不该用：查询设备实时状态、工单进度或备件库存时（请用对应工具）。")
    public List<ManualHitView> searchManualTool(
            @ToolParam(description = "检索问题或关键词，2-200 字符，禁止控制字符。") String query,
            @ToolParam(required = false, description = "可选：限定手册文档编号（如 DOC-CNC-COOLING-001）。") String documentId,
            @ToolParam(required = false, description = "可选：限定章节关键字（中英文、数字、空格与 . _ -），最长 64。") String section,
            @ToolParam(required = false, description = "返回条数 1-20，默认 5；越界拒绝而非截断。") Integer topK) {
        return searchManual(new ManualSearchArgs(query, documentId, section, topK));
    }

    private static boolean hasAttribution(KnowledgeChunk chunk) {
        // 静态词面轨视图无归因字段——保留判定钩子（DB/向量轨接入点，D46 N1/N6）
        return chunk != null && false;
    }

    private static String attributionTenant(KnowledgeChunk chunk) {
        return null;
    }
}
