# cases/it-two-fixture-reconciliation.md｜真库夹具对账（D-13④）

| 步骤 | 操作 | 实测 |
|---|---|---|
| 基线 | `SELECT COUNT(*) FROM two_spare_part_stock` | 0 行（A2 建表后基线） |
| 插入 | 2 行（`two-fixture-db1` qty=12/`two-fixture-db2` qty=0） | affected=1+1 |
| 回读 | queryByModelOrKeyword("CNC-850") | 2 行；qty 12/0 原值；unit 套/null；data_as_of **LocalDateTime**（驱动 4.2 行为，D49-E4 关联登记）；无 updated_at/created_at 键（投影防呆真库臂） |
| 首轮异常 | 插入报错 `Field 'updated_at' doesn't have a default value` | A2 DDL 第 15 列 NOT NULL 无默认（§7.3 未列）——夹具显式给值，不改表（建表授权已用毕） |
| 首轮残留 | part_code 误用 `two-fix-` 前缀 → deleteFixtures LIKE 'two-fixture-%' 不中，2 行滞留 | **守卫真实生效反证**（前缀纪律是清理唯一判据） |
| 清理 | `PurgeFixtureResidue.java` 精确 IN ('two-fix-db1','two-fix-db2') | before=2 → deleted=2 → **after=0**（原始输出见下） |
| 终态 | 复跑 `SpareStockFixtureTest` @AfterAll 对账 | count 归 0 = baseline ✓（phase2-green-mvn.log 1 例绿） |

原始输出（java 直连，非声称）：

```
before count=2
deleted=2
after count=0
```

工具件：`docs/temp_docs/D49/PurgeFixtureResidue.java`（可复用一次性件，只删精确
IN 清单，禁碰其它行）。
