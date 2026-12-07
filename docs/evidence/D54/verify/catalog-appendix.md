## 附录一　工具目录与挂载集对账表（A14：由脚本从 JSON 现读 + 代码反射生成）

- 权威源：`tool-catalog.json` **catalogVersion=v7**，19965 B；`catalogId=d54-tool-catalog`；`updatedAt=2026-12-04`；顶层键 `catalogVersion, catalogId, module, updatedAt, policy, tools, reasonCodes`。
- **骨架残留错值登记**：`module = "D54/D54_WODAIK"`，与实建模块 `D54_ToolCalling_SA` **不符**（L1 冻结件，本代未改，见 scan 件 §9 发现 1）。
- 权限矩阵：`permission-side-effect-matrix.json` 32036 B（matrixVersion=v7）；testCases 32 条；`notImplemented` 在册清单 12 条（本代零扩值，矩阵零改动）。
- HTTP 面反射：Controller **21** 件，类级 `@RequestMapping` **14** 处，方法级映射 **53** 处（本代独立计数，未沿用前代数字）。
- 挂载集判定：本代 T-B 实测挂载名集 == catalog 名集（7 枚全挂载，`Disabled*` 零抢注）；守卫日志 `mounted=[...]` 逐字见 `..\demo\step1-mount.json`。

| toolName | title | riskLevel | sideEffect | timeoutMillis | maxResultItems | backingPort | 入模型挂载集 | 对应 HTTP 端点 | dataAvailability（截断） |
|---|---|---|---|---|---|---|---|---|---|
| `search_fault_manual` | 故障手册检索 | R1_READONLY_STATIC | NONE | 3000 | 5 | `FaultManualSearchPort` | **是** | `POST /api/v1/tools/invoke`（单入口，toolName 在请求体）；目录面 `GET /api/v1/tools/catalog`、`GET /api/v1/tools/search_fault_manual/schema` | REAL |
| `get_device_status` | 设备状态检索 | R2_READONLY_SCOPED | NONE | 3000 | 5 | `EquipmentQueryPort` | **是** | `POST /api/v1/tools/invoke`（单入口，toolName 在请求体）；目录面 `GET /api/v1/tools/catalog`、`GET /api/v1/tools/get_device_status/schema` | SESSION_DERIVED |
| `query_ticket` | 工单查询 | R2_READONLY_SCOPED | NONE | 3000 | 5 | `TicketQueryPort` | **是** | `POST /api/v1/tools/invoke`（单入口，toolName 在请求体）；目录面 `GET /api/v1/tools/catalog`、`GET /api/v1/tools/query_ticket/schema` | SESSION_DERIVED |
| `get_ticket_detail` | 工单候选详情 | R2_READONLY_SCOPED | NONE | 3000 | 5 | `TicketDetailPort` | **是** | `POST /api/v1/tools/invoke`（单入口，toolName 在请求体）；目录面 `GET /api/v1/tools/catalog`、`GET /api/v1/tools/get_ticket_detail/schema` | SESSION_DERIVED |
| `query_spare_part` | 备件查询 | R1_READONLY_STATIC | NONE | 3000 | 5 | `SparePartQueryPort` | **是** | `POST /api/v1/tools/invoke`（单入口，toolName 在请求体）；目录面 `GET /api/v1/tools/catalog`、`GET /api/v1/tools/query_spare_part/schema` | TABLE_DERIVED（档①，two_spare_part_stock 在场… |
| `get_spare_part_stock` | 备件库存详情 | R2_READONLY_SCOPED | NONE | 3000 | 5 | `SparePartStockPort` | **是** | `POST /api/v1/tools/invoke`（单入口，toolName 在请求体）；目录面 `GET /api/v1/tools/catalog`、`GET /api/v1/tools/get_spare_part_stock/schema` | TABLE_DERIVED（档①真值——stockUpdatedAt=data_… |
| `create_ticket_draft` | 工单草稿创建 | R4_WRITE_SCOPED | DB_WRITE | 3000 | 1 | `CreateTicketDraftToolAdapter` | **是** | `POST /api/v1/tools/invoke`（单入口，toolName 在请求体）；目录面 `GET /api/v1/tools/catalog`、`GET /api/v1/tools/create_ticket_draft/schema` | WRITE_DRAFT_ONLY（写面在场即 LOCKED——本工具不依赖任何读… |

