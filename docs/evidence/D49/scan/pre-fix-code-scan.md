# D49 任务书编制实扫留痕（备件库存只读查询）

- 编制轮次：D49 任务书轮（骨架基线 `86f3beb`「D49 项目基础骨架」）
- 时间：2026-12-02
- Shell：PowerShell 7 唯一（pwsh 7.6.4）
- 产出对象：《D49-项目迭代任务书Prompt-备件库存只读查询.md》（`docs/proj_docs/D49/`）
- 计数口径：包/类/用例/字段/语料命中数一律**本轮实测现算**，禁沿用 D45–D48 记录值
- **本轮动作声明（诚实）**：主码/配置/契约**零改动**、未执行 mvn、未 commit/push、未删任何 `temp_docs`；仅一次 MySQL **只读元数据探测**（`getTables` + `SELECT count(*)`，脚本落盘 `docs/temp_docs/D49/SpareProbe.java`，无 DDL/DML）；另新建目录 `docs/temp_docs/D49`（探测脚本需要落点，属 ④ 指定路径）。编制过程中一次命令因变量未定义曾在盘符根误建空目录树 `E:\docs`，已确认仅含本次探测脚本、已归位至项目 temp_docs 并回收该空树，项目目录内文件未受影响。

## C1 仓库链与骨架形态

```powershell
$two='E:\AI\project\AI-Learning-two-lp\M4-Java-ds'
git -C $two log --oneline -14
git -C $two status --short
git -C $two show --stat -s 86f3beb
git -C $two diff --name-status a8581d6 86f3beb | Group-Object { ($_ -split '\s+')[0] }
```

输出要点：链 `86f3beb(D49 骨架, 12-02 11:54:35) ← b3f3817(D48 fix: 移除不必要的标签) ← a8581d6(D48-R01: query_ticket 升 SESSION_DERIVED + get_ticket_detail 净新增) ← e9ccb0a(D48 骨架) ← 4f190ed ← 92e8896 ← 0b717e0 ← 79efe1f ← fd7b552 ← f381ba9 ← 38971e2 ← 25d54b9 ← 28cf107`；`status --short`＝**0 行（clean）**；骨架 diff＝**A=432 / M=1**。

结论：two 线 D48 已按上一轮任务书执行完毕（R01 + 一次标签 fix），D49 骨架＝D48 交付态整体迁移。

## C2 唯一 M 文件（跨代越界改动）

```powershell
git -C $two diff a8581d6 86f3beb -- D48/D48_WOQADT/pom.xml
```

输出要点（逐字）：

```diff
-    <groupId>org.ai.m4ds.qw</groupId>
     <artifactId>D48_WOQADT</artifactId>
```

结论（F02/D-10）：骨架 commit 顺手删了 **D48 模块**的显式 groupId（改为继承 parent）。虽属清理，但为跨代构建面改动且无回归证据 → 执行轮步骤 0 必须对 D48 跑一次 `test-compile` 确认未破（坐标变化可能影响模块间依赖引用）。

## C3 D49 骨架计数

```powershell
$q="$two\D49\D49_ROQOSPI"; $p="$q\src\main\java\com\zl\d49"
(Get-ChildItem -Recurse -File -Filter *.java "$q\src\main\java").Count
(Get-ChildItem -Recurse -File -Filter *.java "$q\src\test" -EA SilentlyContinue).Count
(Get-ChildItem -Recurse -File "$q\src\test\resources" | ForEach-Object Name) -join ','
(Get-ChildItem -Directory $p | ForEach-Object { $_.Name + (Get-ChildItem -Recurse -File -Filter *.java $_.FullName).Count }) -join ' '
(Get-ChildItem -Recurse -File -Filter *.java "$p\tool").Count
```

输出要点：main **400**；test .java **0**（`src/test/java` 不存在）；test resources 4 件 `application-{e2e,experiment,test,tool}.yml`；顶层包 `access10 common4 config7 controller2 conversation6 dto5 e2e11 equipment12 experiment18 history15 hybrid15 knowledge144 logging6 model9 observability3 prompt24 rag21 rerank24 service9 two6` ＋ **tool48** ＋ 根启动类 `D49SpringAiApplication`＝400。

结论：tool 由 44→48（D48-R01 新增 `TicketDetailPort/TicketDetailArgs/TicketDetailView/SessionDerivedTicketAdapter` 4 件），其余包与 D48 逐项等量；**测试面第 5 次归零**（D48 的 7 类 42 例未迁入）。

## C4 需求符号存在性

```powershell
foreach ($s in @('searchSpareParts','getSpareStock','search_spare','get_spare','query_spare_part','sparePartCode','stockQuantity','availability','stockStatus','unit')) {
  $n = (Get-ChildItem -Recurse -File -Include *.java,*.json,*.yml,*.sql $q | Select-String -Pattern ([regex]::Escape($s)) | Measure-Object).Count
  "$s = $n"
}
Get-ChildItem -Recurse -File -Filter *.java $p | Select-String -Pattern 'Spare|spare' | Group-Object Path | ForEach-Object { ... }
```

输出要点：`searchSpareParts=0 / getSpareStock=0 / search_spare=0 / get_spare=0 / sparePartCode=0 / stockQuantity=0 / stockStatus=0`；`query_spare_part=14`；含 spare 字样的 java **仅 5 个**（`tool/adapter/DisabledSparePartQueryAdapter`、`tool/config/ToolAssemblyConfiguration`、`tool/port/SparePartQueryPort`、`tool/port/model/SparePartQueryArgs`、`tool/port/model/SparePartView`，另 `tool/ToolCatalog.java` 1 处命中为守卫注释）；`availability=36`、`unit=57` 经查**全部为 `dataAvailability` 与 `lengthUnit/ChronoUnit/DataSize` 命中，与库存语义无关**。

结论（F01）：需求三条符号名在本仓 0 承载；"单位"与"可用状态"两个词在仓内已有**其它含义的既有权威**（`TableCell.unit` / `dataAvailability`）→ 命名必须避让（D-06/H8），禁在库存语义上复用 `status/availability/unit` 的裸名。

## C5 备件契约逐字（catalog v5 + schema + matrix 行）

