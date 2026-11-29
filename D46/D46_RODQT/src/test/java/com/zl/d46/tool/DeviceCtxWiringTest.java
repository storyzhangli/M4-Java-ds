package com.zl.d46.tool;

import com.zl.d46.access.AuthContextHolder;
import com.zl.d46.equipment.EquipmentInformationExtractor;
import com.zl.d46.knowledge.retrieval.RetrievalException;
import com.zl.d46.tool.adapter.SessionDerivedEquipmentAdapter;
import com.zl.d46.tool.config.ToolAssemblyConfiguration;
import com.zl.d46.tool.port.EquipmentQueryPort;
import com.zl.d46.tool.port.SessionEquipmentFactReader;
import com.zl.d46.tool.port.model.EquipmentFactSource;
import com.zl.d46.tool.port.model.EquipmentStatusView;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * D46-R02：ctx 接线通路证明（缺陷 R2-D1 修复验收件，纯 JVM，零 Spring/零库）。
 *
 * <p>观测目标唯一——ToolCallContext 从 executor 双参面直达端口并优先于 ThreadLocal：
 * t1 无 ThreadLocal 身份时双参面仍按 ctx 出数（接线有效）；
 * t2 单参面同条件抛 AUTH_CONTEXT_MISSING（对照组，排除偶然）；
 * t3 ctx=null 防御同码 fail-closed。</p>
 */
class DeviceCtxWiringTest {

    /** 记录端口实际收到的 actorUserId。 */
    private final AtomicReference<String> seenActor = new AtomicReference<>();

    private EquipmentQueryPort portUnderTest() {
        SessionEquipmentFactReader reader = (actorUserId, sessionId) -> {
            seenActor.set(actorUserId);
            return new EquipmentFactSource("s-ctx", actorUserId,
                    List.of("产线位置: CNC-A01，型号: MG-38A141，数控机床",
                            "今天启动后出现故障码 E-501，反复报警，温度高，已停机"));
        };
        return new SessionDerivedEquipmentAdapter(reader, new EquipmentInformationExtractor());
    }

    private static Map<String, Object> deviceIdArgs() {
        return Map.of("deviceId", "CNC-A01");
    }

    @Test
    void twoArgExecutorReachesPortViaCtxWithoutThreadLocal() throws Exception {
        AuthContextHolder.clear(); // 关键前置：ThreadLocal 无身份
        seenActor.set(null);
        ToolInvokeService.ToolPortExecutor exec =
                ToolAssemblyConfiguration.equipmentExecutor(portUnderTest());
        ToolCallContext ctx = new ToolCallContext("trace-1", "user-ctx", "tenant-1",
                "USER", null, "req-1", Instant.now());

        List<?> out = exec.execute(deviceIdArgs(), ctx);

        assertEquals(1, out.size(), "双参面必须按 ctx 身份真实出数");
        assertEquals("user-ctx", seenActor.get(), "端口收到的身份必须来自 ctx 而非 ThreadLocal");
        assertEquals("CNC-A01", ((EquipmentStatusView) out.get(0)).deviceId());
    }

    @Test
    void oneArgExecutorWithoutThreadLocalFailsClosed() {
        AuthContextHolder.clear();
        ToolInvokeService.ToolPortExecutor exec =
                ToolAssemblyConfiguration.equipmentExecutor(portUnderTest());

        RetrievalException ex = assertThrows(RetrievalException.class,
                () -> exec.execute(deviceIdArgs()));
        assertEquals("AUTH_CONTEXT_MISSING", ex.getErrorCode());
    }

    @Test
    void nullCtxFailsClosedOnTwoArgPath() {
        ToolInvokeService.ToolPortExecutor exec =
                ToolAssemblyConfiguration.equipmentExecutor(portUnderTest());

        RetrievalException ex = assertThrows(RetrievalException.class,
                () -> exec.execute(deviceIdArgs(), null));
        assertEquals("AUTH_CONTEXT_MISSING", ex.getErrorCode());
    }
}
