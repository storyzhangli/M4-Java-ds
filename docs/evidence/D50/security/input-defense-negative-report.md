# D50 输入防御负向报告（安全面）

作用域：`D50/D50_TSAID` 工具调用面（catalog → controller → service → 四门 + 预算闸 → 端口）。
全部结论来自本轮实测（R01 70 例 + R02 补 2 例 = 72 例，全绿；另加冒烟与静态扫描），零命中如实记零。

## 1 防御层次（自上而下）

| 层 | 实现 | 拦截形态 | 出口码 |
|---|---|---|---|
| L0 声明面 | `tool-catalog.json` 六 schema：`additionalProperties=false`、`required`、`oneOf`(XOR)、`pattern`、`min/max`、`enum` | 未知字段、缺字段、多字段同给、越界、非法字符集、非法枚举 | `TOOL_ARGS_INVALID` (4001) |
| L1 全局长度闸 | `ToolProperties.maxArgLength`（search 200，余 128）**逐 string 值**比对 | 超长串 | `TOOL_ARGS_INVALID` |
| L2 身份/权限 | catalog 名命中 → G1 参数门 → G2 风险门 → G3 权限门（身份 + `require`/`requireAdmin`/`deviceVisible` scope）；端口缺席在 G4 出 `TOOL_DATA_UNAVAILABLE` | 无身份、越权角色、越 scope、写语义 | `TOOL_DENIED_CONTEXT` / `TOOL_DENIED_SCOPE` / `TOOL_SIDE_EFFECT_FORBIDDEN` |
| L3 预算闸（本轮新增） | `ToolBudgetGuard` 三轴 CHAIN→WINDOW→CONCURRENCY | 链时耗尽、次数超窗、并发饱和 | `TOOL_TIMEOUT`（`status=DENIED`） |
| L4 结果规模闸 | `maxItems=5` 裁剪（非静默，回 `truncated`/`returnedCount`） | 结果集过大 | 不拒，降规模 |
| L5 端口层 | `JdbcTemplate` 谓词全 `?` 参数化 | SQL 注入真正兜底 | — |

## 2 负向覆盖统计

| 维度 | 负向例数 | 关键例 |
|---|---|---|
| 未知字段 / 缺 required / XOR 双给 | 12 | `a4_1..a4_8`、`x1_1`、`x1_2` |
| 非法枚举（含大小写/全角） | 5 | `a3_1..a3_5`（enum 用 `equals`，`safety_risk`、全角值均拒） |
| 超长 | 6 | `a2_*` + `a7`（超长串**同时**报长度、越界、pattern 三条——违规累加不早退） |
| 注入字面量 | 8 | `a4_*`、`x1_4` |
| 权限/副作用 | 6 | `x1_1`（无身份）、`b3_*`（越权角色） |
| 预算三轴 | 16 | `b3_*/b4_*/b5_*` 拒绝臂 + `b6_*` |
| 身份条目生命周期 | 2 | `b7_1`（过期确被驱逐 + 不复活配额）、`b7_2`（在用身份不被删，负向锁） |
| 四码不互洗 | 6 | `x1_1..x1_6` |
| 台账闭合 | 3 | `x3_1..x3_3` |

## 3 诚实边界（D50-19）：`pattern` 不是 SQL 关键字过滤器

实测（`T-A4-4`，绿）：

| 输入 | 结果 | 原因 |
|---|---|---|
| `DV--1` | **放行** | `-` 在 `[A-Za-z0-9._:-]` 字符集内，`--` 合法 |
| `DV.1.1--` | **放行** | `.` 同样合法 |
| `DV-1=1` | 拒 | `=` 不在字符集（**不是**因为识别出注入） |
| `DV' OR 1=1--` | 拒 | `'`、空格、`=` 均不在字符集 |

结论：`pattern` 只提供**字符集白名单**效果，注释符/布尔式若恰由合法字符组成即放行。
把它当 WAF 是错误认知，故本轮把"放行"这一事实写成断言，防后人误判已加固。
真实兜底是 L5 参数化。

## 4 端口参数化实测

含 SQL 的文件 22 个；工具链路相关件逐件核对：

```java
// TwoSparePartStockRepository L36-54（生产读面）
PROBE_SQL  : SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = ?
SELECT_BY_ID : SELECT <STOCK_COLUMNS> FROM <STOCK_TABLE> WHERE id = ?
SELECT_BY_MODEL_OR_KEYWORD : ... WHERE (device_model = ? OR part_code LIKE ? OR part_name LIKE ?) ORDER BY id LIMIT ?
```

- 谓词值 100% 走 `?`；拼接段仅 `STOCK_TABLE` / `STOCK_COLUMNS` 等 `static final` 编译期常量 → **无用户输入进入 SQL 文本**。
- `TwoVectorChunkRepository` 的 `IN (` 拼接为按集合大小生成 `?, ?, ?` 占位符，值仍参数化。
- **口径警示**：本轮曾用「文件内 `?` 个数」粗估参数化程度，该度量**不可用**——Java 三元运算符同样贡献 `?`
  （如 `ToolInvokeService` qmark=26 全为三元，无一条 SQL）。故结论只建立在逐条 SQL 文本核对上。

