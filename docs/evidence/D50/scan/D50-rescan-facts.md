# D50 开工重扫留痕（R01）｜执行轮实测

- 时点：2026-12-03（本轮唯一时点，禁与他代混用）
- 作用域：`E:\AI\project\AI-Learning-two-lp\M4-Java-ds`（two 线）／模块 `D50/D50_TSAID`
- 口径来源：任务书 §15 要求开工第一步重跑 C 族命令覆盖 F01–F28；本件为**执行轮实测**，与用户附件
  `docs/temp_docs/D50/D50-taskbook-scan-facts.md`（任务书编制件）并列留痕，**不覆盖、不改写前件**（H0-2）。
- Shell：PowerShell 7（本地 Windows，非沙箱）；计数一律现算，禁引用历史数字。

## 1 仓库/git 实测

| 项 | 命令 | 实测 |
|---|---|---|
| HEAD | `git rev-parse --short HEAD` | `186a3a9`（D50 项目基础骨架） |
| 开工工作区 | `git status --porcelain` | **0 行**（干净） |
| 提交总数 | `git rev-list --count HEAD` | **15** |

提交链（新→旧）：`186a3a9 / bb52483 / 86f3beb / b3f3817 / a8581d6 / e9ccb0a / 4f190ed / 92e8896 /
0b717e0 / 79efe1f / fd7b552 / f381ba9 / 38971e2 / 25d54b9 / 28cf107`。
骨架 diff `bb52483..186a3a9` = 440 files / +36924 行 / 非 A 状态行 **0** → 纯新增，无前代顺带改动。

## 2 三层计数（禁聚合）

| 层 | 实测 | 口径 |
|---|---|---|
| main `.java` | **406** | `Get-ChildItem src\main\java -Recurse -Filter *.java` |
| test 文件 | 开工 **0** → 本轮 **5** | 新增 4 测试类 + 1 基座 `ToolTestKit`（0 用例） |
| 静态 `@Test` | 开工 **0** → 本轮 **70** | `^\s*@Test\b` 逐文件计（7+12+21+30） |
| test resources | 4 | 开工既有 |
| 一级子包 | **21** | 含 `rag` 21 件；knowledge 144、tool 54、prompt 24、rerank 24、experiment 18、
  e2e 11、history 15、hybrid 15、equipment 12、access 10、service 9、model 9、config 7、
  conversation/logging/two 各 6、dto 5、common 4、observability 3、controller 2 + 根启动类 |
| tool 包 54 | 13 根 + 7 adapter + 2 audit + 2 config + 27 port（内含 port.model 16）+ 1 spare + 2 web | 分组现算 |

## 3 契约实测（读原文，非正则计数）

catalogVersion **v6**｜tools **6**｜reasonCodes **12**｜policy **12** 键｜matrix v5 / rows 6 /
testCases 26 / NI 12｜gates `G1_ARGUMENT / G2_RISK / G3_PERMISSION / G4_SIDE_EFFECT_AND_BUDGET`｜
chainBudgetMillis 10000｜timeoutDefault 3000｜timeoutMax 10000｜maxItemsDefault 5｜hardCap 20｜
retryPolicy NONE｜writeToolsRegistered 0｜ledgerFile `docs/temp_docs/D50/tool-ledger.jsonl`。

封闭集**原文实数**：`ToolReasonCode` **12**｜`ToolStatus` **7**｜`ToolRiskLevel` **3**｜`ToolSideEffect` **4**。
`@Tool` 平铺面：9 声明 / 6 名 / 3 对同名；执行器注册表 = `ToolAssemblyConfiguration` L169–179 `Map.of` 6 键。

schema 六件约束覆盖：属性 15｜pattern 13｜enum **仅 1**（`query_ticket.category`）｜maxLength 4｜
minLength 3｜minimum 1｜maximum 1（`search_fault_manual.topK` 1..5）｜oneOf 分支 6（分布在 **3** 枚工具）｜
additionalProperties=false 6/6。台账 **21 列**逐字未变（`ToolCallLedgerEntry` record 声明行 13）。

