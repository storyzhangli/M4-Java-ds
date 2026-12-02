package com.zl.d49.tool;

import com.zl.d49.access.AccessGuard;
import com.zl.d49.tool.port.model.SparePartView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-P22 权限拒绝五点（D-04/D-14，落点=requireDocumentVisible 三键）。
 *
 * <p>①无身份→DENIED_CONTEXT 且端口零调用；②归因越权行→行级丢弃（档①全拒=
 * EMPTY，与"行不存在"同型——存在性零泄露，KP4）；③部分可见：有权行排在后
 * 仍出现（谓词前移反证臂：拒绝行不挤占有权行输出位）；④归因 UNKNOWN→
 * fail-closed 丢弃（没登记≠公共）；⑤非 AUTH_FORBIDDEN 故障上抛→
 * UPSTREAM_ERROR（禁伪装成 DENIED/EMPTY，PF-08 同型）。</p>
 *
 * <p>本类同时锁"service 零权限码改动、不加 requireAdmin"：spare 两工具均不
 * 走 query_ticket 的 DENIED_ROLE 分支（denied 恒 SCOPE 或行级 EMPTY）。</p>
 */
class SparePermissionDenialTest {

    @TempDir
    Path tmp;

    @AfterEach
    void tearDown() {
        SpareTestKit.signOut();
    }

    @Test
    @DisplayName("①无服务端身份：DENIED/TOOL_DENIED_CONTEXT，两端口调用均=0")
    void missingIdentityIsDeniedBeforeAnyPortCall() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().rows.add(SpareTestKit.publicRow(1, "two-fix-x", 3L));
        // 故意不 signInAs——ThreadLocal 空

        ToolExecutionResult q = h.query(Map.of("partKeyword", "轴承"));
        ToolExecutionResult s = h.stock("TBL-1#1");

        assertThat(q.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(q.reasonCode()).isEqualTo(ToolReasonCode.TOOL_DENIED_CONTEXT);
        assertThat(s.status()).isEqualTo(ToolStatus.DENIED);
        assertThat(h.queryCalls().get()).isZero();
        assertThat(h.stockCalls().get()).isZero(); // G3 前置于端口（数据零触达）
    }

    @Test
    @DisplayName("②归因越权=EMPTY 且与行不存在响应同型（存在性零泄露）")
    void deniedAttributionIsomorphicWithMissingRow() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        // 行带锚 DOC-ATTR-DENIED，归因到他人部门/设备
        h.jdbc().rows.add(SpareTestKit.stockRow(7, "two-fix-dv", "导轨滑块", "CNC-850",
                2L, "副", LocalDateTime.now().minusDays(1),
                SpareTestKit.DOC_DENIED + "#T1#1", SpareTestKit.TENANT,
                SpareTestKit.DEPT_DENIED, SpareTestKit.DEVICE_DENIED));
        h.attribution().byDoc.put(SpareTestKit.DOC_DENIED,
                SpareTestKit.attributed(SpareTestKit.DOC_DENIED,
                        SpareTestKit.DEPT_DENIED, SpareTestKit.DEVICE_DENIED));
        SpareTestKit.signInAs("u1");

        ToolExecutionResult denied = h.stock("TBL-7#1");   // 有行但无权
        ToolExecutionResult absent = h.stock("TBL-99#1");  // 表在行无