```powershell
$c = Get-Content "$q\src\main\resources\tool-catalog\tool-catalog.json" -Raw | ConvertFrom-Json
"v=" + $c.catalogVersion + " module=" + $c.module + " tools=" + (($c.tools|ForEach-Object toolName) -join ',')
foreach ($x in $c.tools) { $l=@($x.possibleReasonCodes); $x.toolName + ' | risk=' + $x.riskLevel + ' | avail=' + $x.dataAvailability + ' | n=' + $l.Count + '/' + (($l|Select-Object -Unique).Count) + ' | req=' + (@($x.requiredFields) -join ',') }
($c.tools | Where-Object toolName -eq 'query_spare_part') | ConvertTo-Json -Depth 5
$m = Get-Content "$q\src\main\resources\tool-catalog\permission-side-effect-matrix.json" -Raw | ConvertFrom-Json
"matrix v=" + $m.matrixVersion + "/" + $m.catalogVersion + " rows=" + $m.rows.Count + " cases=" + $m.testCases.Count + " NI=" + $m.notImplemented.Count + " updated=" + $m.updatedAt
Get-Content "$q\src\main\resources\tool-catalog\schema\query_spare_part.schema.json" -Raw
```

输出要点：catalog **v5**、5 工具（`search_fault_manual REAL R1 / get_device_status SESSION_DERIVED R2 / query_ticket SESSION_DERIVED R2 n=10 / get_ticket_detail SESSION_DERIVED R2 req=ticketRef / query_spare_part UNAVAILABLE R1 req=deviceModel n=4`）；`query_spare_part` 条目＝`allowedFields=[deviceModel,partKeyword] / requiredFields=[deviceModel] / maxResultItems=5 / maxArgLength=128 / riskLevel=R1_READONLY_STATIC / port=SparePartQueryPort / dataAvailability=UNAVAILABLE / permissionRule="AccessGuard.require + 同 search_fault_manual 归因过滤；通过→TOOL_DATA_UNAVAILABLE。禁返 OK/EMPTY（G-2）" / evidenceAnchor="F12 备件关键词仅 2 处文本；D4 裁决…；D49/D-03 闭合：possibleReasonCodes 重复码去除（v4 n=5/uniq=4 → v5 n=4）"`；matrix **v4/v5、rows 5、testCases 18、NI 8、updated 2026-12-01**；matrix spare 行 `forbiddenFields` 已含身份 7 字段（`userId,tenantId,deptId,role,sessionId,deviceId`+写语义词）、`allowedResultCodes=[DATA_UNAVAILABLE,ARGS_INVALID,ARGS_UNKNOWN_FIELD,DENIED_CONTEXT]`、`forbiddenResultCodes=[TOOL_OK,TOOL_EMPTY]`、`requiresAuthorization="备件数据面需授权（N1）"`、`scopeAxes="同 search_fault_manual（未来 section 子面继承命中过滤）"`；schema `required=["deviceModel"]`、`deviceModel pattern ^[A-Za-z0-9 ._-]{1,64}$`、`partKeyword pattern ^[A-Za-z0-9 ._一-龥-]{1,64}$`（允许中文）、`additionalProperties=false`、**无 oneOf**。

结论：① D48 的去重与身份字段补齐对 spare **已生效**（n=4/uniq=4）；② permissionRule 声称"同 search_fault_manual 归因过滤"但备件根本不触归因面（恒抛）→ 属"空头声明"，D49 三档探测后必须重写；③ 18 条用例备件专属 **0 条** → 需求②四类无既有覆盖。

## C6 备件视图与适配器（实现面）

```powershell
Get-Content "$t\port\model\SparePartView.java" -Raw
Get-Content "$t\port\model\SparePartQueryArgs.java" -Raw
Get-Content "$t\port\SparePartQueryPort.java" -Raw
Get-Content "$t\adapter\DisabledSparePartQueryAdapter.java" -Raw
Select-String -Path "$t\config\ToolAssemblyConfiguration.java" -Pattern 'Spare|executors|Map.of'
```

输出要点：`SparePartView=(partCode, deviceModel, partName, sectionRef, stockNote)`（注释"契约齐备、结构化库存未实现——D4/UNAVAILABLE"）；`SparePartQueryArgs=(deviceModel, partKeyword)`；`SparePartQueryPort` **单参** `List<SparePartView> querySparePart(args)`；`DisabledSparePartQueryAdapter.querySparePart` 体＝`throw new DataUnavailableException("备件数据面未建立：无语料级以外备件数据源，结构化库存未实现（F12/D4）")`，其 javadoc 写"语料内'备件'仅 **2 处**文本，无 sparePart 数据面（F12）"、"`@Tool(name="query_spare_part", description=与 catalog 逐字一致)`"；装配＝`sparePartQueryPort() → new DisabledSparePartQueryAdapter()`（L122-123），executors 条目 `"query_spare_part", args -> sparePort.querySparePart(new SparePartQueryArgs(str(args,"deviceModel"), str(args,"partKeyword")))`（L152，**不走 ctx 重载**）。

结论（F05）：需求①"三要素"视图零承载；备件路径无 ctx → 拿不到 `actorUserId/tenantId`，**权限落点必须靠新增 ctx 重载**（对齐 D46/D48 双面范式）；javadoc 的"2 处"计数与实测不符（C7）。

## C7 语料现算计数（推翻契约里的"2 处"）

```powershell
$raw = Get-Content "$q\src\main\resources\knowledge\equipment-fault-corpus.json" -Raw
"备件=" + ([regex]::Matches($raw,'备件')).Count + " 库存=" + ([regex]::Matches($raw,'库存')).Count + " 编码=" + ([regex]::Matches($raw,'编码')).Count
Get-ChildItem -Recurse -File -Include *.json "$q\src\main\resources" | ForEach-Object { $r=Get-Content $_.FullName -Raw; foreach ($k in @('备件','库存','编码','单位')) { $n=([regex]::Matches($r,$k)).Count; if ($n -gt 0) { $_.Name + ' [' + $k + ']x' + $n } } }
```

输出要点：语料 3 篇 8 片段 3388B，`备件`＝**1**（`DOC-WORKORDER-SPEC-003-C02`："工单关闭必须填写故障根因、更换**备件编号**与复测数据三项内容…"）、`库存`＝**0**、`编码`＝3（均为"位置偏差计数器/编码器线缆/编码器接头"）；`库存` 字样仅出现在 `tool-catalog*.json`（3 处）与 schema（2 处），主码 `prompt` 包对"备件/库存"＝**0 命中**。

结论（F06/D-03/D-11）：① 语料不能作为库存数据源（连备件号都没有，只有一条"要填备件编号"的规范句）；② catalog/matrix 的 evidenceAnchor "仅 2 处文本"为手抄失准 → 修锚点并加"现算等值"断言；③ 提示词层无备件口径 →"禁猜"必须靠字段形态与用例锁，不能指望 prompt。

## C8 MySQL 表格轨数据面实连探测（本轮唯一外呼，只读）

