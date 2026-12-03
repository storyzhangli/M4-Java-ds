# D50 迭代状态件｜轮次 R02

仓库：two 线 `E:\AI\project\AI-Learning-two-lp\M4-Java-ds`｜模块 `D50/D50_TSAID`｜日期 2026-12-03
HEAD `186a3a9`（15 条提交，**未 commit**：A7 未授权）｜mvn 全局序 11（R01 用满 10，R02 新额度用 1）
本件为状态快照；**下一轮只读本件 + 当代任务书即可开工**。

## 1 R02 定位

R01 已交付"落码 + 70 例全绿 + 冒烟 + 四件套"。R02 按指令做**缺陷扫描与整改**：只读扫描 → 定级 → 整改 → 全量复跑 → 留痕/文档同步。
R02 不新增功能，不扩契约；改动全部指向扫描发现的真实缺陷。

## 2 结果快照

| 项 | 值 | 口径 |
|---|---|---|
| 测试总数 | **72**（R01 70 + R02 2） | 静态 `@Test` 7+23+30+12，与 surefire run 逐类相等 |
| 全量 | **72 / F0 / E0 / S0｜BUILD SUCCESS｜59.654 s** | `logs/mvn-full-test-R02-remediation.log`，**首轮即绿** |
| 扫描项 | 16 项（代码 8、测试卫生 2、口径/一致性 4、文档交叉 1、自查 1） | `verify/r02-defect-scan.md` §1 |
| 真缺陷 | **6 项，全部处置** | D50-R2-01 实现级；02/03/04/05/06 文档与追溯级 |
| 观察项 | 4 项不改码 | 链时高估、权限拒占配额、active 负数纠偏、时钟回拨 → 已写入安全 §6-5..8 |
| 冒烟 | **NOT RUN** | 改动限于 `acquire` 路径驱逐与注释；容器级证据沿用 R01 |

## 3 主码变更（R02）

| 文件 | 变更 | 字节/行 |
|---|---|---|
| `config/ToolBudgetPolicy.java` | +2 常量 `MAX_TRACKED_IDENTITIES=4096`、`EVICT_IDLE_FACTOR=2L`（**非 yml 可调**） | 6905（原 6165） |
| `config/ToolBudgetGuard.java` | +`import java.util.Map`、+`lastSweepMillis`、+`sweepIdle(long)`、`windowFor` 内接入、类 javadoc 加生命周期段 | 13933 / **310 行**（原 11490 / 268 行） |
| `test/…/ToolBudgetGateTest.java` | +`b7_1_idleIdentityEvicted`、+`b7_2_activeIdentitiesSurviveSweep`、javadoc 例数 21→23 | 30438（原 27412） |
| `test/…/ToolBaselineDefectTest.java` | L71 注释编号消歧 | 3456（原 3452） |

**未动**：`ToolInvokeService` / `ToolRegistrationGuard` / `ToolExecutionResult` / `ToolInvokeController` / `ToolProperties` / catalog / matrix / 前代件——
即响应面 11 键、台账 21 列、封闭枚举、契约 hash **零漂移**（磁盘 sha256 仍 `efc076…d5ed`）。

## 4 文档变更（R02）

| 件 | 变更 | 字节/行 |
|---|---|---|
| `proj_docs/D50/D50-01_…设计与实现.md` | mermaid 门号重排、§5 执行流程按代码重写（含行号引用）、§7 例数 70→72、§8 新增身份生命周期风险项 | 20504 / 360 |
| `proj_docs/D50/tool-budget-policy.md` | 新增 §3.5 条目生命周期（6 规则表 + 负向锁说明）、§2 阈值表补两常量、§7 禁令补 2 条 | 7592 / 96 |
| `evidence/D50/security/input-defense-negative-report.md` | §1 L2 门号回改、§2 表 +1 行、§6 观察项由 5 条增至 8 条、§7 口径 | 7280 / 92 |
| `evidence/D50/scan/D50-rescan-facts.md` | **只追加** `## 追加｜R-05` | 6449 / 82 |
| `proj_docs/D50/D50-02_验证与验收记录.md` | **只追加** R02 指针段 | 8878 / 142 |
| `proj_docs/D50/D50-03_R02缺陷整改记录.md` | **新建** | 8326 / 136 行正文（137 含末换行） |
| `evidence/D50/verify/r02-defect-scan.md` | **新建** | 5641 / 54 |
| `evidence/D50/cost/r02-cost-ledger.jsonl` | **新建**（**17 条**记录，逐行 ConvertFrom-Json 通过；`mvnNo` 与 `seq` 分列，避免同号异义） | 5236 |
| `evidence/D50/logs/mvn-full-test-R02-remediation.log` | **新建** | 6769 |

落点全部符合规范（状态件独立成件到 `iteration_records\`、成本账 `cost\` 用 jsonl）——R01 已纠偏，R02 未再漂移。

## 5 有效裁决（D50 线，累计 7 + R02 无新增语义）

D50-13/14/16/17/18/19/20 口径不变（编号已全部加 `D50-` 前缀）。
R02 追加一条实现约定：**D50-R2-01 裁决——身份表必须有生命周期，驱逐只在 `acquire` 路径摊销，禁后台线程，禁把内存护栏做成可调项。**

## 6 下一轮（R03）开工清单

按优先级，均需你点头才动（涉及熔断或额度的已标注）：

1. **G-7 补臂**：建 `d50_auth_principal` 夹具表（H1-1 逐表，**L1 需授权**）→ 带身份端到端"真执行"臂从 NOT RUN 转 PASS。
2. **D50-20 处置**：建议采纳方案 ①（不破封闭值域），需授权（触碰台账语义 + 1 例断言）。
3. **三族压缩补齐**：T-B1（2→6）、T-B2（0→5）、T-A1（2→5）——非缺陷，是 §8.2 与表内数量的差额；补满需 R03 mvn 额度。
4. **冒烟台账 3 行**：`git checkout -- docs/temp_docs/D50/tool-ledger.jsonl`（运行时产物，非人工留痕；还原动作需授权）。
5. **A7**：是否授权 `git add + commit`（当前 13 项变更未入库）。
6. 是否把 R-01..R-05 回写进任务书附件（我未擅改你的附件）。
7. 记忆偏好组重建（跨仓惯例污染那 4 条）仍待你定。

## 7 度量口径教训（本轮第 4-6 次，务必沿用）

1. `@(管道|Measure-Object).Count` 恒 1 → 一律用 `[regex]::Matches(...).Count`。
2. 文件内 `?` 计数**不能**度量 SQL 参数化（三元运算符污染：`ToolInvokeService` qmark=26、零条 SQL）。
3. **宽正则命中数 ≠ 缺陷数**：本轮 9 形态中 6 个纯误报（虚报 431 处）；须限定语法上下文后逐条判读。
4. `\.shutdown` 正则漏匹配 try-with-resources → 判"线程池未关"前必须看声明行。
5. `Result.fail(4001,msg)` **丢弃 data**——取 data 必须走 `toEnvelope()`（写测试时踩到，已修）。
6. 跨仓 EOL 惯例不同：本仓产物 **LF 无 BOM**（与 HEAD blob 一致），"CRLF 归一"是 one 线规矩，不可照搬。