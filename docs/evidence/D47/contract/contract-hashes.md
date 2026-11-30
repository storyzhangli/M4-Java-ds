# D47 契约 SHA-256 对账（整改轮重锁 v4；2026-11-30）

## 当前权威锁（整改轮：catalog v4 / schema v4 / matrix v3）

| 文件 | SHA-256 |
|---|---|
| tool-catalog.v4.json | a5217f0ea47d1f3805b6fed61d642df83d0544566b778a31d824f77c16a0080e |
| search_fault_manual.schema.v4.json | 1c5b0e47ad646f5f70f2d4ea81a8cf6905c50aa4f88babc9e38a0e93e4ae6b15 |
| permission-side-effect-matrix.v3.json | d44343c8dc9348532a804d44daad3fcdab1e97bf592689384fa1e67ed67b6c79 |

- 三件均与 `D47/D47_ROFKRT/src/main/resources/tool-catalog/` 源文件**逐字节一致**（Get-FileHash 双侧 True，整改轮实测）。
- 整改轮变更点：catalog permissionRule 重写（前移语义 + 归因三态 + 词面 LEXICAL 声明；maxArgLength=200 与 schema maxLength 口径闭合）；schema 新增 `x-permission-rule`；matrix 升 v3（新增 T-P11/T-P12 用例、notImplemented 补向量接入与真实 ChatModel 两项）。
- 校验纪律（R02 教训本轮再验证）：契约 JSON 任何机械编辑后必须 `ConvertFrom-Json` 回验——整改轮 run2 曾因 PS 行替换误加尾逗号导致 TOOL_CATALOG_LOAD_FAILED 全红，修复过程登记 fix-summary.md。

## 历史锁（R01/R02，保留禁改写）

| 文件 | SHA-256 | 状态 |
|---|---|---|
| permission-side-effect-matrix.json（R01） | 88dc53bf…（前缀记录） | 被 R02 去重取代 |
| permission-side-effect-matrix.json（R02 去重后） | 027f5b43663d9ec6a2381f0181c6c15db5f37dc4a8d98d923e0a2cdf7e5656b8 | 被整改 matrix v3 取代 |
| search_fault_manual.schema.json（R02） | ee4d24d1fbee4b7e178cd0f94bab83e3dde2b3fa70f85f3064e537c10547222e | 被整改 schema v4 取代 |
| tool-catalog.v3.json（R01/R02） | b576d0e9098087a1fdf36e3faa639e5337b33523aa98f54e55ec3ebe037b4d7b | 被整改 catalog v4 取代 |

- 源路径：D47/D47_ROFKRT/src/main/resources/tool-catalog/
- 本文档格式修正：R02 版历史表行缺 Markdown 管道符（渲染破损），本次以引用表形式补全，SHA 值未改动。
