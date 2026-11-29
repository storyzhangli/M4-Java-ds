# D46 契约 v2 哈希清单与新旧对照

- 轮次：D46 R01（只读设备查询工具·数据可用轮）
- 基线：仓 `M4-Java-ds`，HEAD `f381ba9`（骨架提交），本轮工作区未 commit（H11）
- 计算时间：2026-11-29（PowerShell `Get-FileHash SHA256`，小写十六进制）
- 路径根：`D46/D46_RODQT/src/main/resources/tool-catalog/`

## 1. v2 全件 SHA256（实测）

| 文件 | SHA256 | 字节 |
|---|---|---|
| tool-catalog.json | `ce7a5ac0d8e78685cf572eb0a33d49a5ebea6f59e6b247954788b035bd6f6cb4` | 7518 |
| permission-side-effect-matrix.json | `e7379e40c0c83516867ecd0205fe3694ceca0cc15e06090c3065da77d2cd0c96` | 8708 |
| schema/get_device_status.schema.json | `5504958e7ffa4956b90c5f8bbe6979f1b8339fd65dbba8cd8d2d287c88c51ec6` | 1768 |
| schema/query_spare_part.schema.json | `d9dc2d6daa4a040c4c674232314d7fb84cee3fb6741136a93d16adad8b5b447c` | 1297 |
| schema/query_ticket.schema.json | `48cab0b96cb60875e32b4e7f0bc26f96566d4a84ea94798e69ad02478a5355b4` | 1773 |
| schema/search_fault_manual.schema.json | `dc9c107b404cfec2745ab437025c996164b84774b26f5c2cb5bfd65868c78a00` | 1700 |

## 2. v1（D45）对照（引 D45 evidence\contract\contract-hashes.md 留痕）

| 文件 | v1 SHA256（D45） | v2 变化 |
|---|---|---|
| tool-catalog.json | `b2d666c77b1253557c7473d15ea647e46035e50224c2747b8a10a4d183636f12` | 版本 1→2；get_device_status `dataAvailability` 由 SESSION_EMPTY 语义升 **SESSION_DERIVED**；描述三点同步 |
| permission-side-effect-matrix.json | `5e89c76690a4ba70b6a8f5c063fd6d11e116d47324a8c656f87b20556a139cdd` | rows 20 列结构不变；get_device_status 行 possibleReasonCodes 增 **TOOL_UPSTREAM_ERROR**；requiresAuthorization 列语义沿用 D45 修正口径（新授权需求状态） |
| schema/get_device_status.schema.json | （v1 见 D45 表） | 仅版本字段/描述随 catalog v2 同步；pattern `^[A-Za-z0-9._-]{4,64}$`、additionalProperties:false、禁 5 身份字段 **逐字节未动** |
| 其余 3 枚 schema | （v1 见 D45 表） | **未触碰**（本轮改动面仅 get_device_status 轴） |

## 3. 对账结论

- catalog v2 / matrix v2 与主码 `ToolRegistry`、`ToolInvokeService`、契约测试 `DeviceToolContractV2Test`（6 用例）三方一致：见 regression\regression-R01.md §3。
- schema 未变面（3 枚）SHA 可与 D45 清单直接比对，无需重验（改码时零写入实证：git status 仅 6 个 M 文件，其中契约类仅 catalog/matrix/get_device_status.schema 三件）。
