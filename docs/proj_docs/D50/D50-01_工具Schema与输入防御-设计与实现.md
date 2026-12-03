# D50-01｜工具 Schema 与输入防御——设计与实现

代：D50｜模块：`D50/D50_TSAID`｜轮次：R01｜日期：2026-12-03
交付面：新增主码 4 件 + 改动既有主码 5 件 + 新增测试 5 件（R02 后 72 例，全绿）
本文所有代码段均为落盘件原文摘录，定位格式 `ClassName#method` / `File.java:行号`。

---

## 1 概述

### 1.1 本轮解决什么

前代（D45–D49）把工具调用面的**鉴权轴**（身份/风险/副作用）与**审计轴**（21 列台账）建完，
但调用面缺三件东西，本轮补齐：

1. **注册一致性无守卫**：catalog 声明名、`@Tool` 注解名、装配进 `ToolCallbackProvider` 的执行器名，
   三方集合可以各说各话，且 `chainBudgetMillis` 配置项**有键无消费点**（死配置）。
2. **无调用预算**：单轮 Agent 可以对同一工具无限重试、可以并发铺开、可以让整条链耗时不受控——
   三种形态都没有闸。
3. **输入防御面没有负向锁定**：schema 的 `pattern`/`enum`/`maxArgLength` 行为只存在于实现里，
   没有断言钉住，后人改校验器不会报警。

### 1.2 结论先行

- 三上限闸以**独立、无状态注入**的 `ToolBudgetGuard` 实现，不侵入鉴权判定，不改公共契约枚举。
- 注册守卫 `ToolRegistrationGuard` 在**真容器**内验证通过（冒烟日志 `tool_registration_guard_ok`）。
- 全量：**Tests run: 72, Failures: 0, Errors: 0, Skipped: 0｜BUILD SUCCESS**（R01 70 例 23.387 s；R02 整改后补 2 例，59.654 s）。
- 三处必须知悉的边界：预算闸是**身份轴不是轮次轴**；`pattern` **不是** SQL 关键字过滤器；
  带身份的端到端臂 **NOT RUN**（夹具表未建，属硬熔断项）。

---

## 2 架构

```mermaid
graph TD
  C["Client / Agent"] --> CTRL["ToolInvokeController"]
  CTRL --> SVC["ToolInvokeService"]
  SVC --> CAT["catalog 名命中"]
  CAT --> G1["G1 参数门 validator"]
  G1 --> G2["G2 风险门 R3 与 DB_WRITE"]
  G2 --> ACQ["ToolBudgetGuard.acquire 取 Lease"]
  ACQ --> G3["G3 权限门 身份与 scope"]
  G3 -->|拒绝| DENY["denied 出口：权限码"]
  G3 -->|放行| BJ["Lease.admitted 判定"]
  BJ -->|false| BREJ["预算拒：TOOL_TIMEOUT"]
  BJ -->|true| G4["G4 端口装配与 dry-run"]
  G4 -->|端口缺席| DAU["TOOL_DATA_UNAVAILABLE"]
  G4 --> EXEC["工具执行器（端口层 ? 参数化）"]
  EXEC --> TRIM["maxItems 裁剪（非静默）"]
  TRIM --> REL["finally: guard.release(Lease)"]
  REL --> LED["ToolCallLedger 21 列"]
  LED --> RESP["data 11 键"]
  BOOT["Spring 容器启动完成"] --> RG["ToolRegistrationGuard"]
  RG -->|verify 三方名集| SVC
  RG -->|new + attachBudgetGuard| ACQ
```

### 2.1 件清单与职责

