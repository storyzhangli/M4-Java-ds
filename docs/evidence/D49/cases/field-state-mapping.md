# field-state-mapping.md｜三要素×档位/状态全表（§7.3 口径）

视图 = `SparePartStockView` 12 列白名单投影（STOCK_COLUMNS）；`updated_at`/
`created_at` **不在列**（F24/D-15：行写入时间≠库存盘点时点，禁投影防冒充）。

| 场景 | status | reasonCode | stockQuantity | stockUnit | stockUpdatedAt(=data_as_of) | stockAvailability | dataFreshness | stockNote 关键语 |
|---|---|---|---|---|---|---|---|---|
| 档①行在·qty>0 | TOOL_OK | — | 原值 number | 原值或 null | 原值（LocalDateTime→ISO） | IN_STOCK | FRESH/STALE/UNKNOWN 按阈值 | STALE 时含「截至」 |
| 档①行在·qty=0 | TOOL_OK | — | 0 | 同上 | 同上 | **OUT_OF_STOCK**（真值，非 UNKNOWN） | 同上 | — |
| 档①表在·行缺 | TOOL_EMPTY | TOOL_EMPTY | null | null | null | UNKNOWN | UNKNOWN | 空结果语义，禁"有货"暗示 |
| 档②表缺·文档锚在 | TOOL_DATA_UNAVAILABLE（service 面） | TOOL_DATA_UNAVAILABLE | null | null | null | UNKNOWN | UNKNOWN | 「库存数据面未建立（语料无库存数值记载，实测佐证）」（D49-E3 修后零数字版） |
| 档③双无源 | TOOL_DATA_UNAVAILABLE | TOOL_DATA_UNAVAILABLE | null | null | null | UNKNOWN | UNKNOWN | 同上+禁用建议文案 |
| 越权/无身份 | DENIED_SCOPE/DENIED_CONTEXT | 同左 | null | null | null | UNKNOWN | UNKNOWN | 无业务数据面 |
| 源故障（SQL/连接/解析） | TOOL_UPSTREAM_ERROR | 同左 | null | null | null | UNKNOWN | UNKNOWN | 故障语义，禁降级 EMPTY/UNKNOWN 数据（KP3） |

## dataFreshness 判定（权威=freshnessOf）

- 阈值 `app.tool.spare.stale-after-days`（test yml 冻结）；比较符 `>`：
  **恰等阈值=FRESH**（边界臂已测，SpareStaleDataTest）。
- `data_as_of=NULL` → UNKNOWN（禁拿 updated_at 顶替）。
- 列读失败 → UPSTREAM_ERROR 上抛，禁静默 UNKNOWN（降级伪装=违 KP3）。

## StockAvailability 三值封闭（`port/model/StockAvailability.java` 实读）

`IN_STOCK`（数量真值>0，仅档①可判）/ `OUT_OF_STOCK`（真值恰=0，与 null 严格
区分）/ `UNKNOWN`（无源/面不可达/数量缺失）。**无**第四肯定态——把"不知道"写成
"无货"正是本轮负向用例要杀死的形态；模型侧越过 Tool Result 的推断由 description
「不得据此判断」文案阻断（需求③）。
