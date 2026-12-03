# D50 Phase 0 缺陷前置留痕（G-0，先红后修）

判据：任务书 §8.4-G-0 要求四项缺陷**先跑红再转绿**——D-02 残留、`chainBudget` 消费点 0、
`activeTrace` 0 引用、无并发闸。测试件 `src/test/java/com/zl/d50/tool/ToolBaselineDefectTest.java`。

## 1 红基线（改码前）

```powershell
# PowerShell 7
mvn -o -f "$two\D50\D50_TSAID\pom.xml" test '-Dtest=ToolBaselineDefectTest' '-Dsurefire.spring.profile=tool'
```

实测（`logs/mvn-phase0-red.log`）：**Tests run: 7, Failures: 5, Errors: 0**

| 用例 | 断言 | 红因（真实缺陷） |
|---|---|---|
| P0-1 | catalog `module` == `D50/D50_TSAID` | 残留 `D50/D50_ROQOSPI`（A2 授权 1 行） |
| P0-1b | `src/main` 内 `ROQOSPI` 命中归零 | 同上，跨代词面残留 |
| P0-2 | `service.chainBudget()` == 配置 7000 | 声明了 `chainBudgetMillis` 但**消费点 0**（写死常量） |
| P0-3 | `activeTrace` 字段已删 | 死字段在场（唯一命中＝声明行） |
| P0-4 | `ToolInvokeService` 持有预算闸 | 三上限闸整体缺席（`Semaphore/perTurn/maxConcurrent` 全仓 0 命中） |
| 绿锚×2 | catalog↔`@Tool`↔executors 名集等集 | 骨架本已正确，作对照防"全红=测试写错" |

## 2 红件自身暴露的一个缺陷（守卫带病）

残留扫描最初覆盖 `src` 全树，命中**测试件自己携带的 `ROQOSPI` 字面量 4 处** → 守卫误报且不可满足。
处置：扫描范围收窄至 `src/main`。与 D48 的 D-17「守卫自身带病」同源教训第二次复现，
故本轮把"守卫作用域必须先于断言内容确定"写进技术文档注意事项。

## 3 转绿

改码后复跑（`logs/mvn-phase0-green.log`）：**Tests run: 7, Failures: 0, Errors: 0，BUILD SUCCESS**。
该 7 例始终包含在后续全量 70 例内（未删用例，防"修完就撤红件"）。

## 4 与门禁对照

| 门禁 | 结果 |
|---|---|
| G-0 缺陷前置 | **PASS**（5 红 → 7 绿，日志双份在案） |
| G-4 契约闭合 | PASS（`T-B4` 封闭集 12/7/3/4；`①A-2/4/5/6` schema↔catalog 双向等集；`T-A2-6/b5` module 纠正后 JSON 可解析） |
---
## 追加｜R02-b 勘误

本件表格「残留 `D50/D50_ROQOSPI`（A2 授权 1 行）」中字母应为 **A4**（catalog `module` 单行纠正）；
A2＝新增 4 个 Java 件。先红/转绿事实与例数（7 例中 5 红）不变。
