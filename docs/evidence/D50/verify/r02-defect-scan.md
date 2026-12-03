# D50 R02 缺陷扫描记录（整改前置）

作用域：本轮 14 件源码/资源 + 10 件留痕与文档，共 38 件、242358 字符（实测拼接）。
时间：2026-12-03｜mvn R02 额度起始。

## 1 扫描清单与判定

| # | 扫描项 | 手法 | 命中 | 判定 |
|---|---|---|---|---|
| 1 | `windows` 表生命周期 | 通读 `ToolBudgetGuard.java` L87/245-257 | 只 `putIfAbsent` + 原地重置，**无删除路径** | **真缺陷 D50-R2-01** → 已整改 |
| 2 | `requireValid()` 是否真被调 | 全仓 `Select-String requireValid`（19 处） | `ToolAssemblyConfiguration.java:78` 调用在案；测试侧 `ToolBudgetGateTest:60` | **无缺陷**（前代已接线），但注释表述需修 → R-05 |
| 3 | `release` 覆盖面 | 读 L158-164 | `try { invokeAfterPermit } finally { release }` 单点，acquire 前的 3 条拒径均 `NOT_EVALUATED` 且未取许可 | **无缺陷** |
| 4 | 未登录是否烧配额 | 读 `currentIdentityKey` L259-266 + `acquire` L116 | `window == null` → 次数/链时轴不参与 | **无缺陷**（与设计一致），但文档曾误写"归入稳定键"→ 已回改 |
| 5 | 时钟回拨 | 读 L182 `Math.max(0L, …)`、L250 差值判定 | 负耗时被钳 0；回拨时窗口不滚动（延迟到期） | 观察项，不改（墙钟换 monotonic 风险更大） |
| 6 | `active` 负数纠偏 | 读 L176-179 `active.set(0)` | 仅在调用方漏配对时触发；纠偏方向＝低估在途 | 观察项；`T-B6-6` 已锁幂等 |
| 7 | 链时跨窗口累加 | 读 L180-185（用 `lease.window()` 引用累加） | 期间滚动 → 耗时落进新窗口 → 链时**高估** | 观察项（方向＝误拒不漏放，安全）→ 记入安全 §6-6 |
| 8 | 权限拒绝是否计次 | 读 L158 vs L178-206 | `acquire` 早于 G3 → `DENIED_ROLE/SCOPE` 同样占 `perTurn` | 观察项（有意取舍）→ 记入安全 §6-7 |
| 9 | 测试 ThreadLocal 卫生 | 逐文件计 `signIn` / `signOut` / `@AfterEach` | Defect 0/0/0、Budget 21/4/1、InputDefense 25/2/1、Schema 4/2/1，三类均有 `@AfterEach → ToolTestKit.signOut() → AuthContextHolder.clear()` | **无缺陷** |
| 10 | 测试线程池泄漏 | 计 `Executors.new*` 与关闭 | `ToolBudgetGateTest:204` 为 `try (ExecutorService pool = …)` 自动关闭 | **无缺陷**（首轮 `\.shutdown` 正则漏匹配 try-with-resources，属度量口径问题） |
| 11 | 跨仓禁词 | `ToolOutcome`/`AI-Learning-one`/`one线`/`D45 冻结件`/`D49_TSAID`/`D48_` 逐词 `Matches.Count` | **全 0** | 干净（L0 红线合规） |
| 12 | 前代词面残留 | `ROQOSPI` 全件扫描 | 10 处，逐条核：测试件 5 处为缺陷断言字面量（`P0-1/P0-1b`）、文档 5 处为对 HEAD 残留的描述；**`src/main` 内 0** | 合法（正是 P0-1b 的断言对象） |
| 13 | 裸裁决编号歧义 | `(?<!D50-)\bD-(13..20)\b` 逐件 | 代码 19 处：前代件 15 处（spare/table，不动）+ 本轮件 4 处（2 处为前代引用注释、1 处为解释性括注、1 处需消歧） | **真缺陷 D50-R2-03** → `ToolBaselineDefectTest:71` 已改为"前代 D48 的 D-17" |
| 14 | 文档↔代码门号 | 逐行对 `ToolInvokeService` 注释 L141/148/177/220 | 文档把 G1 写成"catalog 命中"、G2 写成"端口装配"、G4 写成"参数校验器" | **真缺陷 D50-R2-02** → D50-01 §2/§5 与安全 §1 已回改 |
| 15 | 留痕件一致性 | 交叉比对 scan / D50-02 / state | scan 件缺 R-05；D50-02 命令序号与成本账 seq 无映射 | **真缺陷 D50-R2-04 / D50-R2-05** → 本件与 append 补齐 |
| 16 | 自查产出物语法 | 文档写入后复检 mermaid 闭合 | 发现 `G4 --> EXEC[…）"` 圆括号误替方括号 | **真缺陷 D50-R2-06** → 已修；复核 `[=20 ]=20`、双引号 40（偶）、围栏闭合 |

## 2 笔误族扫描：宽正则误报率（必须记住的口径）

| 形态正则 | 宽口径命中 | 精确口径 | 真命中 |
|---|---|---|---|
| `:\s+[A-Za-z0-9]` | 167 | 限 Spring 占位符 `\$\{[^}]*\s[^}:]*[:}]` | **0** |
| `/\s+D50` | 6 | 先剥行注释再判 | **0**（6 处全是 `// D50…` 的第二个斜杠） |
| `[:：]{2,}` | 32 | 排除 Java 方法引用 `::` | **0**（全为 `frozenClock()::get` 等） |
| `）\s+` | 216 | 仅对代码/yml 适用 | **0**（全为 Markdown prose） |
| 连续双空格 | 10 | 逐条看 | 0 缺陷（表格对齐） |
| 标识符被切断 `\bTool[A-Za-z]* [A-Z][a-z]+` | 2 | 看上下文 | 0 缺陷（`ToolProperties Bean` 中文表述） |
| 占位符前导空格 / 空括号连写 / 尾随空格 | 0 | — | 0 ✓ |

**结论**：宽正则命中数与缺陷数之间没有可比性。本轮 8 个形态里 6 个是纯误报，
若直接引用宽口径会虚报 431 处"笔误"。正确手法＝形态限定（作用域 + 语法上下文）后逐条看。
这与 R-03（`@($null).Count==1`）、`?` 计数（三元污染）同属一类错误：**度量口径未对齐语义就下结论**。

## 3 整改后的验证

```powershell
mvn -o -f "$two\D50\D50_TSAID\pom.xml" test '-Dsurefire.spring.profile=tool'
```

`logs/mvn-full-test-R02-remediation.log`：**Tests run: 72, Failures: 0, Errors: 0, Skipped: 0｜BUILD SUCCESS｜59.654 s**
逐类：Defect 7（0.970 s）／BudgetGate **23**（3.953 s，含新增 `b7_1`/`b7_2`）／InputDefense 30（2.967 s）／SchemaContract 12（0.337 s）
静态 `@Test` 复核 7+23+30+12 = 72，与 surefire run 逐类相等。

首轮即绿（0 失败），说明驱逐改动未触碰既有 21 例的任一断言——含 `b6_6` 对 `trackedIdentities()==3` 的在册数断言
（该例用冻结时钟，idle 恒 0 → sweep 不可驱逐，语义不受影响，已实测确认）。