```powershell
# SpareProbe.java：DatabaseMetaData.getTables + SELECT count(*)（无 DDL/DML）
& 'D:\SoftwareInstall\JDK\JDK21\bin\java.exe' "-Dfile.encoding=UTF-8" -cp $jar "$d\SpareProbe.java"
```

输出要点（逐字）：

```
TABLE d49_table_extract exists=false
TABLE d49_table_row exists=false
TABLE d48_table_extract exists=false
TABLE knowledge_document exists=true
  rows=18
EXTRACT LIST ERR Table 'ai_db.d49_table_extract' doesn't exist
ROW MATCH ERR Table 'ai_db.d49_table_row' doesn't exist
```

结论（F07）：**仓内唯一具备"结构化行 + updated_at + status"的表格轨在本机未建表**；`knowledge_document` 18 行（与 D47 证据一致）→ 档① 必须记 NOT RUN；主 yml `KNOWLEDGE_TABLE_ENABLED:true`（L238）默认开，故"表格轨代码在、库表不在"是本轮真实运行态，任务书必须把它写成**探测分支**而非崩溃路径。

## C9 仓内单位/时间/状态既有权威（复用面）

```powershell
Get-Content "$p\knowledge\table\UnitTyping.java" -Raw
(Get-Content "$p\knowledge\table\model\TableCell.java" -Raw)
Get-Content "$p\knowledge\table\dto\TableView.java" -Raw
Get-Content "$p\knowledge\table\dto\TableQueryHit.java" -Raw
Select-String -Path "$p\knowledge\table\TableRecordRepository.java" -Pattern 'INSERT INTO|SELECT|ON DUPLICATE|DELETE'
```

输出要点：`TableCell(String header, String value, String type, String unit)`（KP4 冻结 cellSchema `{"h","v","t","u"}`，缺失单元格 `type="null"`、`unit` 显式 null）；`UnitTyping.NUMBER_UNIT="^([±+-]?\d+(?:\.\d+)?)(?:\s*([A-Za-zµ°%/][A-Za-z0-9µ°%/·.^\\-]*))?$"`、`DIMENSION_SUFFIX="^[xX×].*\d"`（"25x52x15"判 string/unit=null，D13 裁决自陈），`isPlainNumber` 允许 `±0.01` 拒绝 `2..8`；`TableView` 15 字段（**无 created_at/updated_at**，有 `status/confidence/detectFlags`）；`TableQueryHit=(tableId, documentId, version, pageNumber, tableIndex, rowIndex, cells)`；`TableRecordRepository`：`INSERT INTO d49_table_extract(... created_at, updated_at) ... ON DUPLICATE KEY UPDATE`、`INSERT INTO d49_table_row(table_id,row_index,cells_json,source_line_number,record_hash,updated_at)`、`DELETE tr FROM d49_table_row ...`、`findTables/findTableById` 均 SELECT 显式列、`queryByColumnValue` 用 `JSON_TABLE(cells_json,'$[*]' COLUMNS(h VARCHAR(128) PATH '$.h', v VARCHAR(512) PATH '$.v'))` 且 `te.status='ACTIVE'`。

结论（F08）：需求①"单位"有现成权威（复用即正确）；"更新时间"在 `d49_table_extract` 列里但**未进任何视图**（D-02 需扩 SELECT 投影）；`status/confidence` 可作数据可信度证据维度，但**不可当库存有无**。

## C10 真缺陷：`TableQueryHit.documentId` 恒空串

```powershell
Select-String -Path "$k\TableRecordRepository.java" -Pattern 'te\.id AS table_id' -Context 0,6
Select-String -Path "$k\TableRecordService.java" -Pattern 'getOrDefault|document_id'
Select-String -Path "$k\TableController.java" -Pattern '@GetMapping|requireVisible|queryByColumnValue'
```

输出要点：repository 的 SELECT 列清单＝`te.id AS table_id, te.page_number, te.table_index, te.version, tr.row_index, tr.cells_json`——**没有 `te.document_id`**；service 构造 hit 用 `String.valueOf(row.getOrDefault("documentId", ""))`（**camelCase 键名 + 该键不存在**）；同文件 `toView` 则正确使用 `row.get("document_id")`（findTables SELECT 里有该列）；controller 的 query 端点鉴权用的是**路径变量** documentId（`requireVisible(documentId)`），不依赖 hit 字段 → 现状不炸但出参恒空。

结论（F09/G-4）：`TableQueryHit.documentId` **恒 `""`**（列缺失 + 键名错配双重原因）。D49 若以表格行为备件源并据 `hit.documentId()` 做归因/可见性校验，将拿空串鉴权（fail-open 或全拒两难）→ **接表格轨前必修**，并加断言 `hit.documentId() 非空且等于入参 documentId`。

## C11 权限与语义面（service 分支 + 枚举）

```powershell
Get-Content "$t\ToolInvokeService.java" | Select-Object -Skip 124 -First 40
Select-String -Path "$t\ToolInvokeService.java" -Pattern 'query_spare_part|query_ticket|get_device_status|requireAdmin|deviceVisible|equals\('
Select-String -Path "$t\ToolReasonCode.java" -Pattern 'TOOL_[A-Z_]+\('
(Get-Content "$t\audit\ToolCallLedgerEntry.java" -Raw) -split 'record ToolCallLedgerEntry' | Select-Object -Last 1
Select-String -Path "$p\access\AccessGuard.java" -Pattern 'public '
```

输出要点：G3 中备件**无任何专属分支**（仅 `query_ticket→requireAdmin` L141、`get_device_status→deviceVisible` L144）；`mapAuthDeniedCode` L362 `DENIED_ROLE` 仅 `"query_ticket".equals(toolName)`，其余 `AUTH_FORBIDDEN→DENIED_SCOPE`；`ToolReasonCode` 12 值**无 freshness 类码**；`ToolStatus` 7 值；ledger **21 列**（`ts…remoteCalled`，`toOrderedMap` 键序一致）；`AccessGuard` 三方法 `require()/requireAdmin()/requireDocumentVisible(rowTenant,rowDept,rowDevice)`（**三键签名，不接 documentId**）。

结论（F10/F12/F11）：备件"权限不足"必须有新落点＝**文档归因三键**（先 `documentId → AttributionReader → requireDocumentVisible`），且 service 可 0 改动；"过期"不能用新错误码表达，必须进视图字段。

## C12 卫生与目录

