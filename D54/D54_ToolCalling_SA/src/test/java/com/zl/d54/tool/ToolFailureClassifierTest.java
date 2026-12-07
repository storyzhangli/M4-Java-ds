package com.zl.d54.tool;

import com.zl.d54.tool.port.DataUnavailableException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T2/T3/T4/T6 族：失败分类与重试授权矩阵（D53 §4 裁决二第 3 条、§5.1）。
 *
 * <p>本族是 I1（写面绝不自动重试）与 allowlist 语义（F21「仅明确批准的失败可重试」）的
 * <b>主证据</b>：4×6 全组合逐格断言（参数化 24 例），禁只测正向路径。</p>
 */
class ToolFailureClassifierTest {

    // ==================== classify：分类判定 ====================

    @Test
    @DisplayName("T2-1 null 异常归 UPSTREAM_ERROR（禁 NPE 逃逸，也禁归无副作用）")
    void nullMapsToUpstream() {
        assertEquals(ToolFailureKind.UPSTREAM_ERROR, ToolFailureClassifier.classify(null));
    }

    @Test
    @DisplayName("T2-2 真 TimeoutException → TIMEOUT")
    void timeoutExceptionClassified() {
        assertSame(ToolFailureKind.TIMEOUT, ToolFailureClassifier.classify(new TimeoutException("waited")));
    }

    @Test
    @DisplayName("T2-3 既有 DataUnavailableException → OFFLINE（复用既有码义，非 DENIED）")
    void dataUnavailableIsOffline() {
        assertSame(ToolFailureKind.OFFLINE,
                ToolFailureClassifier.classify(new DataUnavailableException("端口无数据面")));
    }

    @ParameterizedTest(name = "T2-4 超时词面[{0}] → TIMEOUT")
    @ValueSource(strings = {"read timeout after 3000ms", "operation timed out", "端口等待超时"})
    void timeoutMarkers(String message) {
        assertSame(ToolFailureKind.TIMEOUT,
                ToolFailureClassifier.classify(new IllegalStateException(message)));
    }

    @ParameterizedTest(name = "T2-5 离线词面[{0}] → OFFLINE")
    @ValueSource(strings = {"connect refused", "UnknownHostException: db", "no route to host",
            "服务离线", "上游不可达", "Connection refused by peer"})
    void offlineMarkers(String message) {
        assertSame(ToolFailureKind.OFFLINE,
                ToolFailureClassifier.classify(new IllegalStateException(message)));
    }

    @ParameterizedTest(name = "T2-6 限流词面[{0}] → RATE_LIMITED")
    @ValueSource(strings = {"HTTP 429 Too Many Requests", "rate limit exceeded", "ratelimit hit",
            "quota exhausted", "throttled by upstream", "触发上游限流", "Retry-After: 2"})
    void rateLimitMarkers(String message) {
        assertSame(ToolFailureKind.RATE_LIMITED,
                ToolFailureClassifier.classify(new IllegalStateException(message)));
    }

    @ParameterizedTest(name = "T2-7 重复响应词面[{0}] → DUPLICATE")
    @ValueSource(strings = {"duplicate response for same request", "dup-response detected",
            "上游给出重复回执"})
    void duplicateMarkers(String message) {
        assertSame(ToolFailureKind.DUPLICATE,
                ToolFailureClassifier.classify(new IllegalStateException(message)));
    }

    @Test
    @DisplayName("T2-8 无特征文案 → UPSTREAM_ERROR（禁把未知异常当可重试或当空结果）")
    void unknownTextFallsToUpstream() {
        assertSame(ToolFailureKind.UPSTREAM_ERROR,
                ToolFailureClassifier.classify(new IllegalStateException("boom 现场炸了")));
    }

    @Test
    @DisplayName("T2-9 因果链内层命中也算（包装异常不得稀释分类）")
    void nestedCauseIsInspected() {
        Exception root = new IllegalStateException("connection refused");
        Exception wrapped = new RuntimeException("outer", new RuntimeException("mid", root));
        assertSame(ToolFailureKind.OFFLINE, ToolFailureClassifier.classify(wrapped));
    }

    @Test
    @DisplayName("T2-10 自引用 cause 不死循环（深度防护生效）")
    void selfReferencingCauseTerminates() {
        Cyclical e = new Cyclical();
        assertSame(ToolFailureKind.UPSTREAM_ERROR, ToolFailureClassifier.classify(e));
    }

