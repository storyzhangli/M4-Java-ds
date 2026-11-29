package com.zl.d46.tool.port;

import com.zl.d46.tool.port.DataUnavailableException;
import com.zl.d46.tool.port.model.SparePartQueryArgs;
import com.zl.d46.tool.port.model.SparePartView;

import java.util.List;

/**
 * 备件查询端口（UNAVAILABLE——备件无结构化数据面，F12/D4）。
 *
 * <p>本迭代实现恒抛 {@link DataUnavailableException}；D46 起规划作为
 * {@code search_fault_manual} 的 section 过滤子面复用手册语料（D4 裁决）。</p>
 */
public interface SparePartQueryPort {

    List<SparePartView> querySparePart(SparePartQueryArgs args);
}