```powershell
(Get-Content "$two\.gitignore") -join "`n"
git -C $two ls-files | Select-String -Pattern 'temp_docs|tool-ledger'
Get-Content "$q\docs\temp_docs\D49\tool-ledger.jsonl" | ForEach-Object { $o=$_|ConvertFrom-Json; "$($o.toolName) $($o.catalogVersion) $($o.status)/$($o.reasonCode) actor=$($o.actorUserId) decision=$($o.permissionDecision) rc=$($o.resultCount)" }
foreach ($d in @('docs\proj_docs\D48','docs\proj_docs\D49','docs\evidence\D48','docs\evidence\D49','docs\temp_docs\D48','docs\temp_docs\D49','logs\D48','logs\D49')) { "$d = " + (Test-Path "$two\$d") }
```

输出要点：`.gitignore` 末段＝`/docs/temp_docs/`、`/D46/D46_RODQT/docs/temp_docs/`、`/D47/D47_ROFKRT/docs/temp_docs/`、`/D48/D48_WOQADT/docs/temp_docs/`——**无 D49 条目**；`git ls-files` 命中 **D47/D48/D49 三份 `tool-ledger.jsonl` 均已入库**；D49 那 8 行与 D48 内容同构（`get_device_status v2 OK/TOOL_OK actor=d49-owner-g2`×2、`get_device_status v2 EMPTY/TOOL_EMPTY actor=d49-owner-none`×2、`search_fault_manual v4 ARGS_INVALID×2`＋`DENIED/TOOL_DENIED_CONTEXT actor=ANONYMOUS`、`no_such_tool v4 DENIED/TOOL_UNKNOWN`）→ **v2/v4 旧口径照搬，非 D49 运行事实**；目录存在性：`proj_docs/D48=True(3)`、`proj_docs/D49=False→本轮已建`、`evidence/D48=True(12)`、`evidence/D49=False`、`temp_docs/D48=True(3)`、`temp_docs/D49=True（本轮建，含 SpareProbe.java）`、`logs/D48=True(6)`、**`logs/D49=False`**。

结论（F15/F17）：ledger 入库事故**第 4 次复发**；`logs/D49` 与 `docs/evidence/D49`、`docs/proj_docs/D49` 需本轮新建（proj_docs/D49 与 temp_docs/D49 已建）。

## 编制裁决汇总（对应任务书条目）

| 裁决 | 内容 | 证据 |
|---|---|---|
| D-01 | 备件三要素无源 → **三档探测**（表格轨真值 / 文档证据 / UNAVAILABLE），两枚工具（升级 `query_spare_part` + 新增 `get_spare_part_stock`） | C4/C7/C8 |
| D-02 | 更新时间唯一合法来源＝`d49_table_extract.updated_at`，须扩视图投影；无值即 null | C9 |
| D-03 | evidenceAnchor"2 处"失准 → 改现算等值 + 断言锁 | C7 |
| D-04 | 备件权限落点＝文档归因三键 → `requireDocumentVisible` → DENIED_SCOPE；service 0 改动 | C11/C10 |
| D-05 | "过期"用 `dataFreshness` 字段 + `TOOL_OK`，禁加第 13 个 reasonCode | C11 |
| D-06 | 字段命名避开 forbiddenFields 的 `status` 与既有 `dataAvailability/unit` 语义 → `stockAvailability` | C4/C5/C11 |
| D-07 | 备件 Disabled 类退役为档③兜底并同步文案；ticket 僵尸类本轮不动（H10） | C6/D48 移交 |
| D-08 | "无库存"三分矩阵（真值 0 / 行缺失 / 面不可达），禁互洗 | C5/C8 |
| D-09 | catalog `module` 错字（D49_WOQADT）第 2 次复发 → 改值 + 断言锁 | C5 |
| D-10 | 骨架跨代改了 D48 pom → 执行轮步骤 0 回归 D48；D49 首基线自建 | C2/C3 |
| D-11 | "AI 禁猜库存"三层锁定（description / 字段形态 / 序列化 token 扫描用例） | C6/C7 |

## 未验证项（诚实标注，禁写成已验）

1. **未执行 mvn**：本轮零构建；D48 的 42 例是否仍绿未验（C2 的 pom 越界改动使其成为真实风险）。
2. **档① 表格轨端到端 NOT RUN**：本机 MySQL 无 `d49_table_extract/d49_table_row`，无法证明"真库存三要素"路径可跑通；本轮只证"代码面存在、库面缺失"。
3. **`updated_at` 投影可行性未验**：需执行轮改 SELECT 后由真库或 IT 夹具证实；无授权时 `stockUpdatedAt` 恒 null。
4. **`TableQueryHit.documentId` 恒空的影响面未穷尽**：仅核了 `TableController` 一处调用链（鉴权用路径参数，故现网行为不受影响）；是否有其它调用方消费 `hit.documentId()` 未逐一 grep 复核全仓。
5. **Redis/PG 未连**：会话面与向量面对备件无直接依赖，未复测；跨租户端到端仍为 0 行场景（D47 遗留沿袭）。
6. **未做启动冒烟**：备件适配器换装后的装配可行性（是否引入 Bean 循环/缺件）未验，属执行轮 G-7；沿用"回归绿≠接线绿"纪律。
7. **语料"2 处"的原始出处未追溯**：只证当前文件为 1 处；D47/D48 期语料是否曾含第 2 处备件文本，未做 `git log -p` 溯源（可作执行轮补充）。


---

# 修订 R2 追加留痕（用户新指令：缺陷前置 + 新建表 two_ 前缀）

- 追加时间：2026-12-02（同轮，任务书改写前）
- 触发：用户追加两条约束——① 与本次需求冲突的缺陷先保证正确性、优先修复再迭代；② two 仓库因需求新建的表必须加 `two_` 前缀。
- **R2 本轮动作声明（诚实）**：主码/配置/契约**仍零改动**、未执行 mvn、未 commit/push、未删任何 `temp_docs`；新增**两次 MySQL 只读元数据探测**（`information_schema.tables` / `information_schema.columns`，脚本落盘 `docs/temp_docs/D49/CollationProbe.java`，仅 SELECT，无 DDL/DML、无任何写操作）；其余为定点读文件。R1 声明的 `SpareProbe.java` 保留未删。

## C13 ai_db 全表清单与 collation（只读探测）

```powershell
& 'D:\SoftwareInstall\JDK\JDK21\bin\java.exe' "-Dfile.encoding=UTF-8" -cp 'D:\SoftwareInstall\Apache\repository\com\mysql\mysql-connector-j\8.0.31\mysql-connector-j-8.0.31.jar' "$dir\CollationProbe.java"
```

实测输出摘要（45 张表，节选）：

| 观察 | 实测值 | 对 R2 的意义 |
|---|---|---|
| `d41/d42/d43/d44_table_extract` + `_table_row` | 存在，**`utf8mb4_general_ci`**，行数 ~0 | 历史代际建过表格表；**`d45_*–d49_*` 一张都没有** → "表格轨默认可用"是假前提 |
| `d49_table_extract / d49_table_row` | **exists=false**（与 R1 的 SpareProbe 结论一致，本次二次复核） | 需求①的档①在库面无载体 → 触发 P0-2 |
| `d39/d40/d41/d42/d43/d44_auth_principal` | 存在（5/4/4/0/5/5 行） | 代际凭据表 D45 起未再建 → `d49_auth_principal` 空头，HTTP 身份端到端仍 NOT RUN（N4） |
| `two_vector_index_task` / `two_vector_chunk_index` | **存在**（~3 / ~8 行，`utf8mb4_0900_ai_ci`） | **`two_` 前缀不是新发明，是 two 线既有范式且已落库** → R2 新规与仓内约定一致（D-12） |
| `one_document_chunk_index / one_document_vector_index` | 存在（~8 / ~6 行） | 跨线隔离已有 `one_/two_` 前缀先例 |
| `knowledge_document / _content / _page` | 18 / 16 / 40 行，`utf8mb4_0900_ai_ci` | 归因与 join 基准表（F22） |
| `order_info / sys_user / t_user / chat_message` | 4 / 2 / 1 / 4312 行 | 无关既有表，**禁冒充备件库存源**（H11 复核仍成立） |

## C14 `knowledge_document` 列级 collation（归因三键可行性）

```
KCOL document_id | utf8mb4_0900_ai_ci | varchar
KCOL version     | null               | int          ← 与仓内 DDL 文件写的 VARCHAR(64) 不一致（库是 int）
KCOL status      | utf8mb4_0900_ai_ci | varchar
KCOL lifecycle_status | utf8mb4_0900_ai_ci | varchar  ← 仓内 DDL 文件无此列（库比 DDL 多列）
KCOL tenant_id   | utf8mb4_0900_ai_ci | varchar
KCOL dept_id     | utf8mb4_0900_ai_ci | varchar
KCOL device_id   | utf8mb4_0900_ai_ci | varchar
KCOL updated_at  | null               | datetime
```

> **新发现（R2 期间的附带事实，不在本轮修）**：`schema-knowledge-document.sql` 与**实际库结构已漂移**（`version` 类型不同、库多 `lifecycle_status/source/content_length` 等列、`source_system` 与 `source` 并存）。本轮**不改该 DDL**（越界），但据此确立硬约束：**新建表必须显式 `COLLATE=utf8mb4_0900_ai_ci`**，且"以 DDL 文件推断库结构"不可信 → 任何 join/归因结论必须以 `information_schema` 实测为准。

## C15 `two_` 前缀的代码级范式

```
two\TwoVectorChunkRepository.java:37  private static final String TASK_TABLE = "two_vector_index_task";
two\TwoVectorChunkRepository.java:38  private static final String CHUNK_TABLE = "two_vector_chunk_index";
application.yml:147  table-name: ${TWO_PG_VECTOR_TABLE:two_vector_store}
```

→ R2 落地写法：`TwoSparePartStockRepository` 内 `STOCK_TABLE = "two_spare_part_stock"`（常量集中，禁散写字符串）。**反例对照**：`knowledge\table\TableRecordRepository.java` 里 `d49_table_extract/d49_table_row` 是**硬编码字符串未常量化**（本轮不整改，登记 N10）。

## C16 守卫精确语义（用于更正 D-06/H8 的技术断言）

```
tool\ToolCatalog.java:138-145  写语义字段防漏入（作用于 allowedFields＝入参名）：
    lower.equals("action") || lower.equals("status") || lower.equals("newvalue") || lower.equals("command") || lower.contains("write")
