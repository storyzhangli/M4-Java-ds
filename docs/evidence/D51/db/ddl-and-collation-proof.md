# D51 建表与 collation 取证（P3）

作用域：`two_ticket_draft` 建表执行留痕 · collation 一致性 · 索引结构 · 与既有表的关系。
执行时间：2026-12-04（本机）；执行账号：`application.yml` 占位默认（口令未落任何文件）。
原始输出：`docs/evidence/D51/db/ddl-apply-stdout.txt`（3530 B，第 2 次复跑）· 首次执行输出被同文件覆盖前已核对内容一致（差异仅「执行前存在性 0→1」，见本文 §2）。

## 1. 授权与执行方式

| 项 | 事实 |
|---|---|
| 建表授权 | 用户 2026-12-04 P0 拍板 D-01 全批（建表 + 扩枚 + 改守卫），记录于 `docs/evidence/D51/scan/D51-rescan-facts.md` §7 |
| DDL 来源 | `D51/D51_WODAIK/src/main/resources/db/schema-two-ticket-draft.sql`，与任务书 §7.4 草案**逐字段一致**（列 14、约束 4、无增删） |
| 执行器 | `docs/temp_docs/D51/D51DbDdlApply.java`（一次性工具，非工程源码，不在 `src/main` 编译面内） |
| 通道 | JDK 21 单文件源码模式 + `mysql-connector-j-8.0.33.jar`，绕开 Spring 容器，避免装配失败伪装成「建表失败」 |
| 口令注入 | 从 `application.yml` 的 `${MYSQL_PASSWORD:...}` 占位符**现取**入 `$env:PROBE_PW`，进程结束 `Remove-Item`；禁把明文复制进任何新增文件（本仓既有明文仅 yml 一处，属前代资产，本轮未新增泄漏点） |

执行器自带两道机器闸（不是口头承诺）：

1. **黑名单**：语句本体（去 `--` 行注释、去 `COMMENT '...'` 字面量）不得含 `DROP` / `TRUNCATE` / `ALTER TABLE` / `DELETE FROM` / `INSERT INTO` / `GRANT` / `REVOKE`；
2. **正向白名单**：每条待执行语句必须以 `CREATE TABLE IF NOT EXISTS` 开头，否则拒执行。

> 首跑曾因黑名单把裸词 `UPDATE` 当危险词而误 ABORT——DDL 里的 `ON UPDATE CURRENT_TIMESTAMP(6)` 是列属性语法，不是数据更新语句。修正为「正向白名单为主、语句级黑名单为辅」，教训记 ADR 第 8 节。

## 2. 执行结果

| 判据 | 实测 | 判定 |
|---|---|---|
| DDL 安全扫描 | PASS（两次跑均过） | PASS |
| 执行前 `two_ticket_draft` 存在性（`information_schema` COUNT） | 首跑 0 / 复跑 1 | 与库面事实一致 |
| `executeUpdate` 返回 | `rc=0`（DDL 无行数语义，非失败指标） | 不以 rc 判成败 |
| 执行后存在性 | 1 | PASS（建表成功） |
| 表行数基线 | 0 | 空表建表，未夹带数据 |
| 全库表数 | 51（`two_*` 4 张：`two_spare_part_stock`、`two_ticket_draft`、`two_vector_chunk_index`、`two_vector_index_task`） | 库面差异＝只多一张空表 |
| DDL 幂等性 | 复跑 `IF NOT EXISTS` 未报错、结构未变 | PASS |

## 3. SHOW CREATE TABLE 回读（权威结构）

