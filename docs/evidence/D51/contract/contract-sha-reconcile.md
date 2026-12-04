# D51 契约件 SHA 与版本差异对账（catalog v7 / matrix v6）

生成：2026-12-04　基线：`git HEAD = 9f2e7e798c3662296462c76e95486a53909adc54`（提交信息「D51 项目基础骨架」，hash 取自 `git log` 输出，未手抄）
配套件：`contract/v7-sha256-manifest.txt`、`contract/diff-tool-catalog.json.txt`、`contract/diff-permission-side-effect-matrix.json.txt`
取证脚本：`docs/temp_docs/D51/D51-contract-sha-reconcile-v2.ps1`（第 1 版 `D51-contract-sha-reconcile.ps1` 一并保留，理由见第 5 节）

## 1. 结论

| 判定 | 内容 |
|---|---|
| PASS | 契约面变化被限定在 3 件：`tool-catalog.json`、`permission-side-effect-matrix.json`、新增 `schema/create_ticket_draft.schema.json` |
| PASS | 既有 6 枚只读 schema 三套独立方法一致判为「零改动」 |
| PASS | 版本号联动自洽：catalog `v6→v7`、matrix `v5→v6`、matrix.catalogVersion `v6→v7`、`updatedAt 2026-12-02→2026-12-04` |
| 申报 | `policy.writeToolsRegistered` 本代由 `0` 改为 `1`（件内实际类型是计数，不是任务书所说的布尔 `true`）——见第 3 节 |
| 申报 | 继承缺陷 D51-A05：matrix `columnOrder` 声明 20 列，而 4 行实际带第 21 个键 `forbiddenResultCodes`——本代不擅改冻结列序，见第 4 节 |

## 2. 逐件 blob 比对（权威判据）

`head-blob = git rev-parse HEAD:<path>`，`work-blob = git hash-object <path>`。二者不等即内容变化；该口径由 git 自身计算，不经 PowerShell 文本管道，因此不受换行/BOM 规范化影响。

| 件 | head-blob | work-blob | 变化 | 工作区字节 |
|---|---|---|---|---|
| tool-catalog.json | 见 manifest | 见 manifest | **是** | 19993 |
| permission-side-effect-matrix.json | 见 manifest | 见 manifest | **是** | 31464 |
| create_ticket_draft.schema.json | ABSENT-IN-HEAD | 见 manifest | **新增** | 3211 |
| search_fault_manual.schema.json | 相同 | 相同 | 否 | 2418 |
| get_device_status.schema.json | 相同 | 相同 | 否 | 1764 |
| query_ticket.schema.json | 相同 | 相同 | 否 | 2070 |
| get_ticket_detail.schema.json | 相同 | 相同 | 否 | 1767 |
| query_spare_part.schema.json | 相同 | 相同 | 否 | 1817 |
| get_spare_part_stock.schema.json | 相同 | 相同 | 否 | 1426 |

注：上表「工作区字节」为实测 `Get-Item.Length`；blob 值逐字见 `v7-sha256-manifest.txt`（本件不重复抄录长 hash，防手抄失真）。

### 三套独立方法互证（只读面零改动）

1. **blob 比对**：6 枚 head-blob == work-blob。
2. **git diff 作用域**：`git diff --name-only` 输出 9 件（6 个 java + `application.yml` + catalog + matrix），**不含任何既有 schema**。
3. **跨代逐字节**：6 枚 schema 与 `D50/D50_TSAID/src/main/resources/tool-catalog/schema/` 同名件 SHA-256 全等（`IDENTICAL`），`create_ticket_draft.schema.json` 在 D50 无对应件（`NO-D50-COUNTERPART`，属预期新增）。

三条链结论一致，故「只读契约面零改动」判定成立。

## 3. tool-catalog.json v6→v7 差异逐条

diff 统计：新增 27 行、删除 6 行（`--unified=2`）。

