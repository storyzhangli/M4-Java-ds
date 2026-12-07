# D54 基线复扫与取证登记（A1 主件 + A2/A3/A20/A22/A24 追加节）

> 本件是 D54 执行轮的**扫描留痕基准**：所有后续结论引用此处的实测值。
> 取证时间：2026-12-07（本机）。工具口径：PowerShell 7 + `git.exe` 绝对路径 + `mvn -o`。
> 禁词：本件不引用 D53 任何数字作为 D54 实测（L0 跨仓/跨代禁混用）。

## 1 仓库基线（A1）

| 项 | 实测值 | 取证命令 |
|---|---|---|
| 分支 | `master` | `& $git rev-parse --abbrev-ref HEAD` |
| HEAD（扫描起点） | `cb903bd` 「D54 项目基础骨架」 | `& $git log --oneline -1` |
| 工作区 | porcelain 0（干净） | `& $git status --porcelain` |
| `core.autocrlf` | `true`，且**仓内无 `.gitattributes`** | `git config --get core.autocrlf` |
| 四个输出目录 | `proj_docs\D54`、`evidence\D54`、`temp_docs\D54`、`logs\D54` 扫描时**均不存在**，由本代创建 | `Test-Path` |
| `git` 可达性 | 本机 PATH 无 `git`，须 `D:\SoftwareInstall\Git\cmd\git.exe` | 死路 14 复现 |

## 2 源码与测试规模（A1，扫描时点）

| 口径 | 基线值 | 本代终值 | 说明 |
|---|---|---|---|
| `src\main\java\**\*.java` | **437** | **440** | +3 = 桥接三件（callback 2 件 + config 1 件） |
| `src\test\java\**\*.java` | **0** | **16** | 11 件移植 + 5 件本代新建（含 1 支撑类 D54TestKit） |
| `@Test` 注解数（测试侧计数口径） | **0** | 以 surefire 为准 | 正则计 `@Test` 与实跑例数不等价，故规模一律以 surefire 输出为权威 |
| surefire 用例总数 | 0 | **320（0 失败 0 错误 0 跳过）** | `mvn -o test`，见 `..\..\test\surefire-summary.md` |
| `E2eScenario` 枚举基数 | **12** | **18** | 基线值由 `git show HEAD:...E2eScenario.java` 现读；本代扩 S13–S18（D-07 甲） |

## 3 封闭枚举基数（A1，本代实扫值，零扩值）

`ToolStatus` 7 ｜ `ToolReasonCode` 12 ｜ `ToolSideEffect` 4 ｜ `ToolRiskLevel` 4 ｜
`ToolFailureKind` 6 ｜ `TicketDraftStatus` 4 ｜ `ResultCode` **23** ｜ `E2eVerdict` 4 ｜
`E2eReasonCode` 9 ｜ `E2eScenario` 12→18（唯一变动，属 D-07 甲授权面）。

> 计数法说明：正则数枚举常量在本代再次翻车（`ResultCode` 正则得 24、实为 23；
> `ToolStatus` 正则得 6、实为 7），故本代表述以「读源逐值点数 + 编译期
> `values().length` 断言（`ToolContractConsistencyTest`）」双口径核对，不以正则为准。

## 4 冻结契约实测（catalog / matrix / schema，`ConvertFrom-Json` 现读）

| 对象 | 实测 |
|---|---|
| `tool-catalog\tool-catalog.json` | **19965 B**，顶层键 = `catalogVersion, catalogId, module, updatedAt, policy, tools, reasonCodes` |
| `catalogVersion` | **v7**（本代不动，L1） |
| `module` | **`D54/D54_WODAIK`** ← 与实建模块 `D54_ToolCalling_SA` **不符**，见 §9 发现 1 |
| `tools` 数量 | **7** 枚（与挂载集名集逐字相等，见 T-B） |
| `timeoutMillis` | 7 枚**全部 3000**（写面同值，非仅读面） |
| `maxResultItems` | 6 枚 =5，写面 1 枚 =1 |
| `sideEffect` 分布 | `NONE` 6 枚 + `DB_WRITE` 1 枚（写面唯一） |
| `permission-side-effect-matrix.json` | **32036 B**，v7，32 条 testCases（T-P01..T-P32）+ `notImplemented` 在册清单 |
| `tool-catalog\schema\*.schema.json` | **7 件齐备**：`search_fault_manual` 2418 / `get_device_status` 1764 / `query_ticket` 2070 / `get_ticket_detail` 1767 / `query_spare_part` 1817 / `get_spare_part_stock` 1426 / `create_ticket_draft` 3211 |

