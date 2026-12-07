# D53 缺陷扫描清单（Q 族）

生成轮次：交付后追加轮（缺陷扫描 + 最小修复）。
仓库：`E:\AI\project\AI-Learning-two-lp\M4-Java-ds`　HEAD：`8cfa00e49fd3509965aa32bd48706565d6ab49ad`（本轮零 git 写）
模块：`D53/D53_TTLAFR`　包根：`com.zl.d53`　主题：工具超时、限次与失败恢复

## 0. 扫描范围与手法（口径先说清）

手法：对本代**新增/改造面**逐件精读 + 现场 grep 核对注释与契约断言 + 真进程/真库实测复验。
**未使用**外部静态扫描器（本轮离线 `-o`、零新依赖、零新增插件）。

扫描件清单（8 件，行数为本轮修复**后**现测，统计口径＝字节级换行计数，全部纯 LF）：

| 件 | 行数 | 本轮净变化 | 变化依据 |
|---|---|---|---|
| `tool/config/ToolRetryPolicy.java` | 243 | +66 | 扫描记录 177 行 → 现测 243 行 |
| `tool/ToolFailureClassifier.java` | 207 | +40 | 扫描记录 167 → 207 |
| `tool/config/ToolRegistrationGuard.java` | 247 | +27 | 扫描记录 220 → 247 |
| `tool/ToolInvokeService.java` | 929 | +33 | `git diff --numstat` 本轮增量 +34/−1 |
| `tool/config/ToolProperties.java` | 263 | +11 | numstat 本轮增量 +66−55 |
| `tool/audit/ToolExecutionRecord.java` | 68 | +1 | 注释两行替一行 |
| `tool/audit/ToolExecutionRecordLedger.java` | 56 | 0 | 未改（扫描判为无缺陷） |
| `tool/config/ToolBudgetGuard.java` | 未改 | 0 | 仅取证 L89/L111 取值口径 |

未纳入本轮扫描：前代冻结件原文（D45–D52 未改动件）、`docs/proj_docs/D5{1,2}` 交付件。

## 1. 缺陷清单与处置

定级口径：**真缺陷**＝在可构造的配置组合下会产生错误行为或错误结论；
**一致性缺陷**＝行为正确但算式/口径分裂，后续改动极易踩空；
**文档型缺陷**＝注释与实测不符（误导下一轮读者）；
**判为不修**＝扫描命中但被本代在册裁决否决。