```sql
CREATE TABLE `two_ticket_draft` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `draft_id` varchar(64) NOT NULL COMMENT '对外标识，前缀 DR-；禁与 D48 候选前缀 CAND- 同形',
  `idempotency_key` varchar(64) NOT NULL COMMENT '幂等键全文；写入后不可变，全轮禁 UPDATE 本列',
  `tenant_id` varchar(64) NOT NULL COMMENT '服务端可信身份轴（AuthContextHolder）；禁来自请求体自报值',
  `actor_user_id` varchar(64) NOT NULL COMMENT '同上',
  `device_identifier` varchar(128) NOT NULL COMMENT '业务键：设备标识；无源禁造码',
  `fault_code` varchar(64) NOT NULL COMMENT '业务键：故障码；无源禁造',
  `fault_window_bucket` bigint NOT NULL COMMENT 'floor(epochMillis / windowMillis)，与时区无关',
  `status` varchar(32) NOT NULL COMMENT '恒 PENDING_APPROVAL；本轮无第二条流转路径',
  `symptom_summary` varchar(512) NOT NULL COMMENT '草稿正文，源自会话候选或用户明示；禁凭空补造',
  `source_ref` varchar(64) DEFAULT NULL COMMENT '来源候选标识（CAND-…），可空；空值不得写成 无',
  `fault_occurred_at` datetime(6) NOT NULL COMMENT '业务时点＝桶函数唯一入参；禁服务器时钟回填',
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_two_ticket_draft_key` (`idempotency_key`),
  UNIQUE KEY `uk_two_ticket_draft_id` (`draft_id`),
  KEY `idx_two_ticket_draft_actor` (`tenant_id`,`actor_user_id`,`fault_window_bucket`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
```

与草案的差异说明：MySQL 9.7 回显把 `BIGINT` 归一为 `bigint`、`VARCHAR(64)` 归一为 `varchar(64)`，并显式补出 `DEFAULT NULL`（`source_ref`）——均为服务端规范化显示，无语义差异。**列数 14、索引 4 条与草案逐项吻合**（按 `SHOW INDEX` 复核，见 §5）。

## 4. collation 取证

| 判据 | 实测 |
|---|---|
| `TABLE_COLLATION` | `utf8mb4_0900_ai_ci` |
| 字符列 collation | `draft_id`/`idempotency_key`/`tenant_id`/`actor_user_id`/`device_identifier`/`fault_code`/`status`/`symptom_summary`/`source_ref` = 9 列全 `utf8mb4_0900_ai_ci` |
| 非字符列（collation=NULL） | `id`/`fault_window_bucket`/`fault_occurred_at`/`created_at`/`updated_at` = 5 列 |
| 列宽 | 与草案逐列等值（64/64/64/64/128/64/32/512/64） |
| `@@collation_server`（P0 §6 探测） | `utf8mb4_0900_ai_ci` |
| `two_*` 既有表列 collation（P0 §6） | 20/20 全 `utf8mb4_0900_ai_ci` |

结论：新表与同库同族表 collation 一致，跨表 join 不会触发 1267（`Illegal mix of collations`）。反例留档：任务书 §7.4 注记的 `general_ci` 形态若成立，故障设备↔工单↔备件归因链在 join 处即报错——本轮通过列级实测排除该风险，而不是靠「用了 utf8mb4」这句话。

`utf8mb4_0900_ai_ci` 是大小写与重音不敏感排序，对幂等键的影响已在 ADR 第 6 节评估：键体为 SHA-256 的**小写** hex、前缀固定 `DR-`，同一算法产出的等值集与二进制排序一致，故 CI 排序不会把两个不同键误判为相同（方向安全）。风险方向是相反的：外部若手工插入大小写变体的伪键，会被判为「同键」而撞 `uk` —— 这是**期望行为**（伪键进不去），不是缺陷。

## 5. SHOW INDEX 复核

| Key_name | Seq | Column | Non_unique |
|---|---|---|---|
| PRIMARY | 1 | id | 0 |
| uk_two_ticket_draft_key | 1 | idempotency_key | 0 |
| uk_two_ticket_draft_id | 1 | draft_id | 0 |
| idx_two_ticket_draft_actor | 1/2/3 | tenant_id → actor_user_id → fault_window_bucket | 1 |

「同键不产生第二行」的落点＝`uk_two_ticket_draft_key`（`Non_unique=0`）。真实撞键报文见 `unique-key-violation-log.md`。

## 6. 与既有表的关系（边界声明）

- `ai_db.idempotency_record`（异主表，4 行，唯一键 `uk_tenant_api_idempotency(tenant_id,api_code,idempotency_key)`）：**不复用、不改、不 DROP**。差异与不合并理由记 ADR 第 3 节；
- `two_spare_part_stock`（D50 建）：同库同族 collation，本轮 0 改动；
- 历史 `d51_*` / `two_vector_*` 等表：本文件不引用。库面差异判据采用 `information_schema` 存在性计数（首跑 0→1、复跑 1→1），**不用**「全库表数前后相减」——本轮只在建表后测得一次全库表数 51，建表前的同项计数未采集，故该差值不作断言（口径缺证据就不写，L0 红线）。

## 7. 未覆盖项

- 生产库 collation 与账号权限：本机单实例取证，生产多实例未验证（NOT RUN）；
- `fault_window_bucket` 在窗口配置变更后的历史桶序一致性：属设计选择（跨窗口允许两行），不做迁移（ADR 第 7 节）。
