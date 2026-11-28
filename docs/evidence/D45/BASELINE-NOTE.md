# BASELINE-NOTE｜docs/evidence/D45 目录基线声明

日期：2026-11-28　依据：D45 任务书 §5-D8 / §3-F20

## 1. 既有材料性质

`docs/evidence/D45/` 下 **2026-11-28 之前的全部既有文件（36 件）为 D44 收官材料迁移件**，
由 M3-Java-ds 仓库 D44 迭代产出，随 M4 骨架提交 `25d54b9` 迁入本仓，内容口径属于
**RAG v3 里程碑轮（D44）**，不是 D45 工具契约轮证据。其中包括：

- `architecture/ freeze/ milestone/ report/ verify/ regression/ backlog/ badcase/ probe/ rerun/ cleanup/ security/ e2e/`
- `iteration_records/D45_state_R01.md`——**内部标题仍为 "# D44 状态 R01（里程碑轮，2026-11-27）"**，
  该标题错位为已知遗留（任务书 F20），本文件为正式声明；D45 新状态件自 `D45_state_R02.md` 起、
  内部标题一律写 D45。

## 2. D45 证据分层规则（任务书 D8）

D45 迭代证据只写入以下**新建子目录**，与既有 36 件物理分层，禁覆盖同名文件（同名加语义后缀）：

```
docs/evidence/D45/design/     评审记录 + 12 问结论 + 偏差裁决追记
docs/evidence/D45/contract/   catalog/schema/matrix 副本 + 逐件 SHA256
docs/evidence/D45/matrix/     权限/副作用矩阵 10 用例结果
docs/evidence/D45/verify/     门禁 G-1~G-8 结果、台账摘要、超时证据
docs/evidence/D45/regression/ 既有 26 类双口径回归（本轮件带 -d45 语义后缀）
docs/evidence/D45/iteration_records/D45_state_R0x.md
```

## 3. 跨仓来源锚点

- 本仓骨架：`28cf107`（gitignore init）→ `25d54b9`（D45 项目基础骨架，含 D44 材料迁入）。
- 来源仓交付点：M3-Java-ds `5d8e07d`「D44 项目迭代」（实测 2026-11-28 该仓 HEAD 且 CLEAN，
  任务书 F01/C13 锚点成立）。
- D44 冻结 manifest（`freeze/freeze-manifest.json`）352 条均为 d44 旧路径/旧包名，
  对本仓字节面 SHA 恒等 0/352——**不可用作 D45 漂移复验通道**；D45 起以本仓 d45 路径
  重建 manifest，跨仓等价性以归一化哈希（d44→d45 标识符替换）口径证明。