| 编号 | 定级 | 症状（不改会怎样） | 修法与落点 | 回归证据 | 状态 |
|---|---|---|---|---|---|
| **Q1** | 真缺陷·高 | 启动自检不等式的 timeout 项取 `ToolProperties.timeoutMillis`（默认 3000），运行期真实等待取 catalog `spec.timeoutMillis`（`ToolInvokeService.java:570/580`；装载 `ToolCatalog.java:198`，`:229` 只按 `TIMEOUT_MAX_MILLIS=10000` 校）；`ToolBudgetGuard.java:89/111` 同取 properties 值。现值巧合全为 3000 故未爆 → **门禁可假绿，I8（链时不超发）潜伏失守** | 新增 `record AttemptCeiling(ToolSideEffect, int)`（`:198`）与纯函数 `perToolWorstCaseViolations`（`:210`）：逐工具算 `acquireWait + n_i×timeout_i + Σbackoff(n_i)`，写面 `n_i` 恒 1；`ToolRegistrationGuard.java:96-12x` 挂载，**仅当 `maxAttempts>1` 且 executor 在位才跑** | 单测 Q1-1／Q1-2／Q1-3；真进程 R6 臂（`evidence/D53/startup/q-smoke-R6-per-tool-only-result.txt`，exit=1，报「逐工具最坏链时越出链预算」并点名 7 枚工具） | **已修** |
| **Q2** | 真缺陷·中 | `RATE_LIMIT_MARKERS` 含裸子串 `429`、`OFFLINE_MARKERS` 含裸词 `socket`：设备号 `DV53-4293`、故障码 `E4290`、字节数 `42950` → 判限流；`websocket handshake failed`、`socketPath 缺失` → 判离线。后果是**本不该重投的 UPSTREAM 故障拿到重试权**（allowlist 被词面误触＝悄悄放宽 F21 矩阵） | 删裸 `429`；新增成词正则 `(?<![0-9a-z])429(?![0-9a-z])` **且**须同链含语境词（`RATE_LIMIT_CONTEXT_MARKERS`＝http/status/code/response/状态/响应/请求）；`socket` 收窄为 `socketexception`/`socketclosed`/`socket closed`；补 `toomanyrequests`（Spring FQN 小写连写形态，原文案 `"too many requests"` 带空格匹配不到） | 单测 Q2-1…Q2-6 共 16 例（含 4 条数字误触、5 条真限流、3 条 socket 收窄、3 条真 socket 异常、2 条优先级/语境门）；既有 T2-4…T2-12 全绿＝零语义回归 | **已修** |
| **Q3** | 一致性缺陷·中 | `validateBudgetInequality` 的 timeout 项用**裸** `maxAttempts`、退避项用 `totalBackoffMillis` 内部钳制后的 n → 两个 n 不同源；钳制式 `Math.max(1, Math.min(n,3))` 在 3 处重复 | 新增 `clampAttempts(int)`（`:138`）作唯一钳制口径；不等式两项与退避求和全走它（`:125/:145`）；报错文案改打钳制后 n 与实际退避和（R4 臂实测输出 `3×timeout=3000 + Σbackoff=1500 = 10750 ms`） | 单测 Q3-1／Q3-2；真进程 R4 臂 | **已修** |
| **Q4** | 文档型缺陷·低 | `ToolRetryPolicy` javadoc 称 matrix「8 处 retryPolicy 键」→ 实测**词面 8 处**（L5/26/52/78/103/129/154/183）**结构键 7 处**（L5 是 `columnOrder` 数组元素）；又称「口径由 T6 族一致性断言钉住」→ 实际断言在 `ToolContractConsistencyTest` C 族 + `ToolConfigValidationTest` V-1；`ToolExecutionRecord.java:18` 称跨账对账属「T8 族」→ 实为 L-11 | 三处注释改写为实测口径，并补 `tool-catalog.json:15` 的 `policy.retryPolicy="NONE"` 定位 | 注释面，无需测试臂；`docs/proj_docs/D53-02` §附录已同步「词面 8 / 结构键 7」 | **已修** |
| **Q5** | **判为不修**（在册裁决否决） | 曾拟在 `ToolProperties.requireValid()` 加 `exec-record-path` 非空硬门禁（留空时 `Path.of("")` 不抛但每次写失败） | **已回滚**：`ToolConfigValidationTest` V-7（L106-117）明文裁决「非空校验属新增失败门禁，本代禁擅自升级（规则§三.3）」；留空的可观测路径是 `execRecordWriteFailedTotal()` + ERROR 日志（`ToolInvokeService.java:782-786`） | V-7 原断言（`assertDoesNotThrow`）保持 PASS；`ToolProperties.java` 注释块已登记该裁决 | **不修·降级为观察项 O-3** |
| **Q6** | 真缺陷·中 | I6（调用方放弃后端口仍完成）此前**只有测试注入器**计数 `lateCompletedCount`，生产侧零观测面 → 上线后「副作用未知态」完全不可见，只有注释承诺 | `runAttempts` 增 `String traceId` 形参（调用点 `:329` 同步）；新增 `AtomicBoolean gaveUp`（`:407`）——**先 `future.cancel(true)` 再置位**（`:450-452` 注释说明反向顺序会把正常完成误计为迟到；临界只漏计不误计）；供应任务 `finally`（`:424`）与中断分支（`:480`）计一次并 WARN `tool_port_late_completion`；新增 `portLateCompletions` + `portLateCompletionTotal()`（`:805`），**不进 HTTP 响应、不进 21 列台账**（护 I5） | 单测 T8d（正向：恰好 1）／T8e（负向：按时完成仍为 0）；`ToolRetryLoopServiceTest` 33→35 例 | **已修** |
| **Q7** | 真缺陷·低 | `toolName.toLowerCase()` 缺省 locale：tr/az 环境下大写 `I→ı`，`isWriteSemantic` 的动词判定会**静默失效**（写面被当读面放行） | 改 `toLowerCase(java.util.Locale.ROOT)`（`:615-618` 留注释：同文件 `chainText`、`ToolRegistrationGuard`、`ToolProperties` 早已用 ROOT，此处是孤例） | 既有写面恒 1 臂（T1/T4 族）保持 PASS；无独立 locale 臂 → 记观察项 O-5 | **已修** |

