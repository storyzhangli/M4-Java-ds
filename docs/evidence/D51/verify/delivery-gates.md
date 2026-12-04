# D51 交付门禁自检（G0–G8）

判据来源：D51任务书 §12 执行序出门禁 + §15 验收清单。四码严格分立：**PASS**（已执行并通过）／**FAIL**（已执行并失败）／**PARTIAL**（部分判据达成）／**NOT RUN**（未执行）。禁以「编译通过」代「功能正确」、禁以「建表成功」代「数据可查」、禁以「回归绿」代「接线绿」。

| 门禁 | 判据原文（摘要） | 实测结果 | 证据 | 判定 |
|---|---|---|---|---|
| G0 | D-01／D-02／D-04／D-06 已由用户拍板 | 四问四答全批：建表＋扩枚＋改守卫打包授权；真库用既有 yml 占位默认凭据直连；仍新建 `two_ticket_draft`（异主表 `idempotency_record` 不复用不改不 DROP） | `scan/D51-rescan-facts.md` §7 | PASS |
| G1 | ADR 八节齐且 §5.1 六问逐条有答 | ADR 落在 `proj_docs/D51/D51-02_幂等设计ADR与技术实践指南.md` 第 1–8 节（§11.2 骨架逐节对应）；执行序偏离（ADR 晚于 P4/P3）在第 10 节申报 | 文档 2 | PASS（次序偏离已申报） |
| G2 | 启动冒烟必过（禁只看单测绿；`valueOf` 不等集会炸在装配期） | 真进程 `java -cp` 启动：`tool_registration_guard_ok catalog=v7 executors=7 annotatedDeclared=7 duplicates=0`，Tomcat 9090，`Started D51SpringAiApplication in 11.994 s`。**首轮 FAIL**：`TicketDraftRepository` 双候选 → 缺陷 D51-A06 由本门禁独力捕获 | `startup/registration-guard.log`、`logs/D51/startup-write-enabled.log`、`logs/D51/startup-write-enabled-02.log` | PASS |
| G3 | `SHOW CREATE TABLE` 回读 collation＝`utf8mb4_0900_ai_ci`；表内 0 行 | TABLE_COLLATION 与 9 个字符列全 `utf8mb4_0900_ai_ci`；`SHOW INDEX` 4 条（含 `uk_two_ticket_draft_key`、`uk_two_ticket_draft_id`）；复跑 `CREATE TABLE IF NOT EXISTS` 幂等 1→1；夹具清理后 0 行 | `db/ddl-and-collation-proof.md`、`db/ddl-apply-stdout.txt` | PASS |
| G4 | `ToolRegistrationGuard` 四校验全过 + catalog↔executors↔`@Tool`↔schema 四方等集 | 守卫日志 `duplicates=0` 且七枚齐；T6-1／T6-4／T6-5／T6-10 断言四方集合等值与 description 逐字一致 | `startup/registration-guard.log`、`test/surefire-summary.md` | PASS |
| G5 | 全绿且并发族必须真库真并发，否则该族记 NOT RUN | 74 例／F0／E0／S0，BUILD SUCCESS（24.236 s）。并发臂 N=8 同键：`insertedCount=1`、`duplicateCaughtCount=7`、`dbRowCountForKey=1`、`ledgerRowsForTool=8`、`distinctDraftIdsReturned=1` → 三条否决线均未触发（尤其否决线 2：7 次是库层 1062 抛出后被捕获，非内存替身） | `test/surefire-summary.md`、`concurrency/parallel-evidence.json`、`db/unique-key-violation-log.md` | PASS |
| G6 | v6→v7 差异行逐条可解释，无未登记改动 | 契约面变化 3 件（catalog 27 增／6 删；matrix 40 增／5 删；新 schema 3211B）；只读 6 枚 schema 由 blob 比对、`git diff --name-only` 作用域、与 D50 逐字节三套方法一致判为零改动；逐件一致性冲突数 0 | `contract/contract-sha-reconcile.md`、`contract/v7-sha256-manifest.txt`、`contract/diff-*.txt` | PASS |
| G7 | 只读面回归：错误码分布一致、既有件零改动 | 主源码 diff 仅 6 个 java 件（454 增／23 删，全仓 9 件）；6 枚只读 schema 与 matrix 既有 6 行零改动；T8 族 12 例覆盖只读四态 + 角色门双向；`format` 新分支只读面命中 0（三方法互证） | `git/diff-stat.txt`、`test/surefire-summary.md`、`scan/D51-rescan-facts.md` §11.1 | PASS |
| G8 | `git status --porcelain` 与 §7 改动清单逐项吻合，多一个文件即越界 | 已跟踪改动 9 件＝M1–M7 全集（6 java + application.yml + catalog + matrix）；未跟踪 7 项＝N1–N10 的落点目录 + 测试树 + 证据目录（`draft/` 与 `src/test/java/` 以目录形式出现，展开后为 7 个主源 java + 10 个测试件）；**无一项落在 §7 清单之外** | `git/status-porcelain.txt`、`git/diff-name-only.txt` | PASS |

