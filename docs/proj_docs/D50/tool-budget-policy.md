# tool-budget-policy｜工具调用预算策略

作用域：`D50/D50_TSAID` 工具调用面唯一阈值契约。生效件：`ToolBudgetPolicy` / `ToolBudgetGuard` /
`ToolProperties#requireValid`。**改阈值＝改本文件**，三处不一致视为缺陷。

## 1 三轴定义与判定顺序

顺序写死在 `ToolBudgetGuard#acquire`（`ToolBudgetGuard.java:114-166`），顺序即语义：

| 序 | 轴 | 配置键 | 判定式 | 命中闸名 | 计量影响 |
|---|---|---|---|---|---|
| ① | 链时 | `app.tool.chain-budget-millis` | `chainUsed >= chainBudgetMillis`（且 `>0`） | `CHAIN_BUDGET` | 不计数、不占许可 |
| ② | 次数 | `app.tool.max-invocations-per-window` | `++issued > limit`（**先计后判**） | `INVOCATION_WINDOW` | 被拒那次同样计入 |
| ③ | 并发 | `app.tool.max-concurrent-invocations` | `tryAcquire(acquire-wait)` 失败 | `CONCURRENCY` | 回滚 ② 的计数（未执行不占配额） |

两条不变式：

- **只判不计 / 先计后判 / 拒绝回滚**三种手法各归一轴，混用即产生"台账与响应互相打脸"（本轮修出一次，见 §5）。
- 释放单点：调用方必须在覆盖全部分支的 `finally` 里 `release(lease)`；链时累加只发生在释放路径。

## 2 默认值与合法区间

| 参数 | 默认 | 区间 | 依据（实测来源） |
|---|---|---|---|
| `max-concurrent-invocations` | **8** | 1..16 | F24：yml 无 Hikari 配置 → Spring Boot 默认 `maximum-pool-size=10`；6 枚工具中 3 枚可触库，闸值须 < 池容量，留 2 个连接给主链 chat 与审计面 → 8 |
| `max-invocations-per-window` | **16** | 1..256 | 一轮 ReAct 典型 4–6 步 × 每步最多 2 次并行 = 12，上浮 4 作突发余量；F18 每次调用都走 DB/语料读面，再高即失去失控止损意义 |
| `invocation-window-millis` | **60000** | 1000..600000 | F23：服务端无 session 轴（`AuthContext` 无会话号）→ 以 60 s 近似"一次用户消息到停轮"的 P95 跨度 |
| `invocation-acquire-wait-millis` | **250** | 0..2000 | KP08：须严格 `< timeout-millis(3000)`；250 ms 使"等位 + 单工具超时 = 3250 ms"仍远小于链预算 10000 ms。取 0 退化为不等位直接拒，对突发抖动过敏感 |
| `chain-budget-millis` | **10000** | 1..10000 | 既有键本轮转正消费点；≈ 3 次单工具满超时，覆盖正常 6 工具链的 P95 |
| `MAX_TRACKED_IDENTITIES`（代码常量，**非配置项**） | **4096** | 固定 | D50-R2-01 内存护栏：单条 WindowState 约 64 B → 约 256 KB；刻意不进 yml，避免"配额何时被驱逐"随配置漂移 |

交叉约束（`ToolBudgetPolicy#validate` L89）：`acquireWaitMillis >= timeoutMillis` → 启动失败。
理由：等待许可本身吃掉执行预算后，超时归因必然被洗（分不清是闸等死还是工具跑死）。

## 3 身份轴口径（必须按近似对待）

- 计数键 = `tenantId|userId`，**只取服务端 ThreadLocal**（`AuthContextHolder`），
  禁读请求体声明的任何身份字段（F23 铁律）。
- 无可信身份 → `currentIdentityKey()` 返回 `null` → 次数轴与链时轴**不参与**，仅并发轴生效，
  决策 `identityScoped=false`；该调用随后由 G3 拒成 `TOOL_DENIED_CONTEXT`，不留计次记录。
- **60 s 窗口是"一轮"的服务端近似，不是会话轴**：同一身份跨请求累计。禁止在任何对外文档、
  告警文案或面试叙述里把它说成"每轮上限"。真解需 principal 会话表（建表属硬熔断项）→ 已列 D51 根治项。

## 3.5 身份条目生命周期（D50-R2-01 整改）

