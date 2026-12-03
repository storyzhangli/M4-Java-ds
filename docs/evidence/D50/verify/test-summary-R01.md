# D50 测试汇总与逐族对账（R01）

## 1 最终结果

```powershell
mvn -o -f "$two\D50\D50_TSAID\pom.xml" test '-Dsurefire.spring.profile=tool'
```

`logs/mvn-full-test-R02.log`：**Tests run: 70, Failures: 0, Errors: 0, Skipped: 0｜BUILD SUCCESS**

| 测试类 | 静态 `@Test` | surefire run | 一致 |
|---|---|---|---|
| ToolBaselineDefectTest | 7 | 7 | 是 |
| ToolSchemaContractAlignmentTest | 12 | 12 | 是 |
| ToolBudgetGateTest | 21 | 21 | 是 |
| ToolInputDefenseCrossTest | 30 | 30 | 是 |
| ToolTestKit（基座） | 0 | 不产 run | 是 |
| **合计** | **70** | **70** | **是** |

**收尾确认（第 10 次 mvn）**：`logs/mvn-full-test-R03-confirm.log` → Tests run: 70, Failures: 0, Errors: 0, Skipped: 0｜BUILD SUCCESS｜43.152 s，逐类仍为 7 / 21 / 30 / 12，确认换行归一与裁决编号改名（仅注释）后的最终字节态。

静态计数命令（逐文件，禁 `@(管道|Measure-Object).Count`）：
`@(Select-String -LiteralPath <file> -Pattern '^\s*@Test\b').Count`

## 2 逐族对账（任务书 §8.2 预算 66）

| 族 | 预算 | 实际独立例 | 承载位置 | 偏差 |
|---|---|---|---|---|
| T-B1 名集等集+负向拒载 | 6 | **2** | `a1` 等集；`b1` 四变异臂合一 | **-4（压缩）** |
| T-B2 同名重复豁免守卫 | 5 | **0** | `b1` 的 duplicates 臂 + `a1` 反射面（9 声明/6 名/3 对） | **-5（并入 T-B1）** |
| T-A1 缺字段 | 5 | **2** | `a3`（六工具 required 等集 + 2 真调用拒）；`b3` 维度3 | **-3（压缩）** |
| T-A2 超长 | 6 | **7** | InputDefense 6 + schema `a7`（D-09 张力钉死） | +1 |
| T-A3 非法枚举 | 5 | 5 | InputDefense `a3_1..a3_5` | 0 |
| T-A4 注入字符串 | 8 | 8 | InputDefense `a4_1..a4_8` | 0 |
| T-B3 调用次数上限 | 5 | 5 | BudgetGate `b3_1..b3_5` | 0 |
| T-B4 并发上限 | 5 | 5 | BudgetGate `b4_1..b4_5` | 0 |
| T-B5 链总耗时 | 5 | 5 | BudgetGate `b5_1..b5_5` | 0 |
| T-B6 重复工具调用 | 5 | **6** | BudgetGate `b6_1..b6_5` + `b6_6`（Lease 幂等，补充） | +1 |
| T-X1 四码不互洗 | 6 | 6 | InputDefense `x1_1..x1_6` | 0 |
| T-X2 KP09 判别式 | 2 | 2 | InputDefense `x2_1..x2_2` | 0 |
| T-X3 台账闭合 | 3 | 3 | InputDefense `x3_1..x3_3` | 0 |
| **表内合计** | **66** | **55** | | **-11** |
| G-0 缺陷前置（§8.4，表外） | — | 7 | BaselineDefect 7 | +7 |
| 需求① 契约一致性（表外） | — | 8 | `a2/a4/a5/a6/b2/b4/b5` + `b3`(八维合一) | +8 |
| **总落数** | | **70** | | 净 +4 |

**解释（禁改表凑数）**：预算表把"注册一致性/契约等集"拆进 T-B1/T-B2/T-A1 共 16 例，
执行轮改以**断言密度**承载：`b1` 一个方法内跑满 4 条变异臂、`a3` 一个方法内跑满 6 工具等集 + 2 真调用，
同时把节省下的例额投到 §8.2 未列、但 §1 需求①直接要求的**契约一致性族**（8 例）。
断言点覆盖 13/16，独立例数 3/16——该差值如实登记，R02 计划把 T-B1/T-B2/T-A1 拆到逐例（+13 例）。

## 3 从红到绿的六处失败史（R01 首轮全量）

首轮 `logs/mvn-full-test-R01.log`：**Tests run 70, Failures 6**。逐条归因（含责任侧）：

| 失败 | 归因 | 责任侧 |
|---|---|---|
| `a4_oneOfGroups…` expected 4 got 3 | 留痕件 F13 因 `@($null).Count==1` 虚报"6 工具各 1 组"；真值 3 | 任务书留痕件（见 scan 件 R-03） |
| `b2_…` 拒绝态 data 非 null | 测试选错样本：admin + 合法 args 走成功态，本就不是拒绝 | 测试自身 |
| `a4_4_…` `DV-1=1` 期望 ok | 等号不在 `[A-Za-z0-9._:-]` 内，pattern 正确拦截；测试假设错 | 测试自身 |
| `x1_3_…` expected TIMEOUT got DENIED | 漏 `signIn`：无身份先被 G3 拒成 DENIED_CONTEXT，测不到超时轴 | 测试自身 |
| `x2_1_…` elapsed 不在区间 | 同上漏 `signIn`，且区间假设按未收紧的 3 s 算 | 测试自身 |
| `x1_5_…` permissionDecision expected ALLOW | 端口未装配走既有 `denied()` 出口恒写 DENY（前代遗留，§9.0 相关性闸门内不改） | 契约口径，登记 D50-20 |

另两处口径修正（首轮前即发现，见 D50-17/D50-18）：

- **D50-17**：放行态 `budgetUsed/budgetLimit` 报**并发轴**（唯一瞬时量），只有拒绝态才由**触闸那一轴**占用该对字段；
  次数走 `perTurn`，链时走 `chainUsedMillis`。测试首轮按"触闸轴"假设断言 → 8≠3 而红，据此把口径写死。
- **D50-18**：预算拒分支原写 `permissionDecision="DENY"`，但该分支 G3 已放行 → 台账谎报越权事件，改 `"ALLOW"`；
  预算拒由 `status=DENIED + reasonCode=TOOL_TIMEOUT` 表达（H0-1 归因真实性）。

## 4 三轮编译期缺陷（未计入失败，属主码问题）

1. `ToolBudgetGuard` 并发拒时先回滚窗口计数、后仍上报回滚前的 `perTurn` → 决策与窗口态自相矛盾；
   改为上报回滚后的值（`rollbackCount` 返回布尔）。
2. `ToolInvokeService` 单次等待未随链时剩余预算收紧 → 补 `effectiveWaitMillis`（T-B5-2）。
3. 残留扫描作用域含测试树自身 → 收窄 `src/main`（见 defect-first 件 §2）。
---
## 追加｜R02 差值指针

本件表格为 **R01 时点事实**（`ToolBudgetGateTest` 21 例、全量 70 例），按"L0 证据只追加"不回改。
R02 新增 `b7_1/b7_2` 后为 **23 例 / 全量 72 例**，差值记录见 `r02-defect-scan.md` §3 与 `D50-03_…§6`。