## 1. G8 展开核对（未跟踪目录的内容物清单）

| 目录 | 展开文件 | 是否属 §7 授权范围 |
|---|---|---|
| `src/main/java/com/zl/d51/tool/draft/` | 6 java + `mapper/TwoTicketDraftMapper.java`（N1–N5、N7） | 是（N 系列） |
| `src/main/java/com/zl/d51/tool/adapter/CreateTicketDraftToolAdapter.java` | 单件（N8） | 是 |
| `src/main/resources/db/schema-two-ticket-draft.sql` | 单件（N9） | 是（建表授权内） |
| `src/main/resources/tool-catalog/schema/create_ticket_draft.schema.json` | 单件（N10） | 是 |
| `src/test/java/` | 10 java（8 测试类 + 2 基座）+ `src/test/resources/application-draft.yml` | 是（P5 测试族 + H2-5 夹具 profile） |
| `docs/evidence/D51/` | 本代证据件 | 是（§11.3 指定目录） |

## 2. 未达成与降级项（禁写成通过）

| 项 | 状态 | 原因与影响 |
|---|---|---|
| prod profile 下「调用必被拒」的 HTTP 级复测 | NOT RUN | 容器启动通过（闸③ 设计为运行期拒绝而非启动失败）；运行期拒绝由 T2-3 单测证明；HTTP 面未测不影响 R1/R2 达成，但多实例/真实入口面属遗留 |
| 多实例（跨 JVM）幂等安全性 | 未证明 | 本代并发为单 JVM 8/16 虚拟线程 + 双 JDBC 连接；跨进程正确性由库层唯一约束承担（同一 MySQL 实例），但无两进程实测样本（§6.4-4） |
| 台账区分「首次创建」与「幂等命中」 | 设计不达成（已批准） | D-14：21 列内两者全同，靠 `elapsedMillis` 与并发断言侧证；禁加第 22 列 |
| `perTurn` 跨仓禁词遗留债 | 未动（已批准） | D-10：改名同时动前代冻结件与 HTTP 公共面，与本轮需求无因果，双不通过相关性闸门 |
| 矩阵 `columnOrder` 缺 `forbiddenResultCodes` | 未修（申报 D51-A05） | 自 v5 即存在的继承缺陷；改列序属冻结契约结构，且与本轮需求无因果 |
| `logs/D51/mvn-compile-01.log` 中文乱码 | 已知瑕疵 | javac 输出 GBK 与控制台编码不一致；-02／-03 及全部 test 日志可读，未改写原始证据（偏好明令：mvn 生成件随 Windows 默认） |
| 交付件凭据明文自检 | **PARTIAL→PASS**（首版本代件 1 处命中，已修） | 扫描动作本身是本轮自检产出：本代四目录（53 件）终态独立成词命中 0，巧合 14 处判非泄露；前代既存 25 处未擅改，处置选项报请裁决 → `security/credential-scan.md` |

## 3. 复核声明（每条结论的第二方法）

| 结论 | 方法 1 | 方法 2 | 方法 3 |
|---|---|---|---|
| 只读 schema 零改动 | git blob 比对 | `git diff --name-only` 不含 schema | 与 D50 同名件 SHA-256 等值 |
| 用例数 74 | surefire XML `testsuite.tests` 累加 | 逐类 `@Test` 静态计数（74） | 末轮日志 `Tests run: 74, Failures: 0` |
| 并发非假绿 | 断言 `duplicateCaughtCount=7` | 留痕 JSON 字段独立落件 | 库面 `rowCount=1` 直查（JDBC 新连接） |
| 枚举四值/七态 | 运行时 `values().length` | 原文逐行读 | T6-2/T7-7 装载臂断言 |
| 表存在且可查 | `information_schema` 计数 51 | `SHOW CREATE TABLE` 回读 | 探针插入→1062→清理→0 行三段式 |
| format 分支只读面不可达 | 字面 `"format"` 计数 | JSON 解析逐 property | `date-time` 关键词命中 |