| # | 键 | 前 | 后 | 依据 |
|---|---|---|---|---|
| 1 | `catalogVersion` | `v6` | `v7` | D51任务书 §8.1（扩枚举五条件之②：版本递增） |
| 2 | `module` | `D51/D51_TSAID` | `D51/D51_WODAIK` | 事实性更正（骨架残留错值，D51-R02 偏差项）；T6-3 断言防第 6 次复发 |
| 3 | `updatedAt` | `2026-12-02` | `2026-12-04` | 本轮日期 |
| 4 | `policy.riskLevels` | 3 值 | 4 值（末位追加 `R4_WRITE_SCOPED`） | §8.1 五条件之④：既有原值与序数零改 |
| 5 | `policy.writeToolsRegistered` | `0` | `1` | §8.3；**类型更正见下** |
| 6 | `policy.writeAllowedTools` | 无此键 | `["create_ticket_draft"]` | §14 D-12 批准的策略镜像 |
| 7 | `policy.ticketDraftWindowMillis` | 无此键 | `3600000` | §8.4 三处同值要求（与 `ToolProperties` 默认值、yml 声明值一致，T6-2 断言） |
| 8 | `policy.notes` | v5+v6 段 | 原样保留后**追加** v7 段 | 证据只追加；未删一字 |
| 9 | `tools` | 6 条 | 7 条（第 7 条在末位） | 新工具条目 maxArgLength=512、maxResultItems=1、timeoutMillis=3000、allowedFields 5 键 |

**第 5 行的类型更正（申报项 D51-A04）**：任务书 §8.3 称该键现值为 `false` 并主张改 `true`。实测件内该键是 JSON 整数计数（`0`，与 `tools` 长度同性质），`ConvertFrom-Json` 把 `false` 渲染成 `0` 的现象在 P0 §13-12 已记录，但本代直接读原始字节确认其类型即数字，故写入 `1` 而非 `true`。断言权威取运行时解析值（T6-2），不取文本字面。

## 4. permission-side-effect-matrix.json v5→v6 差异逐条

diff 统计：新增 40 行、删除 5 行。

| # | 键 | 前 | 后 | 说明 |
|---|---|---|---|---|
| 1 | `matrixVersion` | `v5` | `v6` | §8.1 五条件之③（扩枚举必须同步 matrix） |
| 2 | `catalogVersion` | `v6` | `v7` | 与 catalog 联动 |
| 3 | `updatedAt` | `2026-12-02` | `2026-12-04` | 本轮日期 |
| 4 | `rows` | 6 行 | 7 行（末位追加，21 键） | 新行 `forbiddenFields` 显式覆盖 `category/idempotencyKey/draftId` |
| 5 | `testCases` | 26 | 32 | 新增 T-P27..T-P32 六条 |
| 6 | `notImplemented` | 第 4 项为 v6 口径 | 第 4 项重写为 v7 口径 | 只改该项，其余项原文未动 |
| 7 | `columnOrder` | 20 列 | 20 列（**零改动**） | 见下方 D51-A05 |

**D51-A05（继承缺陷，只申报不擅改）**：`columnOrder` 声明 20 个键，而 `query_ticket`、`query_spare_part`、`get_spare_part_stock` 与本代新增行各带第 21 个键 `forbiddenResultCodes`。该缺陷自 v5 即存在（3 枚读面行已如此），本代新行沿用了同一形状。因冻结契约的列序属 L1 项且与本轮需求无因果（相关性闸门不过），本代不改，改由测试固定现状并申报：`TicketDraftCatalogContractTest#matrixConsistency` 断言 `columnOrder` 恰为 20 且逐字等值、行外键集合 `⊆ {forbiddenResultCodes}`。是否补齐列序请用户裁决。

## 5. 被否定的取证口径（留痕，禁复用）

第 1 版脚本以 `git show HEAD:<path> | Set-Content` 取「前值」字节再算 SHA-256。PowerShell 管道会对原生命令输出做解码-重编码（换行与 BOM 被规范化），导致 **6 枚本代零改动的只读 schema 全部被判 changed=True**（假阳 9/9）。该结果与 `git diff --name-only`（schema 不在列表内）直接矛盾，故换用 blob id 口径重做（v2 脚本），得到 3/9 的正确结论。第 1 版脚本与输出不删除，仅在此标注为已被否定口径——证据只追加。