| 规则 | 值 | 说明 |
|---|---|---|
| 驱逐触发频率 | 每个 `windowMillis` 至多一次全表扫 | 摊销在 `acquire` 路径（`lastSweepMillis` CAS 单线程执行），禁后台线程 |
| 驱逐条件 | `now - windowStart >= 2 × windowMillis` | 2 倍裕度覆盖"跨窗口在途请求"，防把仍在 `release` 路上的身份删掉 |
| 删除手法 | `windows.remove(key, value)` 两参 | 防误删并发线程刚放入的同键新窗口 |
| 越上限行为 | `size > 4096` 即刻强制扫一次 | 扫后仍超限＝全是活跃身份，属真实负载，须转分布式计数而非调大常量 |
| 语义等价性 | 与"原地滚动归零"完全同观测 | 被驱逐条目必然已过期，回来时同样从 1 计次——**不复活旧配额、不放宽上限** |

**负向锁**：`T-B7-2` 断言 sweep 触发但在用身份（idle < 2×window）一个都不能被删——
否则"驱逐"会退化成"空闲即清零配额"，攻击者可用间歇请求绕过次数轴。

## 4 拒绝语义与响应面契约

| 面 | 规则 |
|---|---|
| 状态/码 | `status=DENIED`，`reasonCode=TOOL_TIMEOUT`（既有 12 码内唯一预算语义码，**禁新增错误码**） |
| 台账归因列 | `permissionDecision=ALLOW`——本分支 G3 已放行，写 DENY 即谎报越权事件（裁决 D50-18） |
| 成功态 data | 11 键，含 `budgetUsed` / `budgetLimit` / `perTurn` |
| 拒绝态 data | **null**（既有 `Result.fail` 丢 data 语义），预算原因只能进 message 尾部（`denyMessage()`） |
| 双态字段口径 | 放行态 `budgetUsed/budgetLimit` = 并发轴（唯一瞬时量）；拒绝态 = **触闸那一轴**（裁决 D50-17） |
| 链时用量 | 独立走 `chainUsedMillis`，不占用 `budgetUsed` |
| 闸名 | 只进文案，不进 data（第 12 键会破"越权响应零变化"断言） |

## 5 已知缺陷修复留痕（改阈值前先读）

1. 并发拒时先回滚窗口计数、却仍上报回滚前的 `perTurn` → 决策与窗口态自相矛盾；
   现 `rollbackCount()` 返回布尔，`perTurnKept = perTurn - 1`（`ToolBudgetGuard.java:154`）。
2. 链时耗尽但单次等待未收紧 → 链闸永不真正触发，只表现为单次超时；
   现由 `ToolInvokeService#effectiveWaitMillis`（L322）收紧，**下限 1 ms**，
   三种情形不参与收紧：`NOT_EVALUATED`、`chainBudgetMillis<=0`、剩余预算 ≥ 声明超时。
   响应面 `timeoutMillis` 仍报声明值（键数禁增，裁决 D50-16），生效性以 `elapsedMillis` 取证。

## 6 调参指引（计算过程，不得凭手感）

1. 先定并发轴：`maxConcurrent ≤ 连接池容量 − 主链预留`。当前 10 − 2 = 8。
   若日后加 Hikari 显式配置或读写分离，须重算并更新 §2 依据列。
2. 次数轴：`maxInvocations ≈ 预期步数 × 每步并行度 + 突发余量`。步数或并行策略变化即重算。
3. 窗口轴：取"一条用户消息到模型停轮"的实测 P95，向上取整到 10 s 倍数。
4. 等待轴：`acquireWait < timeout − 单工具 P95 抖动`，且 `acquireWait + timeout < chainBudget`。
5. 任一轴改动后必须复跑预算族用例（`ToolBudgetGateTest`，21 例）并更新本文件 §2 依据列。

## 7 禁止事项

- 禁把阈值散回 yml 常量或 catalog `policy` 段（声明与生效面漂移 = F17/D-06 根因形态）。
- 禁越界静默回落默认值——越界即 `TOOL_CONFIG_INVALID` 启动失败（复用既有异常类型）。
- 禁用阻塞 `acquire()` 替代 `tryAcquire(timeout)`。
- 禁在 `ToolBudgetGuard` 内写台账或碰权限判定（本闸只出布尔 + 闸名 + 用量）。
- 禁新增 `ToolReasonCode` / `ToolStatus` 枚举值表达预算拒。
- 禁读请求体身份字段做计数键。
- 禁把 `MAX_TRACKED_IDENTITIES` / `EVICT_IDLE_FACTOR` 改成 yml 可调项（内存护栏与业务阈值必须分层）。
- 禁为驱逐引入后台线程或定时任务（现约定：无后台线程，驱逐只发生在 `acquire` 路径）。