> 三张表与 §17.3 记载逐字一致 → **catalog 侧零改动得到复核**。
> 目录明细表（含 toolName/port/HTTP 端点/是否入挂载集）不在本件手抄，
> 由脚本从 JSON 现读生成，见文档 2 附录（A14）。

## 5 A2　`FIXTURE_PREFIX` 代际化复核（U5 结案）

`E2eScenarioRunner.java:36`：`public static final String FIXTURE_PREFIX = "d54e2e-";` ✓
**已代际化**，U5 结案（前代遗留的 `d53e2e-` 死配置另列遗留事项，见 §9 发现 5）。

## 6 A3　六个模型出口复核 + 行号漂移表（§17.2 对账）

结论先行：§17.2 的**拓扑结论成立**（`buildModelOptions()` 是带 options 出口的
唯一 options 产地，改一处覆盖四个调用点；三处无 options 出口确实不经注入），
但**行号整体失效**——`DeepSeekAiChatService` 由 398 行增至 449 行（本代注入与
注释追加所致）。文档与测试一律改用「方法名 + 现场 Grep 词面」定位，禁行号锚点。

| # | 出口 | 任务书 §17.2 行号 | **本代行号（现测）** | 带 options | 本代注入 |
|---|---|---|---|---|---|
| 1 | `chat(String)` | `:90` → `:93` | **`:114` → `:117`** | 无 | 否（负向） |
| 2 | `chat(ChatInvocation)` | `:138` → `:141` | **`:162` → `:165`** | 无 | 否（负向） |
| 3 | `chat(ChatInvocation, ThinkingSettings)` | `:187` → `:192` | **`:211` → `:216`** | 有 | **是** |
| 4 | `chat(String, ThinkingSettings)` | `:216` → `:220` | **`:240` → `:244`** | 有 | **是** |
| 5 | `streamChat(String)` | `:120` | **`:144`** | 无 | 否（负向） |
| 6 | typed stream ×2 | `:244/.options(:246)`、`:259/.options(:261)` | **`:268/.options(:270)`、`:283/.options(:285)`** | 有 | **是** |
| — | 构造器 / ChatClient | `:73-75` / `:77` | **`:97` / `:101`** | — | 不动（未授权面） |
| — | `buildModelOptions()` | `:355-356` | **`:397`** | — | **唯一注入点** |

**新发现（§17.2 表缺项）**：另有第 7 个模型出口
`streamChat(ChatInvocation)`——`:180` 声明、`:185` `chatClient.prompt()` 起链，
**不带 options**，属未授权出口。故本代实扫口径为「**4 个授权出口 + 4 个未授权出口**」，
任务书写的是「4 + 3」。该出口的零工具现状**未被本代测试断言**（桩模型只实现
`call(Prompt)`，`stream(Prompt)` 为 default 抛未支持），登记为缺口 **G-02**。

## 7 A22　D54 自身依赖树复现（U14 结案，禁沿用 D53 数字）

- 命令：`& $mvn -o -f D54\D54_ToolCalling_SA\pom.xml dependency:tree`
- 留痕件：`dep-tree-full.txt`（**17508 B**，本目录）
- 逐字命中：`org.springframework.ai:spring-ai-autoconfigure-model-tool:jar:1.1.8:compile`
- 结论：**裁决八适用性成立**——Tool Calling 自动装配在 D54 自身依赖树内确在路，
  故「容器内会自建 `ToolCallingManager`/`ToolCallbackResolver`/
  `ToolExecutionExceptionProcessor`/`ToolCallingContentObservationFilter` 四枚 bean」
  的前提为真，第六方守卫与 T-L 双向断言必须存在。