```

> **更正**：R1 文档中"字段名 `stockStatus` 会撞 `forbiddenFields`/被守卫拒"的表述**不成立**——守卫是**等值比较**，只有裸 `status` 作入参名才被拒。字段名仍建议 `stockAvailability`，但理由改为**语义混淆/词汇族一致性**（与既有 `dataAvailability`、`TableCell.unit` 词族一致）。对应改动：§4 F23、§6 D-06（R2 理由更正）、§9 H8、§8.1 `SpareFieldWhitelistTest` 反例项。

## C17 跨线条款差异（one 线 C-6 在 two 线不存在）

```powershell
Select-String -Path (Get-ChildItem -Recurse -File -Include *.java,*.json,*.md $q) -Pattern '永久|非库存|不得用于|价格|price' | ...
```

- two 线命中仅：`rag\catalog\EmbeddingModelCatalog`（embedding 计费字段 `price`）、`prompt-templates\seed-templates.json` L7「不得编造订单状态、退款结果、政策条款、价格、配送时效或**任何系统查询结果**」。
- **结论**：one 线 D45 C-6「库存/价格语义永久不入本工具」的冻结条款**不存在于 two 线** → 本需求在 two 线契约可达（可建表做实值轨），one 线那套"仅设计规格件、零 DDL"的结论**不可互抄**（F21/D-16）；同时 `seed-templates.json` 的事实边界句被选为"禁猜库存"的**既有口径锚点**（D-11 R2 补充），禁另造话术。

## R2 新增/修订裁决（对应任务书 §6/§7.0/§9/§11/§14）

| 编号 | 裁决 | 依据 |
|---|---|---|
| **P0-1** | `TableQueryHit.documentId` 恒空串缺陷**前置修复**（SELECT 补 `te.document_id` + 键名 `document_id`），先 RED 后 GREEN | C9 + `TableDocumentIdRegressionTest` |
| **P0-2** | 表格档入口加**表存在性探测**（`information_schema`），不存在即 `TOOL_DATA_UNAVAILABLE`；**禁为历史表格轨建 `d49_*` 表** | C13 |
| **P0-3** | `TableRecordRepository` L167 注释（称 knowledge_document 为 general_ci）与实测 0900_ai_ci 冲突 → 更正注释；新表强制 0900_ai_ci | C13/C14 |
| **P0-4** | catalog `module` 错字与"备件仅 2 处"手抄锚点，在 v6 一并修 + 现算等值断言 | R1 C5/C7 |
| **P0-5** | `.gitignore` 缺 D49、三份 ledger 已入库、D48 pom 跨代改动 → 登记 + 步骤 0-1 回归留证（不阻塞） | R1 C2/C12 |
| **G-0** | 新增门禁：P0-1…P0-4 未全绿禁进功能轮，违例判该轮无效 | 用户 R2 指令① |
| **D-12/H1** | 新建表**必须 `two_` 前缀**，本轮唯一 `two_spare_part_stock`；H1 由"禁建表"改"有条件允许建一张表"（人工执行 DDL、无 DROP/无 DELETE 历史、夹具 `two-fixture-` 前缀） | C13/C15 + 用户 R2 指令② |
| **D-14** | 新表用与 `knowledge_document` **同名归因三键列**（`tenant_id/dept_id/device_id`）→ 复用 `requireDocumentVisible` 三键签名，service 鉴权分支 0 改动 | C14 |
| **D-15** | 库存时间载体改为**新列 `data_as_of`**，`updated_at` 仅行写入时间且禁投影进视图（原 D-02 的 `updated_at` 口径作废） | C13/C14（仓内无业务观测时点列） |
| **A5** | **废止**"为 `d49_table_*` 建表 IT"，其作用域并入 A2 的 `two_spare_part_stock` | D-12/D-13 |
| 预算 | mvn 上限 8 → **10**（Phase 0 三次含在内） | 三段执行序 |

## R2 更新后的未验证项（替换 R1 第 2/3 条，其余沿用）

1. **`two_spare_part_stock` 未建**（A2 未授权，本轮不建表）→ 档① 真值轨端到端仍 **NOT RUN**；任务书给的是 DDL 规格 + 建表后对账口径，非实测结论。
2. **collation 对账未做建表后验证**：C13/C14 证的是"既有表实测 collation 与注释冲突"，新表建好后的列级对账属执行轮动作。
3. **`data_as_of` 的写入源未定**：表建了也不等于有真值——夹具只能证明链路，真实盘点时点来源（工单/MES/人工）本仓无，属 N1 延续。
4. **R1 未验证项 1/4/5/6/7 全部继续有效**（未跑 mvn、`hit.documentId` 消费面未穷尽、Redis/PG 未连、未启动冒烟、"2 处"原始出处未溯源）。


---

# R2.1 授权执行留痕（用户回复"授权 A2 ,A4"，2026-12-02）

**动作性质变化（诚实声明）**：本轮起，"任务书轮零改动"纪律**按用户授权部分让位**——发生了 ① **库结构改动**：新建 1 张表 `two_spare_part_stock`（仅此一次 DDL，无 DROP、无历史表改动、无任何数据写入）；② **仓库状态改动**：`.gitignore` 追加 D49 条目 + 三份 ledger `git rm --cached`（**磁盘文件保留未删**）。仍**未执行 mvn、未 commit、未 push、未改任何主码/契约**。

## C18 执行前取证（已入库 ledger 定位）

```powershell
git -C $two ls-files | Select-String -Pattern 'temp_docs'
Get-Content "$two\.gitignore" | Select-Object -Last 12
Get-ChildItem -Recurse -File -Filter 'tool-ledger.jsonl' $two
```

实测（关键差异，修正 R1 的"三份 ledger 均已入库"表述范围）：

| 路径 | 是否入库 | 行数 |
|---|---|---|
| `D47/D47_ROFKRT/docs/temp_docs/D47/tool-ledger.jsonl` | **是** | 8 |
| `D48/D48_WOQADT/docs/temp_docs/D48/tool-ledger.jsonl` | **是** | 8 |
| `D49/D49_ROQOSPI/docs/temp_docs/D49/tool-ledger.jsonl` | **是** | 8 |
| `D46/D46_RODQT/docs/temp_docs/D46/tool-ledger.jsonl` | 否（被 `/D46/...` 规则忽略） | 4 |
| `docs/temp_docs/D48/tool-ledger.jsonl` | 否（被 `/docs/temp_docs/` 忽略） | 1 |
| `docs/evidence/D46/audit/*.jsonl`、`docs/evidence/D47/logs/ledger-d47-sample.jsonl` | **是，且属证据件，本轮不动** | — |

> `.gitignore` 已有 D46/D47/D48 三条模块级规则，但**忽略规则不影响已跟踪文件**，故 D47/D48 的 ledger 仍在库内——这正是"第 4 次复发"的机制根因：**补 ignore ≠ 出库**，必须配 `git rm --cached`。

## C19 A2 建表执行与回读（`ApplySpareDdl.java`，唯一 DDL）

```powershell
& 'D:\SoftwareInstall\JDK\JDK21\bin\java.exe' "-Dfile.encoding=UTF-8" -cp '<mysql-connector-j-8.0.31.jar>' `
  "$two\docs\temp_docs\D49\ApplySpareDdl.java" "$two\docs\temp_docs\D49\ddl\two_spare_part_stock.sql"
```

真实输出（全量存 `docs/evidence/D49/scan/ddl-two-spare-part-stock-applied.md`）：

```
STATEMENTS=1
APPLIED=OK
TABLE two_spare_part_stock collation=utf8mb4_0900_ai_ci
COL part_code | null=NO | varchar | utf8mb4_0900_ai_ci
COL stock_quantity | null=YES | bigint | -
COL data_as_of | null=YES | datetime | -
COL updated_at | null=NO | datetime | -
COL tenant_id | null=YES | varchar | utf8mb4_0900_ai_ci
COL dept_id | null=YES | varchar | utf8mb4_0900_ai_ci
COL device_id | null=YES | varchar | utf8mb4_0900_ai_ci
IDX idx_two_spare_avail (availability,data_as_of) / idx_two_spare_tenant (tenant_id,dept_id) / PRIMARY (id) / uk_two_spare_part_code (part_code)
ROWS=0
```

核对结论：表名符合 `two_` 前缀（D-12）；collation 与 `knowledge_document` 一致（F22/P0-3 预期达成，归因 join 不需显式 COLLATE）；`stock_quantity` 与 `data_as_of` 均可空（D-15 四态分离在库面成立）；**0 行 → 三要素仍无真值，档① 端到端仍待夹具 IT**（禁把"表建好"写成"库存可查"）。

## C20 A4 出库执行与复核

```powershell
Add-Content .gitignore  "/D49/D49_ROQOSPI/docs/temp_docs/"          # 新增条目（含中文说明行）
foreach($p in <三份 ledger>){ git rm --cached --quiet -- $p }        # 三次 exit=0
Test-Path -LiteralPath <磁盘路径>; (Get-Content <磁盘路径>).Count      # True / 8（三份均一致）
git ls-files | Select-String 'temp_docs'                            # 空
git status --short
```

`git status --short` 实测尾部状态：

```
 M .gitignore
D  D47/D47_ROFKRT/docs/temp_docs/D47/tool-ledger.jsonl
D  D48/D48_WOQADT/docs/temp_docs/D48/tool-ledger.jsonl
D  D49/D49_ROQOSPI/docs/temp_docs/D49/tool-ledger.jsonl
?? docs/evidence/D49/
?? docs/proj_docs/D49/
```

> 三条 `D `（staged deletion）是**预期状态**，等用户 commit（A7 未授权）。回滚它们（`git restore --staged`）会使事故复发；执行轮**禁**把磁盘上的 ledger 重新 `git add`。

## R2.1 后的状态与未验证项更新

1. **已闭合**：A2 建表（表结构与 collation 已实测对账）、A4 卫生（ignore + 出库）。任务书 H1/A2/A4/G-8/N1/状态模板/检查单已同步。
2. **仍未验证（禁写成已验）**：`two_spare_part_stock` 0 行 → 备件三要素端到端 NOT RUN；P0-1 缺陷**未修**（本轮不写主码）；Phase 0 三类回归锁未建；D48 模块 `test-compile` 未跑；mvn 全程未执行；启动冒烟未做；`data_as_of` 的真实写入源不存在。
3. **新增风险登记**：库内多了一张 `two_` 表，D50 若沿用需纳入"建表清单"；`.gitignore` 出现中文说明行（不影响规则匹配，已核对 git 行为）。

## C21 忽略规则真绿验证（不看"写了没"，看 git 行为）

```
git check-ignore -v "D49/D49_ROQOSPI/docs/temp_docs/D49/tool-ledger.jsonl"
  → .gitignore:57:/D49/D49_ROQOSPI/docs/temp_docs/   D49/.../tool-ledger.jsonl
git status --porcelain --untracked-files=all | Select-String 'ledger'
  → 仅剩 3 条 "D "（staged deletion），无 ?? 未跟踪项  ⇒ 规则生效，ledger 不会被再次误加
git diff --stat HEAD -- D47 D48 D49
  → 3 files changed, 24 deletions(-)（纯索引出库，磁盘文件各 8 行仍在）
```

> 结论：A4 是**机制级闭合**（ignore 命中 + 跟踪态解除），不是只补一行注释。主码/配置/契约面 `git diff` 为空，纪律未破。


---

# R2.2 追加留痕（用户新指令：新建件不带代际号；表名 one_/two_ 前缀隔离）

- 触发：用户 2026-12-02 追加——"所有新生成的源码文件名、配置文件名、表名，不推荐添加代际号 dxx/Dxx；特别是新建表名，必须用 one_/two_ 前缀隔离两仓；**从 D49 开始，以前的保持原样**"。
- 本轮动作：仅追加只读实扫与文档改写，**未再建表、未改主码/配置/契约、未 commit**。

## C23 D49 模块代际标识清点（新规的豁免作用域依据）

```powershell
$files = Get-ChildItem -Recurse -File -Include *.java,*.yml,*.yaml,*.json "$q\src"
foreach($f in $files){ [regex]::Matches((Get-Content $f.FullName -Raw),'(?i)\b(d4[0-9]_[a-z0-9_]+|D4[0-9]_[A-Za-z0-9]+|d4[0-9]-[a-z0-9-]+)\b') } | Group-Object Value
```

现算结果（去重按 token）：

| 类别 | token | 命中处数 | 分布 |
|---|---|---|---|
| 表名 | `d49_table_extract` | **20** | `knowledge/table/{ExtractedTable,TableRecordRepository,TableRecordService}` + `knowledge/vectorindex/{dto/ReconciliationReportView,service/DocumentVectorIndexService,service/VectorReconciliationService}` |
| 表名 | `d49_document_sync` | 17 | `e2e/E2eScenarioRunner`、`knowledge/sync/{DocumentSyncRepository,DocumentSyncRow,SyncRetryScheduler}`、`vectorindex/dto/ReconciliationReportView`、`two/TwoPgVectorConfiguration` |
| 表名 | `d49_admin_audit` | 10 | `e2e/PermissionMatrixRunner`、`knowledge/sync/{AdminAuditRepository,AdminAuditRow}`、`knowledge/table/TableController` |
| 表名 | `d49_table_row` | 10 | 同 extract 分布 |
| 表名 | `d49_auth_principal` | **6** | `access/{AuthPrincipal,AuthTokenHasher,PrincipalRepository}` + `application.yml` + `permission-side-effect-matrix.json` + `test/resources/application-e2e.yml` |
| 表名 | `d49_vector_index_task` | 1 | `vectorindex/service/VectorReconciliationService` |
| 非表 | `D49_SpringAI`(应用名) 2｜`d49-local-384-v1`(索引版本) 2｜`D49_SYNC_RETRY_ENABLED`/`D49_FAULT_INJECTION_*` 4｜`d49-rerank-call` 1｜`d49-tool-catalog` 1｜`D49_WOQADT`(catalog module 错字) 1｜`D47-2`(ToolCatalog 注释残留) 1｜`D49_EXP_RUN` 1 | — | — |
| 文件名 | 含代际的源码文件**仅 1 个**：`main/java/com/zl/d49/D49SpringAiApplication.java` | — | 另有既有 DDL 文件 `schema-chat-history.sql` 等本身无代际 ✓ |

> 合计 **6 张代际命名表 / 表名引用 64 处**（20+17+10+10+6+1）。**机制结论**：若把"禁代际号"写成全仓守卫，上线即 60+ 红（D48 D-17 同类事故）→ 守卫作用域必须收窄到"本轮新增文件清单"（H13/§7.6）。
> 附带发现：`ToolCatalog.java` 里残留 `D47-2` 注释编号、`application.yml:138` 有一条**已经提到"启用 two_ 存储前先补建并归档 docs/temp_docs/D49/ddl/"**的注释——说明仓内早有向 `two_` 命名收敛的意图，本次 R2.2 与既有意图一致。

## C24 库内 `one_/two_` 表名实测（既有隔离命名是否带代际）

```powershell
# SQL: table_name LIKE 'two\_%' OR 'one\_%' OR '%spare%'  （information_schema 只读）
DB two_spare_part_stock     | utf8mb4_0900_ai_ci   ← 本轮 A2 新建（合规：前缀 + 无代际）
DB two_vector_chunk_index   | utf8mb4_0900_ai_ci
DB two_vector_index_task    | utf8mb4_0900_ai_ci
DB one_document_chunk_index | utf8mb4_0900_ai_ci
DB one_document_vector_index| utf8mb4_0900_ai_ci
```

> **关键**：既有 4 张 `one_/two_` 表名**都不含代际号** → R2.2 不是新增负担，而是把仓内已存在的惯例升级为强制（表名即可判归属仓，代际号对隔离无贡献）。`%spare%` 检索仅此一张 → 无重名风险。

## R2.2 新增裁决（对应任务书 F25/F26/D-17/D-18/H13/§7.6/N11/N12/A8）

| 编号 | 裁决 | 依据 |
|---|---|---|
| D-17 | 新建件三类对象（源码文件名/配置文件名/表名）禁代际号；表另须 `two_` 前缀；**既有件保持原样** | C23/C24 |
| D-18 | 身份表命名冲突冻结：代码硬编码 `d49_auth_principal`(6 处) vs 新规 `two_auth_principal` → 本轮不建身份表，迁移单列 A8 | C23 |
| H13 | 违例定义与守卫实现（作用域＝新增清单，双臂） | §7.6 |
| N12 | **跨仓提醒**：one 线记忆里的 `one_d49_spare_stock` / `one_d49_auth_principal` 与 R2.2 冲突 → one 线侧须同步为 `one_spare_part_stock` / `one_auth_principal`（未执行则改 DDL 名，已执行则登记豁免）；本文件不代改 one 线 | 偏好 p1_AVuecUK-PZ4 |

## R2.2 未验证项（追加）

1. **表名合规只做了字面校验**：`two_spare_part_stock` 的 collation/列结构已实测（C19），但"表名即可判仓"的跨仓冲突排查只在 two 侧库做过——one 仓是否另有同名表未查（不同库/不同仓，风险低）。
2. **未做全仓改名影响评估**：A8 若授权，需先跑 `d49_*` 的 64 处引用逐点影响面（含 e2e 夹具 SQL、matrix 断言、`countFixtureRecords`），本轮仅给处数与分布，未给逐点结论。
3. R1/R2.1 的未验证项全部继续有效（mvn 未跑、P0-1 未修、夹具未插、端到端 NOT RUN）。

## C25 跨仓同库实测（R2.2 的根因证据）

```powershell
Get-ChildItem -Recurse -File -Include application*.yml 'E:\AI\project\AI-Learning-one\M4-Java' |
  Select-String 'jdbc:mysql://[^\s"]+' | Select-Object -First 3
Get-ChildItem -Recurse -File -Include *.sql 'E:\AI\project\AI-Learning-one\M4-Java' |
  ForEach-Object { [regex]::Matches((Get-Content $_.FullName -Raw),'(?i)CREATE TABLE(?: IF NOT EXISTS)?\s+`?([A-Za-z0-9_]+)`?') }
```

- one 线 `D45/D45_TC_PASM`、`D46/D46_RODQT`、`D47/D47_ROFKRT`（及 D48/D49）的 datasource 逐字均为 **`jdbc:mysql://127.0.0.1:3306/ai_db`** → **两仓共库**，模块目录名还同名（两边都有 `D49/D49_ROQOSPI`）。
- one 线唯一带前缀的建表 DDL：`schema-one-document-vector-index.sql` → `one_document_chunk_index` / `one_document_vector_index`（**前缀 + 无代际号**，与本规范同构）。
- 与 C24 合并结论：**`two_spare_part_stock` 与 one 侧未来的 `one_spare_part_stock` 在同一库里靠"行首前缀"分仓；若沿用 `d49_spare_part` 这类代际名，则两仓同名同库必串味**（D46 串味教训的库面版本）。
- 冲突提醒已落任务书 N12：one 线记忆中的 `one_d49_spare_stock` / `one_d49_auth_principal`（带代际）建议改 `one_spare_part_stock` / `one_auth_principal`（one 线侧动作，本轮未碰 one 仓任何文件）。

## C26 措辞校准与会话作用域（用户确认"做的对，本会话只负责 two 仓库，不用负责 one 仓"）

1. **命名令按用户原话强度分两级落契约**（此前我写成一律"禁"，偏严）：
   - **硬（必须）**：新建**表名**——带 `two_` 前缀且不含代际号 → `SpareNamingGuardTest` 违反即红（H13）。
   - **软（不推荐）**：新建源码文件名/类名、配置文件名、配置键——默认不带代际号 → 守卫只出警告并留痕，不判红（新增 H14 专门禁止"把不推荐实现成必红"）。
   - **不受此限**：证据件与文档文件名（`docs/evidence/D49/**`、`D49-01-*.md`、`logs/D49/`），及既有资产（`d49_vector_store`/`com.zl.d49` 包/`D49_ROQOSPI` 模块目录）。
2. **会话作用域**：本会话只负责 **two 仓**。one 仓相关（`one_spare_part_stock`/`one_auth_principal` 改名建议）仅作为 N12 **跨仓提醒留档**，本会话不读取其结论作裁决、不改其文件、不代做验证；上一轮对 one 仓的两次操作均为**只读**（datasource 与 DDL 文件名检索），未写入。

## C27 作用域修正与文件位置变更（用户："本会话窗口主要负责制定 two 仓库的项目迭代任务书，不进行实际迭代"）

**实测（15:12 复核）**：

| 路径 | 状态 |
|---|---|
| `docs/temp_docs/D49/D49-项目迭代任务书Prompt-备件库存只读查询.md` | **存在，100405B / 547 行，mtime 15:11** ← 任务书现处此路径（用户已从 `proj_docs` 移入 `temp_docs`，与"仅作发送用附件"一致） |
| `docs/proj_docs/D49/` | 目录存在但**为空**（故 `git status` 不再显示 `?? docs/proj_docs/D49/`；git 不跟踪空目录） |
| `docs/evidence/D49/scan/ddl-two-spare-part-stock-applied.md` | 存在，仍为 A2 建表的唯一库面证据 |
| 其余 temp 脚本 | `SpareProbe/CollationProbe/ApplySpareDdl/TwoTableCheck.java` + `ddl/two_spare_part_stock.sql` 均在，未删 |

**已发生的越界动作（本会话不再追加，也不自行回退）**：A2 建表 1 张（0 行）、A4 索引/`.gitignore` 改动（3 条 staged deletion + 1 行 ignore）。主码/配置/契约 `git diff HEAD -- "*/src/*"` 为空。回退三选项已写进任务书 R2.3 段，由用户择一。

**本会话后续动作白名单（自 R2.3 起）**：只读实扫（含 `information_schema` 只读查询）｜写改任务书与本留痕｜交付文件。**黑名单**：mvn 任意目标、任何 DDL/DML、`git add/commit/rm/restore/checkout`、真实模型调用、删除 `temp_docs`。

**措辞校准记录**：R2.2 原先我把三类对象统一写成"禁带代际号"，与用户原话（表名=必须带前缀且不带代际；源码/配置文件名=**不推荐**加代际）强度不符 → 已改为**硬/软两级**并新增 `H14`（禁止把"不推荐"实现成"必红"）；§7.6 规则表、头部 R2.2 条目、`SpareNamingGuardTest` 描述三处同步。
