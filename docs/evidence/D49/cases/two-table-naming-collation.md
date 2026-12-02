# two-table-naming-collation.md｜表命名与 collation 依据链（D-12/F22 落档）

## 命名结论：`two_spare_part_stock`

| 依据 | 内容 |
|---|---|
| 用户新规（记忆 p1_AV5-meOHnsY） | 新建表必须 one_/two_ 前缀且不带代际号（自 D49 生效） |
| F20 | two 线既有范式实证：`TwoVectorChunkRepository` L37-38 常量 `two_vector_*`；库内实存两张 |
| F26 | 库内 `two_/one_/%spare%` 检索 5 张全部无 d4x——新规是把既有惯例升级为强制 |
| F27 | **one 线与 two 线连同一 MySQL 库 `ai_db`** → 前缀是两仓唯一隔离手段；`%spare%` 仅此一表，未侵占 one 侧命名空间 |
| 实现 | 表名以 `static final` 常量集中于 `TwoSparePartStockRepository`（沿用 F20 写法）；SpareNamingGuardTest 硬断言新建 SQL 常量匹配 `^two_` 且不含 `\b[dD]4[0-9][_-]` |

## Collation 结论：`utf8mb4_0900_ai_ci`（禁 general_ci）

| 依据 | 内容 |
|---|---|
| F22 实测 | `knowledge_document` 三键列均 0900_ai_ci（information_schema 列级）；仓内 DDL L24-25 同值 |
| 反证 | `d41–d44_table_extract` 历史表确为 general_ci，其 join 被迫两侧显式 `COLLATE` 归一（TableRecordRepository L174-175）——新表若建 general_ci 与 knowledge_document 归因 join 必报 **1267** |
| 注释失准登记 | L167 注释把历史表格表 collation 说成 knowledge_document 的（注释≠事实，契约/实测优先元规则）；**未顺手改**（跨代注释清理=D50 专题） |
| 结案对账 | `logs/probe-d49-table-exists.txt`：15 列字符列全 0900_ai_ci ✓ |

## 诱饵与禁区

- one 线诱饵表 `java_demo.ai_m1_stock`：禁用令登记（D49-one 记忆口径，two 侧同样
  禁引用——与本需求无任何契约关系）。
- `order_info/sys_user/t_user`（F19）：无关既有表，禁冒充备件库存源（H11）。
- 身份表 `d49_auth_principal`：既有代码硬编码 6 处，改名属 A8 授权面，本轮未建未改
  （D-18），G-7 档位日志臂因此 NOT RUN。