| 件 | 新增/改动 | 职责 | 字节/行 |
|---|---|---|---|
| `config/ToolBudgetPolicy.java` | 新增 | 阈值唯一源（默认值 + 区间 + 交叉校验） | 6165 / 95 |
| `config/ToolBudgetDecision.java` | 新增 | 判定结果的封闭载体（10 组件 record） | 4770 / 85 |
| `config/ToolBudgetGuard.java` | 新增 | 三轴判定 + 许可/释放 + 窗口态 + 诊断面 | 11490 / 268 |
| `config/ToolRegistrationGuard.java` | 新增 | 三方名集守卫 + 预算闸现场装配挂载 | 8648 / 177 |
| `ToolInvokeService.java` | 改动 +144/−29 | 取/放 Lease、预算拒分支、链时收紧、死字段清理 | 26164 / 502 |
| `ToolExecutionResult.java` | 改动 +13/−1 | 第 9 组件 `budget` + 空值兜底 | 1985 / 52 |
| `web/ToolInvokeController.java` | 改动 +14/−1 | data 追加 3 键、拒绝文案尾追原因 | 3583 / 71 |
| `config/ToolProperties.java` | 改动 +37/−0 | 4 新键 + `requireValid()` 调 Policy | 5378 / 103 |
| `tool-catalog/tool-catalog.json` | 改动 1 行 | `module` → `"D50/D50_TSAID"` | 16240 / 154 |

合计（含 5 个测试件）：9 件主码/资源 + 5 件测试 = 14 件、184369 B，全部 LF、无 BOM。

---

## 3 原理

### 3.1 为什么是三条轴，且顺序是 CHAIN → WINDOW → CONCURRENCY

三轴语义互斥、缺一不可：

| 轴 | 防的是 | 载体 | 判定手法（实测原文） |
|---|---|---|---|
| ① 链时 `CHAIN_BUDGET` | 同身份窗口内累计执行耗时不受控 | `WindowState.usedMillis` | **只判不计**：`chainUsed >= chainBudgetMillis` 即拒，不占次数、不占许可（L124） |
| ② 次数 `INVOCATION_WINDOW` | 同一身份高频重试 | `WindowState.issuedInvocations` | **先计后判**：`perTurn = ++window.issuedInvocations` 再比上限（L132）——被拒那次同样计入，`perTurn` 要能读出"第 N 次被拒" |
| ③ 并发 `CONCURRENCY` | 同时占用线程/连接 | `Semaphore` + `AtomicInteger active` | **带超时试取**：`tryAcquire(acquireWaitMillis)`，禁阻塞 `acquire`（排队不吃执行预算）；取不到则回滚次数（L154） |

顺序理由（`ToolBudgetGuard#acquire`）：

1. 链时最先判——耗时是**已发生的事实**，最廉价，且一旦耗尽，后两轴再判也不会有新信息；
2. 次数轴次之——它需要读时钟做窗口滚动，比纯算术贵；
3. 并发轴最后——`tryAcquire` 会**真的占用许可**，若放在前，被前两轴拒绝时还得回滚，
   回滚窗口计数与释放许可是两套动作，最容易写错（本轮就修出一次这类缺陷，见 §3.6）。

### 3.2 身份轴口径与"链"的真实含义

```java
// ToolBudgetGuard.java:260
private static String currentIdentityKey() {
    // 取服务端可信身份上下文；无身份时归入稳定键，保证 fail-closed 下仍可计数
}
```

窗口键 = `(tenantId, userId)` 的组合串。这是**"一轮"的服务端近似**，不是真轮次：

- 优点：零外部依赖（不建表、不引缓存），纯内存 `ConcurrentHashMap<String, WindowState>`；
- 代价：同一身份的**多次独立 HTTP 请求会累计**，窗口到期才清零。真实一轮需要会话态存储 → D51 根治项。
- `WindowState` 用 `synchronized` 三法（`issued()` / `usedMillis()` / 内部推进）保证同身份串行读改；
  跨身份由 map 分片天然隔离。

### 3.3 许可取得点与判定顺序的冲突（裁决 D50-13）

任务书 §7.2-② 要求"在 G2 之后、G3 之前取得许可"；§5.3-②/②B-4 要求"四门之后判定，且权限拒绝优先于预算拒绝"。
两条字面冲突。取**可验收**那条落地：

```java
// ToolInvokeService.java:160（节选）
return invokeAfterPermit(request, spec, toolName, traceId, requestId, started, lease);
```

- **取**在 G2 后（提前占位，避免权限门耗时挤占并发窗口）；
- **判**在 G3 后：G3 任一拒绝走既有 `denied()` 出口，此时 `Lease` 只 release、不出预算码；
- G3 全通过后才看 `!lease.admitted()` → 出预算拒。
- 这样"越权优先于越预算"可被 `T-B3-5`/`b5_*` 直接断言，且 `finally` 单点 release 保证许可不泄漏。