        assertThat(denied.status()).isEqualTo(ToolStatus.EMPTY);
        assertThat(denied.status()).isEqualTo(absent.status());
        assertThat(denied.reasonCode()).isEqualTo(absent.reasonCode()); // 同型不可分
        assertThat(denied.items()).isEqualTo(absent.items());
        assertThat(String.valueOf(denied.items())).doesNotContain("two-fix-dv"); // 泄漏=红
    }

    @Test
    @DisplayName("③谓词前移反证：5 条无权排前+1 条有权在后 → 有权行仍返回")
    void visibleRowsSurviveDeniedRowsRankedFirst() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        for (long id = 1; id <= 5; id++) {
            h.jdbc().rows.add(SpareTestKit.stockRow(id, "two-fix-h" + id, "隐藏件",
                    "CNC-850", 9L, "个", LocalDateTime.now().minusDays(1),
                    SpareTestKit.DOC_DENIED + "#T1#" + id, SpareTestKit.TENANT,
                    SpareTestKit.DEPT_DENIED, SpareTestKit.DEVICE_DENIED));
        }
        h.jdbc().rows.add(SpareTestKit.stockRow(6, "two-fix-vis", "可见件", "CNC-850",
                4L, "个", LocalDateTime.now().minusDays(1),
                "DOC-OK#T2#1", SpareTestKit.TENANT, SpareTestKit.DEPT, SpareTestKit.DEVICE));
        h.attribution().byDoc.put(SpareTestKit.DOC_DENIED,
                SpareTestKit.attributed(SpareTestKit.DOC_DENIED,
                        SpareTestKit.DEPT_DENIED, SpareTestKit.DEVICE_DENIED));
        h.attribution().byDoc.put("DOC-OK",
                SpareTestKit.attributed("DOC-OK", SpareTestKit.DEPT, SpareTestKit.DEVICE));
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.query(Map.of("deviceModel", "CNC-850")); // fetch 全 6 行

        assertThat(r.status()).isEqualTo(ToolStatus.OK);
        assertThat(r.items()).hasSize(1); // 若过滤被截断挤占（后置于截断）此处=0，红
        SparePartView v = (SparePartView) r.items().get(0);
        assertThat(v.partCode()).isEqualTo("two-fix-vis");
    }

    @Test
    @DisplayName("④归因未登记（UNKNOWN）：fail-closed 丢弃，禁当公共；resolve 至少 1 次")
    void unknownAttributionFailsClosed() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().rows.add(SpareTestKit.stockRow(8, "two-fix-un", "未登记件", "CNC-850",
                3L, "个", LocalDateTime.now().minusDays(1),
                SpareTestKit.DOC_UNKNOWN + "#T1#1", SpareTestKit.TENANT,
                SpareTestKit.DEPT, SpareTestKit.DEVICE)); // 行三键自证不可信，锚未登记
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.stock("TBL-8#1");

        assertThat(r.status()).isEqualTo(ToolStatus.EMPTY); // UNKNOWN≠PUBLIC
        assertThat(h.attribution().resolves.get()).isEqualTo(1); // 消费确实发生
    }

    @Test
    @DisplayName("④辅臂：PUBLIC 归因与无主公共行（三键 NULL）放行，UNKNOWN 行混列时仅拒该行")
    void publicAttributionAndOwnerlessRowsStayVisible() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().rows.add(SpareTestKit.stockRow(11, "two-fix-pb", "公开件A", "CNC-850",
                1L, "个", LocalDateTime.now().minusDays(1),
                SpareTestKit.DOC_PUBLIC + "#T1#1", null, null, null));
        h.attribution().byDoc.put(SpareTestKit.DOC_PUBLIC,
                SpareTestKit.publicDoc(SpareTestKit.DOC_PUBLIC));
        h.jdbc().rows.add(SpareTestKit.publicRow(12, "two-fix-pl", "公开件B", 2L)); // 无锚无主
        h.jdbc().rows.add(SpareTestKit.stockRow(13, "two-fix-hz", "未登记件", "CNC-850",
                1L, "个", LocalDateTime.now().minusDays(1),
                SpareTestKit.DOC_UNKNOWN + "#T1#1", null, null, null));
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.query(Map.of("partKeyword", "件"));

        assertThat(r.status()).isEqualTo(ToolStatus.OK);
        assertThat(r.items()).hasSize(2); // 11+12 可见、13 单行拒（部分可见语义）
        assertThat(String.valueOf(r.items())).doesNotContain("two-fix-hz");
    }

    @Test
    @DisplayName("⑤归因读故障：IllegalStateException 上抛 → UPSTREAM_ERROR（禁伪装 DENIED/EMPTY）")
    void nonAuthFailureSurfacesAsUpstreamNotDenied() {
        SpareTestKit.Harness h = SpareTestKit.emptyHarness(tmp);
        h.jdbc().rows.add(SpareTestKit.stockRow(21, "two-fix-bm", "故障件", "CNC-850",
                5L, "个", LocalDateTime.now().minusDays(1),
                SpareTestKit.DOC_DENIED + "#T1#1", null, null, null));
        h.attribution().boom = new IllegalStateException("权限服务 DB 故障（fixture）");
        SpareTestKit.signInAs("u1");

        ToolExecutionResult r = h.stock("TBL-21#1");

        assertThat(r.status()).isEqualTo(ToolStatus.ERROR);
        assertThat(r.reasonCode()).isEqualTo(ToolReasonCode.TOOL_UPSTREAM_ERROR);
        assertThat(r.status()).isNotEqualTo(ToolStatus.DENIED); // 伪装=红
        assertThat(r.status()).isNotEqualTo(ToolStatus.EMPTY);
    }

    @Test
    @DisplayName("guard 未装配：带归因行 fail-closed（@Tool 直调面无判定权威，KP1）")
    void absentGuardFailClosesAttributedRows() {
        SpareTestKit.Harness h = SpareTestKit.harness(tmp, new SpareTestKit.SpareJdbc(),
                new SpareTestKit.StubAttribution(),
                SpareTestKit.retrievalReturning(java.util.List.of(),
                        new java.util.concurrent.atomic.AtomicInteger(), null));
        // 复刻装配但 guardProvider 给 null：直接构造 adapter 面（service 层 guard 缺席
        // 会先行 DENIED_CONTEXT，故本臂只测 adapter 契约——装配直调场景）
        var repository = new com.zl.d49.tool.spare.TwoSparePartStockRepository(h.jdbc());
        var adapter = new com.zl.d49.tool.adapter.TableOrDocSourcedSparePartAdapter(
                repository, SpareTestKit.<AccessGuard>providerOf(null), h.attribution(),
                SpareTestKit.providerOf(
                        SpareTestKit.retrievalReturning(java.util.List.of(),
                                new java.util.concurrent.atomic.AtomicInteger(), null)),
                SpareTestKit.<com.zl.d49.knowledge.table.TableRecordService>providerOf(null),
                new com.zl.d49.tool.adapter.DisabledSparePartQueryAdapter(), 30);
        h.jdbc().rows.add(SpareTestKit.stockRow(31, "two-fix-gu", "无权威件", "CNC-850",
                7L, "个", LocalDateTime.now().minusDays(1),
                SpareTestKit.DOC_PUBLIC + "#T1#1", null, null, null));
        h.attribution().byDoc.put(SpareTestKit.DOC_PUBLIC,
                SpareTestKit.attributed(SpareTestKit.DOC_PUBLIC, SpareTestKit.DEPT,
                        SpareTestKit.DEVICE));
        SpareTestKit.signInAs("u1");

        var out = adapter.querySparePart(
                new com.zl.d49.tool.port.model.SparePartQueryArgs("CNC-850", null, null));

        assertThat(out).isEmpty(); // ATTRIBUTED 无 guard=拒（PUBLIC 不经 guard 仍可见，本行是
                                    // attributed 形→拒；禁默认放行）
        assertThat(out.toString()).doesNotContain("IN_STOCK");
    }
}