    /** 自引用 cause 夹具（{@code getCause()==this}）。 */
    private static final class Cyclical extends RuntimeException {
        Cyclical() {
            super("cyclical fault");
        }

        @Override
        public synchronized Throwable getCause() {
            return this;
        }
    }

    @Test
    @DisplayName("T2-11 因果链深度上限＝8：根因埋在更深处的特征不采信（防深层包装把语义稀释）")
    void deepChainIsCappedAtEightLevels() {
        Throwable cur = new IllegalStateException("connection refused");
        for (int i = 0; i < 30; i++) {
            cur = new RuntimeException("wrap-" + i, cur);
        }
        // 前 8 层（wrap-29..wrap-22）都没有离线特征 → 归 UPSTREAM_ERROR。
        // 这是<b>刻意取舍</b>：与其"挖到多深都算"（会把无关历史包装层里的旧文案当现因），
        // 不如在浅链内判定、深链保守归未知故障（不重试方向，fail-closed）。
        assertSame(ToolFailureKind.UPSTREAM_ERROR, ToolFailureClassifier.classify(cur));
        // 反向对照：根因在第 3 层（8 层内）→ 特征必须被采到
        Throwable shallow = new RuntimeException("w1",
                new RuntimeException("w2", new IllegalStateException("connection refused")));
        assertSame(ToolFailureKind.OFFLINE, ToolFailureClassifier.classify(shallow));
    }

    @Test
    @DisplayName("T2-12 优先级：DUPLICATE > RATE_LIMITED > TIMEOUT > OFFLINE")
    void markerPrecedenceIsFixed() {
        assertSame(ToolFailureKind.DUPLICATE, ToolFailureClassifier.classify(
                new IllegalStateException("429 timeout connection refused duplicate response")));
        assertSame(ToolFailureKind.RATE_LIMITED, ToolFailureClassifier.classify(
                new IllegalStateException("timeout connection refused rate limit")));
        assertSame(ToolFailureKind.TIMEOUT, ToolFailureClassifier.classify(
                new IllegalStateException("connection timeout while dialing host")),
                "「connection timeout」归超时，不归离线（超时才是等待预算用尽的本义）");
    }

    @Test
    @DisplayName("T2-13 收窄验证：DB 唯一键冲突文案「Duplicate entry ... for key」<b>不得</b>判 DUPLICATE")
    void dbUniqueKeyTextIsNotDuplicate() {
        assertSame(ToolFailureKind.UPSTREAM_ERROR, ToolFailureClassifier.classify(
                new IllegalStateException("Duplicate entry 'DR-abc' for key 'uk_two_ticket_draft_key'")),
                "幂等重放的正常信号不得被分类成重复响应故障（D51 键语义保护）");
    }

    // ==================== isRetryable：4×6 全矩阵 ====================

    /**
     * 逐格授权矩阵。期望值取自 §4 裁决二第 3 条（本代实现口径），<b>禁在测试里复制生产逻辑</b>：
     * 这里的 expected 是任务书原文转录，与实现的差异即为缺陷。
     *
     * @param se        副作用等级
     * @param kind      失败分类
     * @param allowed   是否允许重试（1/0）
     */
    @ParameterizedTest(name = "T3-1 [{0}] + {1} → 重试={2}")
    @CsvSource({
            // NONE（本仓 6 枚只读工具全在此档）
            "NONE, TIMEOUT, 1",
            "NONE, UPSTREAM_ERROR, 1",
            "NONE, OFFLINE, 1",
            "NONE, RATE_LIMITED, 1",
            "NONE, DUPLICATE, 0",
            "NONE, RETRY_EXHAUSTED, 0",
            // AUDIT_ONLY
            "AUDIT_ONLY, TIMEOUT, 1",
            "AUDIT_ONLY, UPSTREAM_ERROR, 1",
            "AUDIT_ONLY, OFFLINE, 1",
            "AUDIT_ONLY, RATE_LIMITED, 1",
            "AUDIT_ONLY, DUPLICATE, 0",
            "AUDIT_ONLY, RETRY_EXHAUSTED, 0",
            // REMOTE_READ（catalog v7 零承载，故只在分类器层成立——见 D53-A07）
            "REMOTE_READ, TIMEOUT, 1",
            "REMOTE_READ, UPSTREAM_ERROR, 0",
            "REMOTE_READ, OFFLINE, 1",
            "REMOTE_READ, RATE_LIMITED, 1",
            "REMOTE_READ, DUPLICATE, 0",
            "REMOTE_READ, RETRY_EXHAUSTED, 0",
            // DB_WRITE：I1 绝对红线，六格全 0
            "DB_WRITE, TIMEOUT, 0",
            "DB_WRITE, UPSTREAM_ERROR, 0",
            "DB_WRITE, OFFLINE, 0",
            "DB_WRITE, RATE_LIMITED, 0",
            "DB_WRITE, DUPLICATE, 0",
            "DB_WRITE, RETRY_EXHAUSTED, 0"
    })
    void fullAuthorizationMatrix(ToolSideEffect se, ToolFailureKind kind, int allowed) {
        boolean actual = ToolFailureClassifier.isRetryable(se, kind);
        assertEquals(allowed == 1, actual,
                "矩阵格 (" + se + ", " + kind + ") 授权与 §4 裁决二不符");
    }