### 3.4 预算闸为什么不进容器（裁决 D50-14）

A4 把"可改既有主码"硬上限设为 5 件，`ToolAssemblyConfiguration` 不在名额内。
若把闸声明为 `@Bean`，必须改装配文件 → 越权。改法：由**本轮新增**的自注册组件现场构造并挂载。

```java
// ToolRegistrationGuard.java:47-49
@Component
@ConditionalOnProperty(prefix = "app.tool", name = "enabled", havingValue = "true")
public final class ToolRegistrationGuard implements SmartInitializingSingleton {
```

`afterSingletonsInstantiated()` 内：`new ToolBudgetGuard(properties)` → `service.attachBudgetGuard(guard)` →
`verify(...)` → 打印 `tool_registration_guard_ok`。
用 `SmartInitializingSingleton` 而非 `@PostConstruct`，是因为要等**全部**单例就绪后再比对名集，
避免装配顺序造成的假不一致；`ObjectProvider<ToolInvokeService>` 取实例，兼容 `app.tool.enabled=false` 时该 Bean 缺席。

### 3.5 三键为什么只出现在成功态

既有事实：`Result.fail(4001, msg)` **丢弃 data**。因此：

- 成功态：data 从 8 键变 11 键（`budgetUsed` / `budgetLimit` / `perTurn`）；
- 拒绝态：`data=null`，预算原因只能进 message 尾部（`ToolInvokeController.java:68` 尾追 `denyMessage()`）；
- 曾考虑加第 12 键 `budgetGate` → 会破④B"越权响应零变化"的既有断言，撤掉；闸名只进文案。

字段口径（裁决 D50-17，唯一不自相矛盾的写法）：

| 态 | `budgetUsed` / `budgetLimit` | `perTurn` |
|---|---|---|
| 放行 | **并发轴**（`active` / `maxConcurrent`，唯一瞬时量） | 本身份窗口已计次数 |
| 预算拒 | **触闸那一轴**（哪条轴拒就报哪条） | 同上（已回滚则报回滚后值） |
| 链时相关 | 链时走 `chainUsedMillis`，不占 `budgetUsed` | — |

### 3.6 修出的两个真实主码缺陷

1. **决策与窗口态自相矛盾**：并发轴拒绝时 `rollbackCount(window)` 已把窗口计数减回，
   但决策里仍上报回滚前的 `perTurn` → 台账与响应给出"已用 N 次却被拒"而 N 与实际窗口不符。
   改法：`rollbackCount` 返回布尔，决策上报回滚后的值（`ToolBudgetGuard.java:232`）。
2. **链时未收紧单次等待**：链预算只剩 300 ms 时，单次 `Future.get` 仍按 `timeout-millis=3000` 等，
   导致"链耗尽"永远不会真正触发，只表现为单次超时——归因被洗。改法：

```java
// ToolInvokeService.java:322
private static int effectiveWaitMillis(int declaredTimeoutMillis, ToolBudgetDecision decision)
```

   不参与收紧的三种情形：`decision == NOT_EVALUATED`、`chainBudgetMillis <= 0`、剩余预算 ≥ 声明超时；
   收紧后有**下限 1 ms**（防 `get(0)` 语义变成"不等"而误判超时）。
   响应面 `timeoutMillis` 仍报声明值（data 键数禁增，D50-16），收紧生效性以 `elapsedMillis` 取证。

### 3.7 台账归因真实性（裁决 D50-18 / D50-20）

预算拒分支的 `permissionDecision` 原写 `"DENY"`——但该分支意味着 G3 已放行，
写 DENY 等于在审计件里谎报一次越权事件（违 H0-1）→ 改 `"ALLOW"`（`ToolInvokeService.java:212`）。
另有一处**登记不修**：端口未装配走既有 `denied()` 出口恒写 `DENY`，即便 G3 已通过（`D50-20`）。
该行为属前代遗留、与本轮需求无关，过不了 §9.0 相关性闸门，测试改为断言现行为并注明。

---

## 4 核心代码

### 4.1 阈值唯一源

