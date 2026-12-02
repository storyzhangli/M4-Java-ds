# logs/db-raw-outputs.md｜真库探测/夹具原始输出汇编（本轮执行件）

统一连接：`jdbc:mysql://127.0.0.1:3306/ai_db`，root / MYSQL_PASSWORD（fallback
本地默认，测试环境口径，禁描述为生产适用）；工具件均在 `docs/temp_docs/D49/`。

1. **Phase 0 库面复核**（RecheckStockTable，详见 scan/db-table-probe.md）：
   - `two_spare_part_stock` 存在 / 0900_ai_ci / 0 行 / **15 列**（§7.3 列 14+未列
     `updated_at DATETIME(6) NOT NULL`（无默认值，D49-E4 登记））
   - `d49_table_extract/d49_table_row` 不存在（档①历史轨表级 NOT RUN 依据）
   - `knowledge_document` 18 行；列级三键 0900_ai_ci 复核通过
   - ai_db 全表 48 张（编制轮 45→48 动态漂移登记）
2. **夹具清理件**（PurgeFixtureResidue，IT 首轮误前缀残留处置）：
   `before count=2 → deleted=2 → after count=0`（精确 IN ('two-fix-db1','two-fix-db2')）
3. **IT 终态**（SpareStockFixtureTest 内断言，mvn 绿承载）：插入 2 行→三读链路
   回读等值→deleteFixtures 前缀清理→count==baseline(0)。
4. DATETIME 回读类型 = `java.time.LocalDateTime`（connector-j 8.0.31 JDBC 4.2 默认，
   D49-E4 关联登记）。