- pom 本代**零改动**（`git status` 无 `pom.xml` 条目，见 §10）。

## 8 A24　`ToolCatalogLoader` 是否暴露 schema 原文/SHA（U13 结案）

实测：`LoadedCatalog(JsonNode root, JsonNode matrix, Map<String,JsonNode> schemas,
Map<String,String> schemaSha256, String catalogSha256)` ✓ 对外暴露；
`ToolCatalogLoader#sha256Hex(byte[])` 为 `public static`（`:72`）✓；
消费侧 `ToolCatalog#schemaOf(:373)` / `#schemaSha256(:377)` ✓。

处置：**复用既有暴露面，未生第二份 schema 文本**——`CatalogBackedToolCallback`
按 `spec.schemaResource()` 直读 classpath **原文字节**（`:127`），构造期断言
`ToolCatalogLoader.sha256Hex(原文) == catalog.schemaSha256(name)`（`:147`），
再以 `new DefaultToolDefinition(name, description, 原文)` 交框架（`:116`）。
刻意不用 `schemaOf(JsonNode)` 重序列化，避免键序/空白漂移导致模型所见 schema
与冻结件不同字节。

## 9 本代扫描新发现（须回报项）

1. **catalog `module` 错值**：`"D54/D54_WODAIK"` ≠ 实建模块 `D54_ToolCalling_SA`。
   骨架生成器残留错值的又一代复发（L1 冻结件，本代**未改**）；移植族 C-8 断言
   已按实测值改写，并声明「断言跟实测走，不跟骨架走」。
2. **§17.2 缺第 7 出口**（`streamChat(ChatInvocation)` `:185`），详见 §6 → G-02。
3. **`E2eScenarioRunner` 连带改动**：扩 `E2eScenario` S13–S18 后其穷尽 `switch`
   （`:138`）编译失败，须补 `:159` 的 `notRun` 分支；§17.4 授权清单未列该件，
   属**须用户追认**项（不追认则回退扩枚，§15-5 判 PARTIAL）。
4. **logback `LOG_HOME` 跨仓残留**：`logback-spring.xml:11` 默认值指
   `E:/AI/project/AI-Learning-two-lp/M3-Java-ds/logs`（同形态第 7 次）；且 logback
   只解析 JVM 系统属性/环境变量，Spring 命令行 `--APP_LOG_HOME=...` **无效**，
   本代以 `System.setProperty` 覆盖后日志才落到 `logs\D54\`。文件属 L1，未改。
5. **`d53.e2e.*` 死配置在册**（前代遗留，本代未清）。
6. **模块级台账已入库**（第 7 次制度化 + 新形态）：`cb903bd` 骨架提交本身即含
   `D54/D54_ToolCalling_SA/docs/temp_docs/D54/tool-ledger.jsonl`（HEAD 6605 B /
   磁盘 6616 B，差值 11 B = 11 行 CRLF 归一化，`git diff HEAD` 该件为空 →
   本代零写入零变更）。详见 `..\git\tracked-temp-docs.txt`。
7. **`D53 兼容装配臂` 测试类实跑 0 例**：surefire 报 `Tests run: 0`（该类为
   装配取证支撑类，无 `@Test`）。登记以免被误读为「漏跑」。

## 10 A20　落盘后 git 状态摘要

`mvn` 与文档落盘后 `git status --porcelain -uall` 共 **53 条**（M=5，??=48），
逐条与授权面对账见 `..\git\porcelain-after.txt`。要点：**pom.xml、catalog、
matrix、schema、logback、Disabled*Adapter 全部零命中**；唯一越界风险项是
`E2eScenarioRunner.java`（§9 发现 3，待追认）。本轮**零 git 写动作**。