```java
// ToolBudgetPolicy.java:38-64（节选）
public static final int  MAX_CONCURRENT_DEFAULT  = 8;      // 区间 1..16
public static final int  MAX_INVOCATIONS_DEFAULT = 16;     // 区间 1..256
public static final long WINDOW_MILLIS_DEFAULT   = 60_000L;// 区间 1_000..600_000
public static final long ACQUIRE_WAIT_MILLIS_DEFAULT = 250L;// 区间 0..2_000
public static final String BUDGET_REASON_CODE = "TOOL_TIMEOUT";
public static final String GATE_NONE = "NONE", GATE_CONCURRENCY = "CONCURRENCY",
        GATE_INVOCATION_WINDOW = "INVOCATION_WINDOW", GATE_CHAIN_BUDGET = "CHAIN_BUDGET";
```

`validate(5 参)` 的五条必抛（均为 `IllegalStateException`，码 `TOOL_CONFIG_INVALID`）：
四轴各自越界，外加交叉约束 **`acquireWaitMillis < timeoutMillis`**——
否则"等待许可"本身就能吃掉整个单次超时，超时归因必被洗。
默认值代入核对：`250 < 3000` 成立；窗口上限 600000 ms = 10 min；并发上限 16 = 线程池规模的实测口径。

### 4.2 判定载体

```java
// ToolBudgetDecision.java:35-45
public record ToolBudgetDecision(
        boolean admitted, String gate, int budgetUsed, int budgetLimit, int perTurn,
        int activeInvocations, int maxConcurrent,
        long chainUsedMillis, long chainBudgetMillis, boolean identityScoped) {
```

封闭性两条：

- `NOT_EVALUATED` = `admitted=true, gate=NONE, identityScoped=false`——"未判定"与"判定放行"在数据上可区分；
- `rejected()` 拒绝 `gate=NONE`：`if (GATE_NONE.equals(gate)) throw IllegalArgumentException`——
  不存在"说不出被哪条轴拒"的拒绝态。

### 4.3 三轴判定

```java
// ToolBudgetGuard.java:109-114
public Lease acquire() { ... }
public Lease acquire(String identityKey) { ... }
// 顺序：CHAIN_BUDGET -> INVOCATION_WINDOW（先计后判）-> CONCURRENCY（tryAcquire）
// 拒绝：回滚窗口计数 -> 置 rejectedTotal -> 返回 Lease(拒绝决策, 未持许可)
```

```java
// ToolBudgetGuard.java:171
public void release(Lease lease)   // 按 Lease.permitHeld 决定是否 release 许可；未持有则只清链态
```

时钟可注入（`LongSupplier clock`），使窗口滚动与链时耗尽在单测中可确定性复现：
`frozenClock()::get` 造"时间不动"、`steppingClock(step)` 造"每读推进 step"。

### 4.4 注册守卫

```java
// ToolRegistrationGuard.java:108
public static void verify(Set<String> catalogNames, Set<String> executorNames,
                          Map<String, Integer> annotated)   // 四条必抛
// L137 duplicateCount(Map)：统计 @Tool 重名（3 对同名属前代豁免，重名≠名集不等）
// L146 discoverToolAnnotatedNames()：反射 com.zl.d50.tool.adapter 包
```

`verify` 为**静态纯函数**，故 4 条变异臂可在无容器下逐条断言（`T-B1-2`），不必真把坏 Bean 塞进 Spring。

### 4.5 服务侧接线

```java
// ToolInvokeService.java:104  public void attachBudgetGuard(ToolBudgetGuard guard)
// ToolInvokeService.java:111  public Set<String> executorNames()          // 守卫比对用
// ToolInvokeService.java:484  public Duration chainBudget()               // 死配置转正的消费点
// ToolInvokeService.java:489/494 activeInvocations() / budgetRejectedTotal()  // 诊断面
```

同时删除 `activeTrace` 死字段（写入后无任何读取方）。`denied()` 的 switch 映射**逐字未动**，
保证四条权限码出口零变化。

---

## 5 执行流程

1. 请求进 `ToolInvokeController` → `POST /api/v1/tools/{name}/invoke`。
> 门号一律以代码注释为准（`ToolInvokeService.java:141/148/177/220`）：**G1＝参数门、G2＝风险门、
> G3＝权限门、G4＝端口装配与 dry-run**；catalog 名命中发生在 G1 之前，不占门号。

