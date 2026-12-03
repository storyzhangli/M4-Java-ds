# D50 迭代状态件｜R01（工具 Schema 与输入防御）

- 代：D50｜模块：`D50/D50_TSAID`｜轮次：**R01**（首基线，本模块开工前 test 文件 0）
- 时点：2026-12-03｜HEAD：开工 `186a3a9`（未 commit，A7 未授权）
- 需求三条：①契约/注册一致性 ②三上限预算闸（并发/次数/链时）③结果规模闸（裁剪非静默）

## 1 门禁矩阵（严格四码，禁互洗）

| 门禁 | 状态 | 证据 |
|---|---|---|
| G-0 缺陷前置 | **PASS** | `defect-first/phase0-red-green.md`（7 例中 5 红 → 7 绿；`logs/mvn-phase0-{red,green}.log`） |
| G-1 零伪造 | **PASS** | 全部夹具走 schema pattern 形态（`ToolTestKit.VALID_ARGS`）；上限触发由**改造配置轴**实现（调 `ToolProperties` 阈值），未伪造备件号/工单号 |
| G-2 四码不互洗 | **PASS** | `T-X1-1..6` 全绿；并修出 D50-18（预算拒曾写 `permissionDecision=DENY`） |
| G-3 负向齐备 | **PASS** | T-A1..A4 每族均有负向；T-X1 六例全为负向/分列断言 |
| G-4 契约闭合 | **PASS** | 4a 封闭集 12/7/3/4（`T-B4`）；4b schema↔catalog 双向等集（`①A-2/4/5/6`）；4c module 纠正后 JSON 可解析 + hash 重建证明（`contract/`） |
| G-5 台账 | **PASS** | `T-X3-1..3`；行数==调用次数在 `T-B6-1/T-B6-5/T-A4-8` 三处复算；冒烟 3 行 21 列无预算键泄漏 |
| G-6 零越界 | **PASS** | 无 DDL、无 git 写、无新增 reasonCode/status；`pom` 零改动（三上限用 JDK `Semaphore`，无新依赖）；`chainBudgetMillis` 已接线（消费点 `ToolInvokeService#chainBudget` + `ToolBudgetGuard#acquire`，见 `T-B5-4`） |
| G-7 启动冒烟 | **PARTIAL** | 容器/守卫/catalog/三调用面 PASS；**带身份端到端臂 NOT RUN**（`d50_auth_principal` 夹具表未建，属 H1-1 需逐表授权）→ 见 `cases/smoke-catalog-v6.md` |
| G-8 卫生 | **PARTIAL** | `temp_docs` 未删 ✓、前代目录未坏 ✓、同名未覆盖 ✓；**未 commit**（A7 未授权）→ 开工时 porcelain 0，收尾时 **13 行（6 M + 7 ??）**（未跟踪项含 `src/test/java/`、`docs/evidence/D50/`、`docs/proj_docs/D50/` 三目录） |

## 2 授权台账（A1–A12）

| 项 | 授权 | 实际执行 |
|---|---|---|
| A1 mvn | 已授权（≤10 次硬熔断） | **9 次**（第 10 次留作收尾复跑） |
| A2 catalog `module` 1 行 | 已授权 | 已改并 hash 重建证明 |
| A4 改既有主码 ≤5、新增测试 ≤5 | 已授权 | 主码 **5/5**（Service/Result/Controller/Properties/catalog）；新增主码 **4/5**（BudgetPolicy/Decision/Guard/RegistrationGuard）；测试 **5/5** |
| A5 `app.tool.enabled` 主 yml 恒 false | 已授权 | 未动主 yml，冒烟用命令行覆盖 |
| A6 真实模型调用 | — | **NOT RUN** |
| A7 git add/commit/push | **未授权** | 零 git 写 |
| A8–A12 | 未触发 | NO / 不适用 |

## 3 本代裁决登记（D50-xx；前代同裸号 D-xx 另有其义，故加代际前缀）

