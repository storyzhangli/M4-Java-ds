package com.zl.d46.tool;

import com.zl.d46.access.AuthContext;
import com.zl.d46.access.AuthContextHolder;
import com.zl.d46.history.ChatHistoryService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G-2 真库闭环（D46 §8.2 步骤三，A4 最小变体门 D46_G2_RUN，默认 skip）。
 *
 * <p>写面纪律：仅向**既有** chat_session/chat_message 播种 d46t- 前缀夹具行，
 * @AfterAll 按前缀精确清除；零建表（H1）、零 principal 表（identity 由测试直接
 * AuthContextHolder.restore 注入，绕过 HTTP 凭据层——principal 表属 A4 完整版，
 * 本轮不触发）。profile=tool（D-07：pgvector/hybrid/rerank 全 false 避 O-07）。</p>
 */
@SpringBootTest
@ActiveProfiles("tool")
class DeviceG2RealDbTest {

    private static final String OWNER = "d46t-owner-g2";
    private static final String ALIEN = "d46t-owner-x";
    private static final String SID = "d46t-s01";
    private static final String SID_ALIEN = "d46t-s02";
    private static final String URL =
            "jdbc:mysql://127.0.0.1:3306/ai_db?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true";

    /** tool profile（pgvector=false）下条件缺席，仅为本测试上下文完整性 mock（H2：不改主码）。 */
    @MockitoBean
    com.zl.d46.knowledge.vectorindex.service.DocumentVectorIndexService indexService;

    @MockitoBean
    com.zl.d46.knowledge.vectorindex.service.VectorReconciliationService reconcileService;

    // 条件缺席族补全（静态扫描闭合：tool profile 下无条件 bean 的全部缺席依赖，共 5 枚）
    @MockitoBean
    com.zl.d46.hybrid.HybridSearchService hybridSearchService;

    @MockitoBean
    com.zl.d46.knowledge.retrieval.service.SimilarityRetrievalService similarityRetrievalService;

    @MockitoBean
    com.zl.d46.knowledge.table.TableRecordService tableRecordService;

    @Autowired
    ChatHistoryService history;

    @Autowired
    ToolInvokeService toolService;

    private static boolean gateOn() {
        return "true".equals(System.getProperty("D46_G2_RUN"));
    }

    private static Connection conn() throws Exception {
        String pw = System.getenv("MYSQL_PASSWORD");
        Assumptions.assumeTrue(pw != null && !pw.isBlank(), "MYSQL_PASSWORD 未注入，跳过真库轮");
        return DriverManager.getConnection(URL, "root", pw);
    }

    private static void seed() throws Exception {
        try (Connection c = conn(); Statement st = c.createStatement()) {
            st.executeUpdate("DELETE FROM chat_message WHERE session_id LIKE 'd46t-%'");
            st.executeUpdate("DELETE FROM chat_session WHERE session_id LIKE 'd46t-%'");
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO chat_session (session_id, owner_id, scene, title, template_id,"
                            + " template_version, status, created_at, updated_at, last_message_at)"
                            + " VALUES (?,?, 'EQUIPMENT',?, '',1,'ACTIVE',NOW(),NOW(),NOW())")) {
                ps.setString(1, SID);
                ps.setString(2, OWNER);
                ps.setString(3, "d46t 夹具会话");
                ps.executeUpdate();
                ps.setString(1, SID_ALIEN);
                ps.setString(2, ALIEN);
                ps.setString(3, "d46t 他人会话");
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO chat_message (session_id, owner_id, sequence_no, role, content,"
                            + " status, created_at, updated_at) VALUES (?,?,?,?,?,'COMPLETED',NOW(),NOW())")) {
                List<String> msgs = DeviceNotFoundTest.FACT_MESSAGES;
                for (int i = 0; i < msgs.size(); i++) {
                    ps.setString(1, SID);
                    ps.setString(2, OWNER);
                    ps.setInt(3, i + 1);
                    ps.setString(4, "user");
                    ps.setString(5, msgs.get(i));
                    ps.addBatch();
                }
                ps.setString(1, SID_ALIEN);
                ps.setString(2, ALIEN);
                ps.setInt(3, 1);
                ps.setString(4, "user");
                ps.setString(5, "产线位置: CNC-Z9，数控机床，冒烟起火，已断电");
                ps.addBatch();
                ps.executeBatch();
            }
        }
    }

    @AfterAll
    static void purge() throws Exception {
        if (!gateOn()) {
            return;
        }
        try (Connection c = conn(); Statement st = c.createStatement()) {
            st.executeUpdate("DELETE FROM chat_message WHERE session_id LIKE 'd46t-%'");
            st.executeUpdate("DELETE FROM chat_session WHERE session_id LIKE 'd46t-%'");
        }
    }

    @Test
    @DisplayName("G2-1 真库聚合链路：生产装配 bean → 会话历史重算 → OK+1 条可溯源视图")
    void realDbDataFlowReturnsOk() throws Exception {
        Assumptions.assumeTrue(gateOn(), "D46_G2_RUN!=true：真库轮跳过（A4 最小变体门，D-08）");
        seed();
        AuthContextHolder.restore(new AuthContext(OWNER, "T-G2", "D-1",
                Set.of("CNC-A01"), AuthContext.ROLE_USER));
        try {
            var r = toolService.invoke(new ToolInvocationRequest("get_device_status", null,
                    java.util.Map.of("deviceId", "CNC-A01"), false));
            assertEquals(ToolStatus.OK, r.status(), "真库链路必须真出数据（G-2），实际=" + r.reasonCode());
            assertEquals(1, r.totalCount());
            var v = (com.zl.d46.tool.port.model.EquipmentStatusView) r.items().get(0);
            assertEquals("CNC-A01", v.deviceId());
            assertEquals("MG-38A141", v.deviceModel());
            assertEquals("E-501", v.faultCode());
            assertNotNull(r.auditEntry());
        } finally {
            AuthContextHolder.clear();
        }
    }

    @Test
    @DisplayName("G2-2 真库 owner 轴：requireOwnedSession 对他人会话与不存在会话抛同一异常（KP3）")
    void requireOwnedSessionSameShapeOnRealDb() throws Exception {
        Assumptions.assumeTrue(gateOn(), "D46_G2_RUN!=true：跳过");
        seed();
        var alien = assertThrows(IllegalArgumentException.class,
                () -> history.requireOwnedSession(OWNER, SID_ALIEN));
        var missing = assertThrows(IllegalArgumentException.class,
                () -> history.requireOwnedSession(OWNER, "d46t-none"));
        assertEquals(alien.getMessage(), missing.getMessage(), "同型消息：不泄露存在性（KP3 真库实证）");
    }

    @Test
    @DisplayName("G2-3 真库合法空：无任何会话的 owner → EMPTY（区别于 UNSUPPORTED，KP4）")
    void ownerWithoutSessionStaysEmpty() throws Exception {
        Assumptions.assumeTrue(gateOn(), "D46_G2_RUN!=true：跳过");
        seed();
        AuthContextHolder.restore(new AuthContext("d46t-owner-none", "T-G2", "D-1",
                Set.of("CNC-A01"), AuthContext.ROLE_USER));
        try {
            var r = toolService.invoke(new ToolInvocationRequest("get_device_status", null,
                    java.util.Map.of("deviceId", "CNC-A01"), false));
            assertEquals(ToolStatus.EMPTY, r.status());
            assertEquals(ToolReasonCode.TOOL_EMPTY, r.reasonCode());
        } finally {
            AuthContextHolder.clear();
        }
    }
}