2. catalog 名命中工具规格（未命中 → `TOOL_ARGS_INVALID`，`ToolInvokeService.java:130-139`）。
3. G1 参数门：`validator.validate(toolName, args)`——未知字段 / null / required / oneOf(XOR) /
   类型·pattern·min·max / enum 逐条**累加不早退**；`maxArgLength` 逐 string 值比对，先于 maxLength/pattern。
   违规 → `denied(vr.code())`（`ToolInvokeService.java:142-146`）。
4. G2 风险门：`R3_WRITE_FORBIDDEN` 或 `DB_WRITE` → `TOOL_SIDE_EFFECT_FORBIDDEN`
   （结构上目录构造期已拒载，此处运行期双保险，L149-154）。
5. `budget.acquire()`（L158，**G2 之后、G3 之前**）：依序判链时 → 次数 → 并发，产出 `Lease`；
   **此刻不拒绝**，只记录判定结果。
6. G3 权限门：`AuthContextHolder` 取身份（null → `TOOL_DENIED_CONTEXT`）、`AccessGuard` 缺席同样拒、
   `guard.require()`、`query_ticket` 额外 `requireAdmin()`、`get_device_status` 走 `deviceVisible`
   scope 判定（L178-206）。任一拒绝 → 走既有权限码出口，`finally` 只归还许可，预算判定不参与。
7. 四门全通过后看 `lease.admitted()`：false → `finishSpecless(..., DENIED, TOOL_TIMEOUT, "ALLOW")`（L211-218）。
8. G4：端口装配与 dry-run——`executors.get(name)` 为 null → `TOOL_DATA_UNAVAILABLE`
   （走既有 `denied()`，即 D50-20 登记项）；`dryRun` → 不执行端口但**照常计次计时**（L221-232）。
8. `effectiveWaitMillis` 按链时剩余收紧实际等待 → 执行器（端口层 `?` 参数化）→ `Future.get(wait)`。
9. `maxItems=5` 裁剪，`truncated`/`returnedCount` 如实回显（非静默丢弃）。
10. `finally` 单点 `guard.release(lease)` → 台账落 21 列（无预算键外溢）→ 响应 data 11 键。

---

## 6 配置

`ToolProperties`（`@ConfigurationProperties(prefix = "app.tool")`）本轮新增 4 键，
默认值全部取自 `ToolBudgetPolicy`，即"**默认值即口径**"（前代 javadoc 冻结约定）：

| 配置键 | 默认 | 合法区间 | 语义 |
|---|---|---|---|
| `app.tool.max-concurrent-invocations` | 8 | 1..16 | 全局在途调用数（`Semaphore` 许可数） |
| `app.tool.max-invocations-per-window` | 16 | 1..256 | 同一身份窗口内累计调用次数 |
| `app.tool.invocation-window-millis` | 60000 | 1000..600000 | 滚动窗口（"一轮"的服务端近似） |
| `app.tool.invocation-acquire-wait-millis` | 250 | 0..2000 | 等许可的上限，须严格 < `timeout-millis` |
| `app.tool.chain-budget-millis`（既有键，本轮转正） | 10000 | 1..10000 | 同身份窗口内链耗时预算 |

装配事实（实测）：

- **主 `src/main/resources/application.yml` 不含任何 `app.tool` 段**（全文件 "tool" 零命中）；
  工具面默认值来自 `ToolProperties` 字段初值，`@ConditionalOnProperty(havingValue="true")` 在键缺席时**不成立** →
  默认 fail-closed。故 A5"主 yml 恒 false"的准确表述是"**主 yml 无该段，等效 false**"（登记 R-05）。
- `app.tool.enabled=true` 出现在 `src/test/resources/application-tool.yml:36`（**测试资源**，非主资源），
  含 `chain-budget-millis: 10000`（L39，既有键无消费点的历史来源）。该 profile 同时把
  pgvector / two / hybrid / rerank 全置 false，避开前代记录的 O-07 缺陷组合。
- 本轮未改任何 yml（A4 名额只用于代码件）。

启动校验位置：`ToolProperties#requireValid` L50-65 → 先校 `chainBudgetMillis`，再调
`ToolBudgetPolicy.validate(5)`；范式对齐 `RerankProperties.requireValid`。

---

## 7 验证