**登记的加固候选（非本轮范围）**：`TwoSparePartStockRepository#insertFixture` L96-111 把 `Map` 的 **key 直接拼进列名**。
该方法仅测试夹具面（前代 D-13④，生产链路零调用，且有静态守卫用例锁边界），但若将来外部输入流入该 `Map`，即成注入面。
建议 D51 加列名白名单校验（改动落前代件，需 A4 名额）。

## 5 凭据与日志卫生

| 扫描 | 范围 | 结果 |
|---|---|---|
| 明文凭据正则（`password/secret/api_key/access_key` = 字面值） | `src/**` 全树 | 命中 1：`application.yml:22` `password: ${MYSQL_PASSWORD:123456}` —— **环境变量优先、默认值为本地开发口令**。属前代既有件、与本轮需求无关（§9.0 相关性闸门）→ 登记不修，列 D51 |
| 其余 3 处 `apiKey` 命中 | `BailianTextReranker` / `DeepSeekAiChatService` / `BailianEmbeddingModel` | 均为**变量取值**（supplier / properties getter / strip），无字面密钥 |
| 台账 PII | 冒烟 3 行 | 记 `argsSha256` 而非原始 args；未授权身份列恒为 `actorUserId=ANONYMOUS`、`tenantId=NONE`、`role=NONE`；21 列固定，无自由文本溢出 |
| 拒绝响应信息泄漏 | 冒烟三条 POST | 仅 `code` + `TOOL_*: 中文原因`，`data=null`；无堆栈、无 SQL、无端口名 |

## 6 未被本轮防御覆盖的风险（必须知悉）

1. **预算闸是"身份轴"而非"轮次轴"**：`(tenantId,userId)` 滚动窗口 + 全局并发，
   同一身份的**多次独立请求会累计**，不是"单轮 Agent 会话"上限。真实轮次需会话态存储（建表属 H1-1）→ D51。
2. **无租户配额**：并发闸 `maxConcurrent=8` 是**全局**，单个高身份可占满全部许可，形成饥饿（DoS 面）。
3. **预算拒绝无可告警指标出口**：只有 `ToolInvokeService#budgetRejectedTotal()` 等诊断 getter，未接 metrics；
   运维侧无法据此设告警（新增指标键属响应/契约面变更，本轮禁增）。
4. **链时预算与单次超时同源风险**：`chainBudgetMillis=10000` 小于 6 工具串行最坏耗时，长链必然被拒（设计上如此），
   但拒绝原因对用户不可区分（同码 `TOOL_TIMEOUT`）。
5. **身份条目驻留**（R02 已整改）：`windows` 原为只滚动不删除 → 在册身份数单调上升（无界内存）。
   现由 `sweepIdle` 惰性驱逐（每窗口至多扫一次、idle ≥ 2×window 才删、两参 remove），
   并以 `T-B7-1/T-B7-2` 双向锁语义。**残留面**：真实活跃身份数若超过 4096，驱逐不生效，
   需分布式计数才能收敛（同 §6-1/§6-3 一并处置）。
6. **链时跨窗口累加的偏差方向**：`release` 用 acquire 时抓到的 `WindowState` 引用累加耗时；
   若期间该身份窗口已滚动，这段耗时会落进**新窗口** → 链时**高估**（宁误拒不漏放，方向安全）。
7. **权限拒绝仍占次数配额**：G3 拒绝发生在 `acquire` 之后，故 `DENIED_ROLE`/`DENIED_SCOPE` 
   同样计一次 `perTurn`。属有意取舍（拒绝也消耗服务端工作），但意味着配额是"请求数"而非"成功数"。
8. **`remoteCalled` 依赖端口自报**：台账该列由服务层按分支写入，端口若越权发起外部调用，本闸无法感知。
---
## 追加｜R02-b 勘误与新发现

1. 本件 §6-4 行「改动落前代件，需 A4 名额」应为 **A1**（修改 §7.2 列出的 5 个既有文件）；A4 专指 catalog `module` 单行。
2. **新发现（未处置）**：本闸为**单 JVM 进程内**计数——`windows` 与 `Semaphore` 均在 `ToolBudgetGuard` 实例内，
   多实例部署时每实例各一份配额，等效倍数＝实例数。属架构边界而非代码缺陷，D51 若要水平扩展须转 Redis/分布式计数
   （与 §6 身份基数、租户配额同批处置）。
3. **新发现（未处置）**：`.gitignore` 缺 `/D50/D50_TSAID/docs/temp_docs/` 条目（D46/D47/D48/D49 均有，本代命中 0），
   导致运行时台账 `tool-ledger.jsonl` 被版本跟踪，冒烟产生的 3 行已随 `11727d7` 入库——
   审计面混入测试期数据，属"D46 起第 5 次复发的制度化缺口"。补条目 + `git rm --cached` 需 L1 授权。
