# cases/ledger-and-porcelain.md｜台账 21 列 + 终态 git 核对（G-5/G-8）

## 1. 冒烟台账（`docs/temp_docs/D49/smoke-tool-ledger.jsonl`，3 行）

- 行数==调用数：3 invoke → 3 行 ✓
- 21 列全在（ts…remoteCalled）✓；行样例（get_spare_part_stock）：
  `"targetRef":"75771c29…795d1"`（=sha256("TBL-1#1")，可复算对账 D-19）、
  `"argsSha256":"61e2c5cf…5dbb6"`、`"permissionDecision":"DENY"`、
  `"status":"DENIED"`、`"reasonCode":"TOOL_DENIED_CONTEXT"`、
  `"actorUserId":"ANONYMOUS"`、`"remoteCalled":false`
- 零明文参数、零库存词 ✓
- **落点纠偏**：catalog `ledgerFile` 为相对路径，spring-boot:run 工作目录=模块目录，
  首轮落 `D49/D49_ROQOSPI/docs/…`（模块树，违 F15）→ 已迁 repo 级并更名
  `smoke-tool-ledger.jsonl`。迁移过程误删模块树内**历史 8 行 ledger**（R2.1 磁盘
  保留件）——已按 `git show HEAD:<path>` 从 blob 恢复原文件（staged D 索引态不变，
  磁盘 8 行复原 ✓），登记为执行轮自我纠偏（无用户数据丢失：恢复源=HEAD blob）。

## 2. 单测台账

`@TempDir` 全覆盖（SpareTestKit.harness 每次新文件）→ 仓库零污染；
T-P19 台账例断言三态行+targetRef 等值 sha256（KP6 禁原文）✓。

## 3. porcelain 终态（本轮结案时 26 行，全授权面）

- ` M` ×12：.gitignore（R2.1 前项，本轮未动内容）+ 主码 8 文件 + 契约 3 JSON
- `D ` ×3：D47/D48/D49 ledger staged deletion（R2.1 预期态，未 restore/re-add）
- `??` ×11：Phase 1 新主码 6（含 tool/spare/ 目录）+ schema 入库 DDL +
  get_spare_part_stock.schema.json + src/test/ 全目录 + docs/evidence/D49/
- `git log -1` = `86f3beb`（**未 commit**，A7 未授权 ✓）
- 新文件命名合规：表名 `two_spare_part_stock`（^two_ ✓）；源文件名无代际号硬约束
  违例（命名令 p1_AV5-meOHnsY：不推荐=软约束，spare 新类未加 Dxx ✓）
- `docs/temp_docs/D49` 未删 ✓；同名证据加语义后缀未覆盖（smoke-tool-ledger 新名、
  phase2-green/full/spare 三日志分立）✓