命令与逐族结果见 `docs/evidence/D50/verify/test-summary-R01.md`；此处只给口径。

```powershell
# PowerShell 7
$env:JAVA_HOME='D:\SoftwareInstall\JDK\JDK21'
mvn -o -f "E:\AI\project\AI-Learning-two-lp\M4-Java-ds\D50\D50_TSAID\pom.xml" test `
  '-Dsurefire.spring.profile=tool'
```

| 层次 | 例数 | 判据 |
|---|---|---|
| Phase 0 缺陷前置 | 7（先 5 红） | 红必须是**主码缺陷**而非测试写错，故留 2 绿锚 |
| 契约/注册一致性 | 12 | schema↔catalog 双向等集 + 三方名集 + 封闭集 12/7/3/4 |
| 预算三轴 | 21 + R02 补 2 = 23 | 每轴均有放行/触闸/回滚/归因四臂；T-B7-1/2 锁身份条目生命周期 |
| 输入防御交叉 | 30 | 四维负向 + 四码不互洗 + 台账闭合 |

静态 `@Test` 计数 7+12+23+30=72 与 surefire `run` 逐类相等（防"漏跑当通过"）。
冒烟取证见 `docs/evidence/D50/cases/smoke-catalog-v6.md`。

---

## 8 注意事项与风险

1. **`Result.fail` 丢 data** 是既有语义，决定了预算三键不可能出现在拒绝态；
   若将来要"拒绝态带预算明细"，必须同时改响应契约与 ④B 断言，属跨代变更。
2. **预算闸非轮次轴**：跨请求累计。压测或真实多轮 Agent 下，16 次/60 s 是**身份级**配额，
   不是"每轮 16 次"。
3. **并发闸是全局**：无租户配额，单身份可占满 8 许可 → 饥饿面（见安全报告 §6）。
4. **`TOOL_TIMEOUT` 复用**：预算拒与真超时同码（禁新增 reasonCode 的约束下的取舍），
   区分依赖台账 `reasonCode` 之外的 `status`+message；日志检索时勿按码二分。
5. **时钟注入仅测试可见**：生产走 `System.currentTimeMillis()`，窗口推进依赖单调读取假设，
   系统时钟回拨会让窗口提前/延后一个差值（未做 monotonic 时钟，因 `nanoTime` 与墙钟混用更危险）。
6. **`verify` 四条必抛只在启动期生效**：`app.tool.enabled=false` 时守卫不建，名集漂移不会被发现。
7. **台账是被 git 跟踪的文件**：冒烟即产生真实写入（本轮 +3 行），跑测试前须预期工作区变脏。
8. **身份条目有生命周期**（R02 整改 D50-R2-01）：`windows` 现为惰性驱逐，每窗口周期至多全表扫一次；
   在册数上界＝窗口期内活跃身份数，超 `MAX_TRACKED_IDENTITIES=4096` 强制扫。若真实负载确有 >4096 并发活跃身份，
   驱逐不生效（全是活跃条目），此时须转分布式计数而非调大常量。
9. **`ToolStatus` 是 7 不是 6**、`RiskLevel`/`SideEffect` 是 3/4 不是 2/3：
   前代留痕与长期记忆均有错值，本轮已在 `scan` 件登记（R-02/R-04），以原文为准。
---
---

## 追加｜R02-b 勘误与配套件索引

1. 本件 §3.4「A4 把可改既有主码硬上限设为 5 件」应为 **A1**；§6「本轮未改任何 yml（A4 名额只用于代码件）」应为
   **A1 范围**——A4 专指 `tool-catalog.json` 的 `module` 单行（任务书 §11 L426-437 权威，全表见 D50-04 §3）。
   裁决 D50-14 的动机不受影响：`ToolAssemblyConfiguration` 确实不在 A1 的 5 件清单内。
2. 门号基准补一条硬证据：catalog `policy.gates` 原文即
   `G1_ARGUMENT / G2_RISK / G3_PERMISSION / G4_SIDE_EFFECT_AND_BUDGET`，与代码注释及本件 §5 三方一致。
3. 配套件（本轮补齐）：`D50-04_项目迭代全量信息与操作.md`（任务书 ④ 文档 1）、
   `D50-05_技术说明与操作实践指南.md`（文档 2）。本件继续只承担"设计与原理"。
