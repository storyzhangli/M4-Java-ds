package com.zl.d46.tool.adapter;

import com.zl.d46.tool.port.DataUnavailableException;
import com.zl.d46.tool.port.SparePartQueryPort;
import com.zl.d46.tool.port.model.SparePartQueryArgs;
import com.zl.d46.tool.port.model.SparePartView;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.List;

/**
 * 备件查询恒不可用适配器（F14 同构；D4 裁决：结构化备件库存未实现）。
 *
 * <p>语料内"备件"仅 2 处文本，无 sparePart 数据面（F12）——恒抛
 * {@link DataUnavailableException}。D46 起规划作为 search_fault_manual 的
 * section 过滤子面（catalog/契约已标注，禁静默省略）。</p>
 */
public class DisabledSparePartQueryAdapter implements SparePartQueryPort {

    @Override
    public List<SparePartView> querySparePart(SparePartQueryArgs args) {
        throw new DataUnavailableException(
                "备件数据面未建立：无语料级以外备件数据源，结构化库存未实现（F12/D4）");
    }

    @Tool(name = "query_spare_part",
            description = "查询设备备件信息。该数据面 UNAVAILABLE（语料层之外无备件字段与库存表），正常调用返回 TOOL_DATA_UNAVAILABLE。何时用：用户询问备件型号/库存（预期得到'数据面未建立'的诚实回答）。何时不该用：下单采购或修改备件台账（写面被结构性禁止）。")
    public List<SparePartView> querySparePartTool(
            @ToolParam(description = "设备型号（必填）。允许字母数字、空格、点、下划线、连字符，最长 64。") String deviceModel,
            @ToolParam(required = false, description = "可选备件关键字，1-64 字符。") String partKeyword) {
        return querySparePart(new SparePartQueryArgs(deviceModel, partKeyword));
    }
}