**与挂载集的差异标注（§6 要求）**：7 枚全部入挂载集（无排除项）；但写面 `create_ticket_draft`
在演示链中"生成草稿后不得自动批准"——审批走独立 HTTP 面 `POST /api/v1/ticket-drafts/{draftId}/approval`
（`decision` 封闭字面量仅 `APPROVED`/`REJECTED`），模型侧无任何审批出口（I6）。

### schema 文件对账（`ConvertFrom-Json` 之外，逐件字节现读）

| schema 文件 | 字节 | catalog `schemaRef` 是否指向 |
|---|---|---|
| `search_fault_manual.schema.json` | 2418 | `classpath:tool-catalog/schema/search_fault_manual.schema.json` → 在位 |
| `get_device_status.schema.json` | 1764 | `classpath:tool-catalog/schema/get_device_status.schema.json` → 在位 |
| `query_ticket.schema.json` | 2070 | `classpath:tool-catalog/schema/query_ticket.schema.json` → 在位 |
| `get_ticket_detail.schema.json` | 1767 | `classpath:tool-catalog/schema/get_ticket_detail.schema.json` → 在位 |
| `query_spare_part.schema.json` | 1817 | `classpath:tool-catalog/schema/query_spare_part.schema.json` → 在位 |
| `get_spare_part_stock.schema.json` | 1426 | `classpath:tool-catalog/schema/get_spare_part_stock.schema.json` → 在位 |
| `create_ticket_draft.schema.json` | 3211 | `classpath:tool-catalog/schema/create_ticket_draft.schema.json` → 在位 |

> 桥接件的 `inputSchema` 取上述文件**原文字节**，构造期断言
> `ToolCatalogLoader.sha256Hex(原文) == catalog.schemaSha256(name)`，未生第二份 schema 文本（A24）。

## 附录二　`ResultCode` 审批轴实测值（本代真库取到值，非文档推断）

| 码 | 名称 | 本代是否实测到 | 触发条件（实测） |
|---|---|---|---|
| 200 | `SUCCESS` | 是 | 首次生效裁决（S18 / S18b 臂②） |
| 201 | `APPROVAL_IDEMPOTENT_REPLAY` | 是 | 同人+同审批人+同草稿+同决策重放（S18b 臂③） |
| 4003 | `APPROVAL_ARGS_INVALID` | 是 | `decision` 非封闭字面量（写 `REJECT`，S18b 臂①，零台账行） |
| 4031 | `APPROVAL_FORBIDDEN` | 否（未触发） | 非 ADMIN 审批轴（本代未构造该臂，NOT RUN） |
| 4042 | `APPROVAL_DRAFT_NOT_FOUND` | 否（未触发） | 草稿不存在 / 跨租户同型同码 |
| 4095 | `APPROVAL_ALREADY_DECIDED` | 是（早期轮次） | 草稿已非 PENDING 的败方路径（run6/7/8 残行组合触发） |
| 4096 | `APPROVAL_TICKET_EXPIRED` | 否（未触发） | TTL 过期后申请（本代未构造过期臂） |
| 4097 | `APPROVAL_IDEMPOTENCY_CONFLICT` | 是（早期轮次） | 同幂等轴不同决策（运行位隔离后由 4095 侧承接） |
| 5003 | `APPROVAL_AUDIT_UNAVAILABLE` | 否（未触发） | 审计载体不可写 |

> 计数口径：`ResultCode` 共 **23** 值（现场读源点数 + 编译期断言，不用正则计数）。

