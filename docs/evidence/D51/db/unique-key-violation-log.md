# D51 真实 1062 撞键取证（库层唯一约束生效证据）

原始输出：`docs/evidence/D51/db/unique-key-violation-raw.txt` · 探针：`docs/temp_docs/D51/D51DbUniqueProbe.java`（一次性工具，非工程源码）
取证目标：证明「同键不产生第二行」的落点在 **InnoDB 唯一索引**，而不是 Java 层先查后插的运气（D51任务书 §6.1）。

## 1. 手法与为什么这样设计

刻意**绕开本工程全部 Java 代码**，用两条独立 JDBC 连接（A/B）直插同一 `idempotency_key`：

- 若走 Java 仓储，撞键会被 `catch (DuplicateKeyException)` 吞成一次正常复用，看不到裸异常原文；
- 若用同一连接，事务/连接内缓存可能给出与真实并发不同的报错时序；
- 因此本探针是对 §6.1 那句「正确性来自约束，不来自代码顺序」的**直接证伪尝试**：Java 层完全不参与，库层仍必须挡下。

夹具规范：`tenant_id='two-fixture-d51-probe'`（前缀纪律），`draft_id='DR-0123456789abcdef0123456789abcdef'`（探针专用，非业务键），正文为标注夹具文案，探针结束自删并复核归零。

## 2. 实测结果（逐条对齐原始输出）

| 步骤 | 实测 | 判定 |
|---|---|---|
| 基线行数 | 0 | 干净起点 |
| 连接 A 首次 INSERT | 成功，行数=1 | — |
| 连接 B 同键 INSERT | 抛异常 `errorCode=1062` `sqlState=23000` | PASS |
| 异常报文原文 | `Duplicate entry 'DR-0123456789abcdef0123456789abcdef' for key 'two_ticket_draft.uk_two_ticket_draft_key'` | **索引名即 `uk_two_ticket_draft_key`**——与 §7.4 注 2 要求「按报文中的索引名区分失败点」直接对上 |
| 两次尝试后行数 | 1 | PASS（未产生第二行） |
| 存活行 | `draft_id=DR-0123456789abcdef0123456789abcdef` `actor=probe-user-A` `status=PENDING_APPROVAL` | 第一条胜出，与 `ORDER BY id` 回读口径一致 |
| 反证：`draft_id` 相同而 `idempotency_key` 不同 | `errorCode=1062`，报文索引名 `two_ticket_draft.uk_two_ticket_draft_id` | PASS（第二唯一列同样在库层生效，D-08「保留」有可观测效果，不是纯装饰） |
| 夹具清理 | `DELETE` 影响 1 行，清理后行数=0 | PASS（库面回归基线） |

两条唯一键的失败点**可在报文中区分**，因此并发族不能笼统写「断言抛异常」——必须按索引名判定撞的是哪一列（`TicketDraftConcurrencyIT` 的断言依据）。

## 3. 与 Java 层 read-back 路径的关系

| 路径 | 本探针 | 工程代码 |
|---|---|---|
| 是否经过 `MybatisTicketDraftRepository` | 否（裸 JDBC） | 是 |
| 异常形态 | 原生 `SQLException` 1062/23000 | Spring 翻译后的 `DuplicateKeyException`（cause 链内含同一 `SQLException`，`MybatisTicketDraftRepository#sqlOf` 下探取证） |
| 结论 | 库层必然拒绝第二行 | 撞键后 read-back 返回同一 `draftId`，调用方语义为成功 |

两侧的交汇点由 `TicketDraftIdempotentRealDbIT` 断言：Java 路径撞键时，`duplicateCaughtCount()` 必须 ≥1，且 `error=1062` 出现在 WARN 日志行内（`docs/evidence/D51/test/`）。

## 4. 判定

**PASS**：库层唯一约束在 Java 完全不参与的情况下仍阻止同键第二行；两条唯一列的失败点均可由报文索引名区分。未覆盖：MySQL 主从切换期间的约束行为（NOT RUN，本机单实例）。
