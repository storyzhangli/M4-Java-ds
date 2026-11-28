package com.zl.d45.tool.port;

import com.zl.d45.tool.port.model.EquipmentQueryArgs;
import com.zl.d45.tool.port.model.EquipmentStatusView;

import java.util.List;

/**
 * 设备状态查询端口（SESSION_SCOPED，无台账主数据——F09/F10）。
 *
 * <p>实现只允许回显服务端会话内 {@code EquipmentFacts}；无事实返回空列表（EMPTY），
 * 数据面缺失抛 {@link DataUnavailableException}（禁编造，H4）。
 * 签名与 D45 任务书 §6.1 逐字一致。</p>
 */
public interface EquipmentQueryPort {

    List<EquipmentStatusView> lookupEquipmentStatus(EquipmentQueryArgs args);
}
