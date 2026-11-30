package com.zl.d47.tool;

import com.zl.d47.knowledge.KnowledgeChunk;
import com.zl.d47.rag.config.RagProperties;
import com.zl.d47.tool.adapter.KnowledgeManualSearchAdapter;
import com.zl.d47.tool.port.model.ManualHitView;
import com.zl.d47.tool.port.model.ManualSearchArgs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.zl.d47.tool.ToolTestKit.providerOf;
import static com.zl.d47.tool.ToolTestKit.ragWithExcerpt;

/**
 * D-04 引用裁剪（KP4）：>200 字夹具实证（F07：语料自带 excerpt 仅 59-79 字，
 * 不造超长夹具则裁剪分支恒假——本类即"证真"夹具）。
 */
class KnowledgeToolExcerptLimitTest {

    /** 320 字超长片段，第 200/201 索引落代理对（surrogate pair）内部，测回退纪律。 */
    private static final String LONG_WITH_PAIR;

    static {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 199; i++) {
            sb.append('冷');
        }
        sb.append('⚠'); // 代理对：占据 idx 199-200，截断点 200 落半对内部
        while (sb.length() < 320) {
            sb.append('却');
        }
        LONG_WITH_PAIR = sb.toString();
    }

    private KnowledgeManualSearchAdapter adapter(RagProperties rag) {
        KnowledgeChunk big = new KnowledgeChunk("DOC-LONG", "v1", "DOC-LONG-C01", "超长手册",
                "MANUAL", "第9章", 9, null, null, LONG_WITH_PAIR, null, "");
        return new KnowledgeManualSearchAdapter(
                providerOf(ToolTestKit.retrievalReturning(List.of(big))),
                providerOf(ToolTestKit.permissiveGuard()),
                ToolTestKit.publicOnlyPort(), providerOf(rag));
    }

    @Test
    @DisplayName("EX1 默认 200 上限：长度≤201、以…结尾、无孤立半代理对（Character 级核验）")
    void defaultLimitPairSafe() {
        ManualHitView hit = adapter(null).searchManual(new ManualSearchArgs("冷却", null, null, null))
                .get(0);
        assertTrue(hit.excerpt().length() <= 201, "长度=" + hit.excerpt().length());
        assertTrue(hit.excerpt().endsWith("…"), "截断标记");
        assertTrue(hit.excerpt().length() < LONG_WITH_PAIR.length(), "必须真裁剪（证伪恒短夹具）");
        for (int i = 0; i < hit.excerpt().length(); i++) {
            char ch = hit.excerpt().charAt(i);
            if (Character.isHighSurrogate(ch)) {
                assertTrue(i + 1 < hit.excerpt().length()
                        && Character.isLowSurrogate(hit.excerpt().charAt(i + 1)),
                        "孤立高代理@i=" + i);
                i++;
            } else if (Character.isLowSurrogate(ch)) {
                throw new AssertionError("孤立低代理@i=" + i);
            }
        }
    }

    @Test
    @DisplayName("EX2 短片段原样（无裁剪无省略号，F07 语料真实长度区间）")
    void shortPassThrough() {
        KnowledgeChunk small = ToolTestKit.chunk("DOC-S", "DOC-S-C01", "短", "第1章", 1,
                "阻值跳变时判定温度传感器老化。");
        KnowledgeManualSearchAdapter a = new KnowledgeManualSearchAdapter(
                providerOf(ToolTestKit.retrievalReturning(List.of(small))),
                providerOf(ToolTestKit.permissiveGuard()),
                ToolTestKit.publicOnlyPort(), providerOf(null));
        ManualHitView hit = a.searchManual(new ManualSearchArgs("阻值", null, null, null)).get(0);
        assertEquals("阻值跳变时判定温度传感器老化。", hit.excerpt());
        assertFalse(hit.excerpt().endsWith("…"));
    }

    @Test
    @DisplayName("EX3 配置生效：excerpt-max-chars=40→≤41 且以…结尾（RagProperties 权威非硬编码）")
    void configuredLimitHonored() {
        ManualHitView hit = adapter(ragWithExcerpt(40))
                .searchManual(new ManualSearchArgs("冷却", null, null, null)).get(0);
        assertEquals(41, hit.excerpt().length(), "40+…");
        assertTrue(hit.excerpt().endsWith("…"));
        // 40 截点落纯'冷'区间（代理对在 idx199-200），原样截取 40+…
        assertTrue(hit.excerpt().startsWith("冷"));
    }
}
