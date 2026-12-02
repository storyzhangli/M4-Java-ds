# 缺陷取证：TableQueryHit.documentId 恒空串（F09 / P0-1）｜D49 R01

## 1. 现象与影响链

- **现场**：`TableRecordRepository.queryByColumnValue` 的 join SQL 投影列清单
  （改前）：`te.id AS table_id, te.page_number, te.table_index, te.version,
  tr.row_index, tr.cells_json`——**无 `te.document_id`**；
  `TableRecordService`（改前 L341）以 `row.getOrDefault("documentId", "")`
  camelCase 键读取——双错配（列没选 + 键名风格不符 snake_case）。
- **影响**：`TableQueryHit.documentId` 恒 `""` → 一切"按行反查所属文档"的下游
  （归因三态、引用回链、档①历史表格轨）拿不到锚。
- **为何本轮必修**：D49 备件档①历史轨（`legacyTrackViews`）以
  `hit.documentId()` 作归因入口——若不修，接表格轨之日即静默 fail-closed
  全拒（UNKNOWN 归因），且缺陷形态是"空串"而非异常，最难在测试外发现。

## 2. RED 证据（修复前）

`phase0-red-mvn.log` 摘录：

```
[ERROR] Tests run: 4, Failures: 3 ... TableDocumentIdRegressionTest
  joinSqlMustProjectDocumentIdColumn —— Expecting actual not to be null（SQL 未投列）
  （另两臂经基座修正后复跑取得有效 RED：mockito varargs 假绿形态不作数）
```

## 3. 修复（最小改动，各 1 行语义 + 注释）

- `TableRecordRepository.queryByColumnValue`：SELECT 增 `te.document_id`
- `TableRecordService` hit 构造：`row.getOrDefault("documentId","")` →
  `row.getOrDefault("document_id","")`
- join 两侧 `COLLATE utf8mb4_general_ci` **未动**（H9：跨代 SQL 不顺手改）

## 4. GREEN 证据（修复后）

`phase0-green-mvn.log`：`Tests run: 4, Failures: 0`。断言臂：
①join SQL 文本含 document_id（守卫臂）；②4 行命中 documentId 非空且等值入参
（行为臂）；③toView 面现状绿锁；④孤儿检测面现状绿锁。

## 5. 基座要点（教训制度化）

行投影由**内存 fake 子类按 SQL 列清单现场裁剪**——"没 SELECT 的列拿不到"与真库
行为同型；Mockito stub JdbcTemplate varargs 方案已证伪（matcher 不命中→静默空
集合→以"空列表"意外红/绿，非缺陷本体信号）。D49 全部测试禁再用后者。
