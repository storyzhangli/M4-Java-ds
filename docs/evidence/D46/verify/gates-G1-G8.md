# D46 R01 门禁判定（G-1 ~ G-8）

> 判定时点：2026-11-29，G-2 真库终轮（mvn#13，用户追加授权）之后。
> 纪律：先定判据再看数；NOT RUN 不得写成 PASS；每条附证据指针。

| 门 | 判据 | 证据 | 判定 |
|---|---|---|---|
| **G-1** | 凭据/密钥/secret 零泄漏；台账与审计不含正文与密钥 | 对全部新增/修改文件（git status 白名单 13 条）做文件级正则扫描（AK/SK/password/token/私钥头）＝0 命中（untracked 用文件读取，非 git diff——H7）；ledger 仅 argsSha256 | **PASS** |
| **G-2** | §7.4 核心判据：get_device_status 真出**一条九字段可溯源设备事实** | DeviceG2RealDbTest 3/3 绿（g2-run9.log EXIT=0）：真 ai_db 播种→生产装配→OK+同形+EMPTY 三断言；清理独立复核 0/0 | **PASS** |
| **G-3** | 零建表、零 DDL、零写面主码；真库写仅限 d46t- 夹具（A4 内） | 新增代码无 CREATE/DROP/ALTER；purge 仅 DELETE `LIKE 'd46t-%'`；chat 表结构未动（DDL 文件零改动） | **PASS** |
| **G-4** | 台账 21 列键序 + matrix 20 列 rows 结构恒等（D-09） | audit/ledger-notes.md §1（ConvertFrom-Json 实测序）；matrix rows/testCases/20 列对账于 ContractV2Test | **PASS** |
| **G-5** | 契约 v2 ↔ schema ↔ 主码三方对账（`-parameters` 字节码面） | DeviceToolContractV2Test 6/6；contract/contract-hashes.md（catalog ce7a5ac0 / matrix e7379e40 / schema 5504958e） | **PASS** |
| **G-6** | D46 tool 测试面全绿 | 7 类 **31/31**，0F/0E/0Skip（regression §1 逐类 surefire 直读） | **PASS** |
| **G-7** | 清理对账归零＋工作区白名单 | session_left=0 / message_left=0（独立 JVM）；git status 无白名单外文件；未 commit（H11） | **PASS** |
| **G-8** | 继承回归：D45 33 测试类 + knowledge/rerank 面 | **NOT RUN**（D-05 裁决：33 类未迁入 D46 骨架，禁整目录复制；tool profile 下该面本就条件缺席） | **CONDITIONAL PASS**（条件＝D47 迁入后全量轮；与 D45 轮 G-8 同口径不扩大宣称） |

## 结论

- **G-1~G-7 PASS；G-8 CONDITIONAL PASS**。§7.4 核心判据（G-2）达成 → **D46 R01 成立（tool 数据面真通，mock/真库口径；全仓继承回归留 D47）**。
- 熔断项核验：未建表 ✓ / G-1 无泄漏 ✓ / pin 后无残留 exclusion 需求 ✓（dependency-tree PIN-AFTER 三件恒 4.38.0）/ 零外呼 ✓ / 未为变绿引入真实模型 ✓。