## 2. 已验证**未构成缺陷**（防下一轮重复怀疑）

1. **记录账序列化安全**：`ToolExecutionRecordLedger.java:44` 走 Jackson `writeValueAsString`，
   引号/换行转义天然正确；`:45` 显式 `StandardCharsets.UTF_8` + `CREATE/APPEND`；`:36` 方法 `synchronized`；
   `:48-49` 写失败 `return false` 且调用侧 `ToolInvokeService.java:782-786` ERROR 日志 + `execRecordWriteFailed` 计数。**注释与实现一致**。
2. **`ToolExecutionRecord` 是 15 列，不含 timeout 列**（`:29-44` 组件序实测，`toOrderedMap` 逐键对齐）。
   故「台账 timeout 与运行期 timeout 不同源」这一疑虑在本件**不成立**——它压根没有该列；
   不同源风险只存在于 Q1 已修的启动门禁与 `ToolBudgetGuard` 预算轴。
3. **dryRun／四门拒绝路径同样落记录账**：`finishSpecless` 是唯一出口（`ToolInvokeService.java:685` 区域）且必调
   `writeExecutionRecord`，`attempts=0` 如实；与 A10-6／A10-7 实测一致。
4. **`exhausted` 四条件含 `maxAttempts>1`**（`:507-511`）→ 默认态永不记 `RETRY_EXHAUSTED`，属设计而非漏记。
5. **`chainText` 有界**：`MAX_CAUSE_DEPTH=8` + 自引用断环；多节点环靠深度上限兜住，非死循环。

## 3. 观察项（本轮不动，如实挂账）

| 编号 | 内容 | 判为观察项的理由 |
|---|---|---|
| O-1 | 默认态（`n=1`）单工具 `timeout=3000` 加 `acquireWait=250` 已小于链预算 10000，但若某工具 catalog 超时被抬到 10000，默认态单调用即贴边 | 若在默认态启用逐工具门禁＝**新增可失败面**，破坏本代「零配置零差异」承诺；故门禁门控在 `n>1`。抬超时的动作属 catalog 变更（L1），须与链预算一并裁决 |
| O-2 | 两处过时 API：`model/ClassifiedResponseErrorHandler.java:32`（`ResponseErrorHandler.handleError`）、`logging/CachedBodyAccessLogFilter.java:66`（`ContentCachingRequestWrapper` 单参构造） | 均为**前代在册件**，改动属越范围；本轮 `mvn` 全量仅这 2 条 WARNING，不新增 |
| O-3 | `exec-record-path` 留空可观测但启动不拒（见 Q5） | 在册裁决 V-7，禁擅自升级为硬门禁 |
| O-4 | `tool-catalog.json` 的 `module="D53/D53_WODAIK"` 与实建模块目录 `D53_TTLAFR` 不符 | 改 catalog 属 L1，待裁决 D53-A02（已挂账，非本轮可解） |
| O-5 | Q7 无独立 locale 测试臂 | 需构造 tr/az 缺省 locale 的 JVM，单测内改 `Locale.setDefault` 会污染同类其他臂；建议下轮以独立进程臂验 |

## 4. 修前/修后对照（可复算的算式）

R6 臂是 Q1 的**直接证据**：同一组配置，旧算式放行，新算式拒绝。

```text
配置：acquireWait=250  max-attempts=2  backoff=0/0  chain-budget=2500
      app.tool.timeout-millis=1000（properties）　catalog 7 枚工具 timeoutMillis=3000

旧门禁（全局不等式，properties 值）：250 + 2×1000 + 0 = 2250 ≤ 2500  → 放行（**假绿**）
新门禁（逐工具，catalog 值）：      250 + 2×3000 + 0 = 6250 > 2500  → 拒绝（点名 7 枚工具）
                                    写面 create_ticket_draft n=1：250 + 1×3000 = 3250 > 2500 → 同列点名
```

旧行「假绿」是**算式推导**（沿用修前算式的入参与公式），非本轮实测；新行是**实测**（R6 进程 exit=1 原样报错）。