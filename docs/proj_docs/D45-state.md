# D45 项目状态文件（Tool Calling 契约与设计日）

- 状态：**D45-R01 已交付（未 commit，待用户裁决提交）**
- 日期：2026-11-28 ｜ 仓：AI-Learning-two-lp\M4-Java-ds ｜ 锚：25d54b9（CLEAN 基线，工作区含本轮全部未跟踪产物）
- 基线口径：测试 33 类 / 187 用例（既有 26 类 151 + tool 7 类 36）；历史 158 为 M3-ds 口径禁互算

## 交付物对照（任务书 §12 检查单）

| # | 交付物 | 状态 | 位置 |
|---|---|---|---|
| 1 | 工具目录契约（catalog+4 schema） | ✅ 终态（含 C1–C5 修正） | D45_TC_PASM/src/main/resources/tool-catalog/ |
| 2 | 权限/副作用矩阵 | ✅ 4 rows×20 列+10 cases+6 notImpl | 同上 permission-side-effect-matrix.json |
| 3 | 设计评审记录 | ✅ E1 12/12 + D9–D15 | docs/evidence/D45/design/design-review-12q.md |
| 4 | 主码 com.zl.d45.tool.** | ✅ 36 文件编译通过 | AGG=2977a98451a632323f151c09ae64bcf72b2f880297e429fc59849bd79d20bbc3 |
| 5 | 单测 7 类 | ✅ 36/36 PASS | src/test/java/com/zl/d45/tool/ |
| 6 | 双口径回归 | ✅ G-8 CONDITIONAL PASS（唯一红=I-01 环境前置，定界非回归） | docs/evidence/D45/regression/regression-R01.md |
| 7 | 门禁判定 G-1~G-8 | ✅ 全绿（G-8 带定界） | docs/evidence/D45/verify/gates-G1-G8.md |
| 8 | 技术文档双卷 | ✅ | docs/proj_docs/D45-01 / D45-02 |
| 9 | 契约哈希清单 | ✅ | docs/evidence/D45/contract/contract-hashes.md |
| 10 | 执行日志 | ✅ SEQ-01~22 | logs/D45/d45-r01-run.log |

## 硬约束遵守记录

零真实模型调用 ✔ ｜ 零写面/零 DDL ✔ ｜ 白名单外变更=0 ✔ ｜ 未 commit/push ✔ ｜ mvn 12/12（满额如实登记）｜重启 0/4 ✔ ｜ PowerShell 7 + UTF-8 无 BOM ✔

## 关键实证修正（影响后续轮次的事实变更）

1. **F04 修正（D14）**：@ToolParam 无 name()，参数名靠 -parameters 旗标（实测开启）。
2. **D15 新依赖事实**：victools jsonschema-generator 不在本地 m2 → MethodToolCallbackProvider 离线不可用 = **D46 真实模型轮阻断前置**（I-02）。
3. **I-01**：ai_db 需预建 d45_table_extract/d45_table_row（one 线共享职责），否则全量口径恒 1 红。
4. 台账 21 列（D9）、矩阵 20 列（D12）、requiresAuthorization 语义=新授权需求状态（D13）。

## D46 首位输入

I-02（victools 依赖闭包）→ A1 挂 defaultTools → A5 真实模型调用 + 多工具链预算；次位 I-01 存储预建；历史序 O-02/O-07 不变。