    @Test
    @DisplayName("T3-2 null 入参一律不重试（allowlist 缺省即禁，fail-closed）")
    void nullInputsAreNotRetryable() {
        for (ToolFailureKind kind : ToolFailureKind.values()) {
            assertFalse(ToolFailureClassifier.isRetryable(null, kind), kind + " 无 sideEffect 不得放行");
        }
        for (ToolSideEffect se : ToolSideEffect.values()) {
            assertFalse(ToolFailureClassifier.isRetryable(se, null), se + " 无分类不得放行");
        }
    }

    @Test
    @DisplayName("T3-3 写面逐分类二次断言：即便未来新增分类，DB_WRITE 恒 false（I1）")
    void dbWriteNeverRetryableForEveryKind() {
        for (ToolFailureKind kind : ToolFailureKind.values()) {
            assertFalse(ToolFailureClassifier.isRetryable(ToolSideEffect.DB_WRITE, kind), kind.name());
            assertEquals(1, ToolFailureClassifier.maxAttemptsFor(ToolSideEffect.DB_WRITE, kind, 3),
                    kind.name() + " 下写面尝试数必须恒为 1");
        }
    }

    @Test
    @DisplayName("T3-4 不可重试的分类，maxAttemptsFor 恒 1（等价不重试，禁返回 0 造成死循环或 NPE）")
    void nonRetryableKindCapsAtOne() {
        assertEquals(1, ToolFailureClassifier.maxAttemptsFor(ToolSideEffect.NONE,
                ToolFailureKind.DUPLICATE, 3));
        assertEquals(1, ToolFailureClassifier.maxAttemptsFor(ToolSideEffect.NONE,
                ToolFailureKind.RETRY_EXHAUSTED, 3));
        assertEquals(1, ToolFailureClassifier.maxAttemptsFor(ToolSideEffect.REMOTE_READ,
                ToolFailureKind.UPSTREAM_ERROR, 3));
    }

    @Test
    @DisplayName("T3-5 REMOTE_READ + TIMEOUT 单列收紧为 ≤2（矩阵第 3 行「允许 1 次」）")
    void remoteReadTimeoutCappedAtTwo() {
        assertEquals(2, ToolFailureClassifier.maxAttemptsFor(ToolSideEffect.REMOTE_READ,
                ToolFailureKind.TIMEOUT, 3));
        assertEquals(2, ToolFailureClassifier.maxAttemptsFor(ToolSideEffect.REMOTE_READ,
                ToolFailureKind.TIMEOUT, 9), "配置越界值先夹到 3，再按分类收紧到 2");
    }

    @Test
    @DisplayName("T3-6 NONE 档按配置放行，且配置上限夹到 3")
    void noneTakesConfiguredCap() {
        assertEquals(3, ToolFailureClassifier.maxAttemptsFor(ToolSideEffect.NONE,
                ToolFailureKind.UPSTREAM_ERROR, 3));
        assertEquals(3, ToolFailureClassifier.maxAttemptsFor(ToolSideEffect.NONE,
                ToolFailureKind.UPSTREAM_ERROR, 99));
        assertEquals(1, ToolFailureClassifier.maxAttemptsFor(ToolSideEffect.NONE,
                ToolFailureKind.UPSTREAM_ERROR, 1));
        assertEquals(1, ToolFailureClassifier.maxAttemptsFor(ToolSideEffect.NONE,
                ToolFailureKind.UPSTREAM_ERROR, 0), "非法下界也夹回 1");
    }

    @Test
    @DisplayName("T3-7 RETRY_EXHAUSTED 无对外映射语义：其存在不改变任何工具的可重试判定")
    void exhaustedKindIsTerminalOnly() {
        for (ToolSideEffect se : ToolSideEffect.values()) {
            assertFalse(ToolFailureClassifier.isRetryable(se, ToolFailureKind.RETRY_EXHAUSTED));
        }
    }