| 编号 | 议题 | 裁决 | 依据 |
|---|---|---|---|
| **D50-13** | §7.2-② 许可取得点 vs §5.3-②/②B-4 权限优先 | 许可在 G2 后 G3 前取得；**判定**延后到四门之后（G3 全通过才看 `!lease.admitted()`）——按"可验收"的那条执行 | 两条款字面冲突，取可断言面 |
| **D50-14** | 预算闸如何进容器而不改装配文件 | 不作 `@Bean`；由自注册组件 `ToolRegistrationGuard` 从 `ToolProperties` 现场 `new ToolBudgetGuard(...)` 并 `attachBudgetGuard(...)` | A4 把可改既有主码硬上限设为 5，`ToolAssemblyConfiguration` 不在内 |
| **D50-16** | 链时收紧后的单次等待与响应面 `timeoutMillis` 不一致 | 收紧只作用于 `Future.get` 实等；`timeoutMillis` 仍报声明值（data 键数禁增），生效性以 `elapsedMillis` 取证 | ④B 响应面零变化优先 |
| **D50-17** | `budgetUsed/budgetLimit` 语义 | 放行态报**并发轴**（唯一瞬时量）；拒绝态报**触闸那一轴**；次数走 `perTurn`，链时走 `chainUsedMillis` | 三键约束下的唯一不自相矛盾口径 |
| **D50-18** | 预算拒分支台账 `permissionDecision` | 改 `DENY` → **`ALLOW`**（该分支 G3 已放行）；预算拒由 `status+reasonCode` 表达 | H0-1 归因真实性 |
| **D50-19** | `pattern` 能否当注入防护 | 不能——它是**字符集守卫**：`DV--1`、`DV.1.1--` 必然放行，真正兜底是端口层参数化 | 写成断言防后人误判已加固 |
| **D50-20** | 端口未装配走既有 `denied()` 恒写 `DENY` | **登记不修**（与本轮需求无关，过不了 §9.0 相关性闸门）；列 D51 候选 | 最小必要修改 |

## 4 预算消耗

| 资源 | 上限 | 实际 |
|---|---|---|
| mvn 调用 | ≤10 | **10（已用尽）**——第 10 次为收尾确认复跑，70/0 绿 |
| 新增主码件 | ≤5 | 4 |
| 改动既有主码件 | ≤5 | 5（含 catalog json） |
| 新增测试文件 | ≤5 | 5 |
| 用例数 | ≈66（±10%→59~73） | **70**（表内 55 + 表外 15，逐族差值见 `verify/test-summary-R01.md` §2） |

## 5 遗留与 R02 待办

1. **带身份端到端臂**：需授权建 `d50_auth_principal` 夹具表（H1-1 逐表）或由用户提供既有凭据注入方式。
2. **T-B1/T-B2/T-A1 三族逐例化**（现压缩承载，-11 例差值）。
3. **链轴根治**：本轮身份轴为 `(tenantId, userId)` 滚动窗口，非真实"一轮"；
   真正的一轮需要会话表或服务端会话缓存（建表属 H1-1）→ D51 根治项（任务书 §14）。
4. **D50-20** 台账归因列语义统一（`ALLOW/DENY` 应表达"权限门判定"，非"本次调用是否成功"）。
5. **工作区**：`tool-ledger.jsonl` 被冒烟追加 3 行（该件在 git 索引内），是否 `git checkout --` 还原待裁定。
6. 任务书四处口径纠偏（R-01..R-04）是否回填进任务书正文，待用户表态；本轮未改用户附件。
7. **R-05 追加纠偏**：A5 原文称「主 yml app.tool.enabled 恒 false」，实测主 application.yml 内 tool 一词零命中——主 yml 根本没有 app.tool 段；enabled: true 实际位于 src/test/resources/application-tool.yml:36。键缺席使 @ConditionalOnProperty 不成立，等效 fail-closed，故结论不变但表述须改为「主 yml 无该段」。

---
## 追加｜R02-b 勘误（不改上文，任务书 §11 L426-437 为唯一权威）

**授权字母轮转误用**：本件 §2 表中「A1 mvn」「A2 catalog module 1 行」「A4 改既有主码 ≤5、新增测试 ≤5」三行字母有误。
任务书原文为：**A1**＝修改 §7.2 列出的 5 个既有文件；**A2**＝新增 §7.1 列出的 4 个 Java 件；
**A4**＝`tool-catalog.json` 的 `module` 单行纠正。**mvn 次数上限属 §11 熔断预算条目，不占 A 字母**；
测试件额度亦非 A4。本件记录的**用量事实全部成立**（既有 5 件用满、新增 Java 4 件、module 1 行、mvn 10 次），
仅字母标注错位，不构成越权。权威映射见 `D50-04_项目迭代全量信息与操作.md` §3。

**git 状态更新**：本件 §1/§2 记「未 commit（A7 未授权）」为 R01 时点事实。
现 HEAD 已推进至 **`11727d7 "D50 项目迭代"`**（2026-12-03 17:11:21 +0800，32 文件，工作区 clean，共 16 提交），
由用户本人提交，非本 Agent 执行——本 Agent 全程零 git 写，该结论不变。