死字段/词面：`activeTrace` 唯一命中＝声明行（本轮删除）；`getChainBudgetMillis` 命中 1＝getter 自身；
`Semaphore / RateLimiter / tryAcquire / maxConcurrent / invocationLimit / callLimit / dedup /
alreadyInvoked / maxPerTurn / perTurn` 开工时**全 0**（零命中如实记录）；
`app.tool.enabled` 主 yml 恒 false（A5）；端口 9090；`pdfbox.fontcache` 指向不存在的 D28 路径（死配置）。

## 4 对任务书/前代口径的四处纠偏

| 编号 | 任务书/记忆口径 | 实测 | 处置 |
|---|---|---|---|
| **R-01** | F02 提交数 **14** | **15**（`git rev-list --count HEAD`） | 以实测为准；不改用户附件，纠偏见本件 |
| **R-02** | KP01 记 `ToolStatus` **6** 值 | 原文 **7** 值（含 `ERROR`）；D45–D50 皆为 7，属**继承**非本代扩枚 | 测试 `T-B4/G-4a` 钉为 7；不改契约 |
| **R-03** | 留痕件 F13 表记 6 枚工具 `oneOfGroups=1` | 实为 **3** 枚声明 XOR（`get_device_status/query_ticket/query_spare_part`），另 3 枚该字段不存在 | 见 §5 陷阱①；测试断言改为 3 |
| **R-04** | 前代长期记忆「`ToolRiskLevel` 恒 2／`ToolSideEffect` 恒 3」 | 原文 **3 / 4**（含 `R3_WRITE_FORBIDDEN`、`DB_WRITE`）；**可注册**值才是 2 / 3 | 以原文为准；本轮未回写记忆（待用户裁决） |

## 5 PowerShell 计数陷阱（本轮再犯记录，禁第三次）

1. **`@($null).Count == 1`**：留痕件 F13 用 `@($_.oneOfGroups).Count`，对**字段缺失**的对象返回 1，
   于是"未声明 oneOf"被统计成"声明 1 组"。正解：`$null -ne $o.oneOfGroups` 先判存在，或 `@(,… )` 改为显式计数。
2. **正则数枚举漏末位**：`^\s{4}[A-Z][A-Z0-9_]+\s*[,;]\s*$` 得 6（漏无分隔符末位），改 `[,;]?\s*$` 得 7。
3. **正则数枚举多算构造器**：`ToolReasonCode` 同形正则命中 13，含构造器行 `ToolReasonCode(String description)`，原文实为 12。
4. **`@(管道 | Measure-Object).Count` 恒为 1**：须 `@(… ).Count` 或 `Measure-Object -Line`。
5. 结论沿用任务书 §3-2：**禁靠正则数枚举**，封闭集一律读原文人工核数。

## 6 环境事实

`JAVA_HOME=D:\SoftwareInstall\JDK\JDK21`；mvn `D:\SoftwareInstall\Apache\Maven\apache-maven-3.9.16\bin\mvn.cmd`；
全部命令带 `-o`（离线，本地仓 `D:\SoftwareInstall\Apache\repository`）；标准测试命令
`mvn -o -f <pom> test '-Dsurefire.spring.profile=tool'`（surefire 经 `systemPropertyVariables` 桥接 profile，
不显式给该参数则 `spring.profiles.active` 为空）。3306/6379 开工即在监听；9090 开工空闲。
控制台中文为 GBK 乱码，故证据一律 `Tee-Object` 存原始日志文件。
## 追加｜R-05（R02 扫描发现）

- **A5 表述不准**：任务书写「主 yml `app.tool.enabled` 恒 false」，实测 `src/main/resources/application.yml` 内 "tool" 一词零命中——主 yml 根本没有 `app.tool` 段；`enabled: true` 实际位于 `src/test/resources/application-tool.yml:36`（测试资源）。
- 影响评估：键缺席使 `@ConditionalOnProperty(prefix="app.tool", name="enabled", havingValue="true")` 不成立 → 工具面 Bean 与注册守卫默认不装配，**fail-closed 结论不变**，故属表述缺陷而非实现缺陷。
- 同批发现 D50-R2-01（`windows` 无界增长）等 6 项，详见 `verify/r02-defect-scan.md`。