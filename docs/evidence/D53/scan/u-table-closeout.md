# D53 · §16 附「未取证项」结案表（A1 补做，全部实测）

| 编号 | 未取证内容 | 取证方法 | 结论 |
|---|---|---|---|
| **U1** | `ResultCode` 枚数（记忆 22 vs 现文 23） | 去 javadoc 逐行读原文，末位行 `SYSTEM_ERROR(5000, ...)` 带 `;` 终止 | 常量名 **23 枚**；正则法产 **24**（含构造器行 `ResultCode(Integer code, String msg)`，死路 2 形态③第 3 次复现）→ 最终以 T7 族 `values().length` 运行时定案 |
| **U2** | 工具面若复用 spring-retry 的传递来源 | `mvn -o dependency:tree` 两次留痕（全量 + `-Dincludes=:*retry*`） | `spring-ai-starter-model-deepseek:1.1.8` → `spring-ai-autoconfigure-retry:1.1.8` → `spring-ai-retry:1.1.8` → **`org.springframework.retry:spring-retry:2.0.13`（compile）**；全仓 pom 无一处直接声明 → **坐实 F24 裁决**：工具面纯 JDK 实现，不把未声明依赖扩到第二个子域 |
| **U3** | D53(432) vs D52(418) 主源文件集合差 | `git diff --name-status af560b7..8cfa00e`（D52 骨架 → D53 骨架） | 该提交 **A=533 / M=10 / D=0**：其中 D53 路径新增 **432 件主源 + 5 件测试资源**（**测试 java 仍为 0** → 断代第 4 次复现）；另有 **63 件新增落在 D52 路径**（`tool/approval/*`、`tool/audit/TicketApproval*` 等 D52 审批面）与 **10 件修改**（`.gitignore` + 9 件 D52 主源/yml/matrix）→ **骨架提交跨代改动前代件**，故 D52 的 418 并非当前 D52 实际件数，两代数字不可直接相减 |
| **U4** | `ToolProperties` 是否有 retry 预留字段/注释 | 199 行全文读 | **无任何 retry 预留** → F39「新增三键为纯新增，不与既有键名冲突」成立 |
| **U5** | `release()` 内链时累加与 permit 归还的精确顺序 | `config\ToolBudgetGuard.java` L182-198 逐行读 | 顺序＝① L186 `permits.release()` → ② L187 `active.decrementAndGet()`（L188-190 负值纠偏）→ ③ L192-197 `window.usedMillis += clock - startedAt`；幂等入口 L183 `!permitHeld` 直接 return → **先归还许可、后累计链时**，重试环多次 attempt 共用单 Lease 时释放次数必须恰为 1（本代 A4 硬约束，T4/T7 断言） |
| **U6** | 全仓 14 处 `react` 词面是否全为 `reactor` | 逐命中取后 8 字符判前缀 | **9 处 = `reactor`，5 处 = `reactive`**（`web.reactive.function.client.WebClient` / `ReactorClientHttpConnector`，共 5 行 import，分布于 `DeepSeekChatModelConfiguration`、`ModelCallConfiguration`×2、`ModelFailureClassifier`×2）→ **无一处为 Agent 循环语义**；`ReAct` 词面仅 1 处＝`ToolBudgetPolicy.java:20` 注释（建议区间说明）；`maxIterations`/`max-iterations` 主源 **0 命中** → **裁决四「本仓无循环执行体」结论加固成立** |
| **U7** | D52 `evidence/scan/` 为 0 件的原因（未做 vs 未落盘） | 查 D52 交付件 | `docs/evidence/D52/` 实存 `test/startup/db/verify/iteration_records`，`scan` 目录不存在 → 无法从证据面判定；D52 自身验收件亦无相关说明 → **仍为未决**，本代不代为结论，仅如实记「无法确认」 |
| **U8** | 工具面 `ToolStatus.ERROR` 的实际产出路径 | `ToolInvokeService` 逐点定位 | 三处：L307（`ExecutionException` 非 `AUTH_`/非 `DataUnavailableException` 兜底）、L312（`InterruptedException`）、L395（`denied()` 码→态 switch 的 `default -> ToolStatus.ERROR`）→ T5「异常 → ERROR」映射可稳定复现 |
| **U9** | catalog `policy.retryPolicy=NONE` 是否有代码消费点 | 全 `src\main` 词面扫描（java/json/yml） | **无消费点**：`retryPolicy` 词面仅出现在 `tool-catalog.json`(1) 与 `permission-side-effect-matrix.json`(8)，Java 侧 `ToolCatalog`/`ToolDefinitionSpec`（18 组件）均无该字段读取 → 与 D51 的 `chainBudgetMillis` 死配置同型（声明未接线），本代申报为遗留，**不擅自接线**（改 catalog 属 L1） |

## 附：matrix 面新发现（任务书未覆盖）

`permission-side-effect-matrix.json` 实测 **32036 B / 241 行 / matrixVersion v7 / catalogVersion v7 / rows 7 / testCases 32（T-P1..T-P32）/ columnOrder 20 列 / `retryPolicy` 键 8 处**，逐行值形如 `"不重试"`、L26 `"不重试（超时记 TOOL_TIMEOUT，禁吞成 EMPTY）"`、L183（D51 写面）为长文「不重试——且禁调用方自动重放：超时后写可能已落库…」。

→ 这构成本代 R1-b「新增有限重试」的**契约文本约束面**：若默认开启重试即与在册 matrix 矛盾。处置见 `baseline.md` §5 D53-A01（`max-attempts` 默认 1 + 一致性断言）。

## 勘误（追加节，R01 收尾轮现场复测；§1–§2 原文一字未改）

| 编号 | 原述（§2 L17 / §1 L13） | 现场复测 | 处置 |
|---|---|---|---|
| **E-01** | 「`retryPolicy` 词面仅出现在 `tool-catalog.json`(1) 与 `permission-side-effect-matrix.json`(**8**)」及「`retryPolicy` **键 8 处**」 | matrix 词面命中 **8** 处＝L5/26/52/78/103/129/154/183；其中**结构键只有 7 处**（每行工具一枚），**L5 是 `columnOrder` 数组元素**而非键 | 计数结论「Java 侧零消费点」**不变且更强**：无论按 8 还是 7，全部命中都在 JSON 文本面，Java 侧 `ToolCatalog`/`ToolDefinitionSpec` 依旧零读取。仅"键 8 处"这一措辞需按 7 校正 |
| **E-02** | 「rows 7 / testCases 32（T-P1..T-P32）/ columnOrder 20 列」 | 本轮现场复测：rows=7（结构键 7 处同名印证）、`T-P\d+` 命中 32、columnOrder 数组含 `retryPolicy` 一名 | **成立**，无需更正；此列列出是为让 E-01 的 8→7 判定可复核 |

取证命令与输出同 `baseline.md` §8 E-01（同一轮、同一份文件、同一条 `Select-String`）。