    @Test
    @DisplayName("T3-8 分类封闭性：ToolFailureKind 恰 6 值（§5.1 定案，禁悄悄扩值）")
    void failureKindIsClosedAtSix() {
        assertEquals(6, ToolFailureKind.values().length,
                "实际值：" + java.util.Arrays.toString(ToolFailureKind.values()));
        assertNotNull(ToolFailureKind.valueOf("RETRY_EXHAUSTED"));
    }

    // ==================== FIX-Q2 回归臂（词面误触＝allowlist 被悄悄放宽）====================

    @ParameterizedTest(name = "Q2-1 数字误触臂[{0}] → UPSTREAM_ERROR（不得判限流）")
    @ValueSource(strings = {
            "device DV54-4293 not found",          // 429 后紧跟 3：不成词
            "fault code E4290 raised upstream",    // 429 前有字母：不成词
            "processed 42950 rows before failing", // 纯数字里含 429
            "trace 14290 discarded"})              // 429 前有 1
    void digitsEmbeddingFortyTwoNineAreNotRateLimit(String message) {
        assertSame(ToolFailureKind.UPSTREAM_ERROR,
                ToolFailureClassifier.classify(new IllegalStateException(message)),
                "裸子串 429 命中会让不该重投的失败拿到重试权（F21 allowlist 被词面误触）");
    }

    @ParameterizedTest(name = "Q2-2 真限流形态[{0}] → RATE_LIMITED（修复后仍须成立）")
    @ValueSource(strings = {
            "HTTP 429 Too Many Requests",
            "upstream response status=429",
            "http status code 429 received",
            "HttpClientErrorException$TooManyRequests: 请求被限",
            "retry-after 缺失但 quota exhausted"})
    void realRateLimitStillClassifies(String message) {
        assertSame(ToolFailureKind.RATE_LIMITED,
                ToolFailureClassifier.classify(new IllegalStateException(message)),
                "收紧不得把真限流漏判成 UPSTREAM_ERROR");
    }

    @ParameterizedTest(name = "Q2-3 非 socket 异常的 socket 词面[{0}] 不再判离线")
    @ValueSource(strings = {
            "websocket handshake failed",
            "socketPath missing in config",
            "unix socket permission denied"})
    void looseSocketWordIsNotOffline(String message) {
        assertSame(ToolFailureKind.UPSTREAM_ERROR,
                ToolFailureClassifier.classify(new IllegalStateException(message)),
                "文案里出现 socket ≠ 传输层不可达");
    }

    @ParameterizedTest(name = "Q2-4 真 socket 故障[{0}] → OFFLINE（异常类型名即判据，禁因收紧漏判）")
    @ValueSource(strings = {"Connection reset", "Broken pipe", "Connection aborted"})
    void realSocketExceptionStillOffline(String message) {
        assertSame(ToolFailureKind.OFFLINE,
                ToolFailureClassifier.classify(new java.net.SocketException(message)),
                "SocketException 的 FQN 含 socketexception 标记，必须仍归离线");
    }

    @Test
    @DisplayName("Q2-5 限流语境：429 成词但无语境词 → 不判限流（两门都要过）")
    void boundedCodeWithoutContextIsNotRateLimit() {
        assertSame(ToolFailureKind.UPSTREAM_ERROR,
                ToolFailureClassifier.classify(new IllegalStateException("idempotency token 429 rejected")),
                "只有成词数字、没有限流语境词时宁保守不误放行");
    }

    @Test
    @DisplayName("Q2-6 优先级未被 Q2 改动破坏：DUPLICATE > RATE_LIMITED > TIMEOUT > OFFLINE")
    void priorityOrderSurvivesFix() {
        assertSame(ToolFailureKind.DUPLICATE, ToolFailureClassifier.classify(
                new IllegalStateException("429 timeout connection refused duplicate response")));
        assertSame(ToolFailureKind.RATE_LIMITED, ToolFailureClassifier.classify(
                new IllegalStateException("HTTP 429 timeout connection refused")));
        assertSame(ToolFailureKind.TIMEOUT, ToolFailureClassifier.classify(
                new IllegalStateException("connection timeout, host unreachable")));
        assertSame(ToolFailureKind.OFFLINE, ToolFailureClassifier.classify(
                new IllegalStateException("connection refused by peer")));
    }
}
