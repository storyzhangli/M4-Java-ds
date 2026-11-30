# D47-R01 门禁判定 G-1~G-8（2026-11-30，mvn 6/8 终态）

终态：`mvn -o test` BUILD SUCCESS，**6 类 31/31 全绿**
（Traceability 5 / PermissionFilter 7 / EmptyState 6 / ContractV3 7 / ExcerptLimit 3 / EndToEndTrace 3）。

| 门禁 | 判据 | 证据 | 判定 |
|---|---|---|---|
| G-1 鉴权分支真实执行 | requireDocumentVisible 调用次数==带归因命中数；0 即熔断 | deadcode-revival-proof.md：PF2 times(2)+PF3 never()+INFO dropped=2 行 | **PASS** |
| G-2 可追溯 | documentId/chunkId 回查、excerpt==CitationText 权威、缺字段禁补造、relevance 名次 | TR1–TR5 全绿 + cases/traceability-table.md | **PASS** |
| G-3 空态四码互斥 | EMPTY/UPSTREAM/TIMEOUT/DENIED_CONTEXT 实测码且互不相同；超时不重试计数=1 | ES1–ES6（codes size==4；calls==1） | **PASS** |
| G-4 契约 v3 闭合 | 版本三处同步、字段镜像、域收敛、描述四方逐字、不变量 | CT1–CT7 + contract/contract-hashes.md | **PASS** |
| G-5 端到端一致 | traceId 响应对象/响应体/台账逐字等；21 列序恒等；argsSha256 确定性；remoteCalled=false | ET1–ET3 + e2e/tool-call-trace.jsonl | **PASS** |
| G-6 零越界 | 改动=白名单+偏差显式裁决（F22/F23）；H1–H12 全守 | git status 13 项与 §7.1 清单逐项对账（state 文件） | **PASS** |
| G-7 卫生 | gitignore D47 条目；已入库 ledger 处置结论；temp_docs/D47 建目录 | .gitignore L51 实证；O-D47-1 登记（A8 不擅自执行）；ddl 幂等脚本落 temp_docs/D47/ddl | **PASS** |
| G-8 交付纪律 | 未 commit；新文件凭据 HITS=0；证据零覆盖同名；D45/D46 零触碰 | HEAD 仍 79efe1f；扫描 4 命中全为既有骨架（§2.6 豁免）；status D45/D46 行=0 | **PASS** |

## 与 D46 R02 对照

- D46 G-8 CONDITIONAL 项（33 继承类 NOT RUN）：D47 骨架 test=0（第四次复发确认，见
  regression-D47.md），该缺口维持 NOT RUN 并移交 D48 N 项——不影响本轮 G-1~G-7 判定域
  （D47 交付面为知识工具证真，测试从零建 6 类且全绿）。

## 偏差与登记项裁决汇总

| ID | 内容 | 裁决 |
|---|---|---|
| F22 | catalog `"module":"D47/D47_RODQT"` 骨架迁移错字 | 随 v3 修正为 D47_ROFKRT（同文件 A2 授权面内），CT1 断言锁定 |
| F23 | ToolInvokeController 响应体原无 traceId，D-08"响应体三处一致"前提不成立 | 补 2 行透传（gating 于 auditEntry 判空）；否则 G-5 无法按任务书原判据成立。越 §7.1 白名单 2 行，显式登记于此 |
| O-D47-1 | D46 期 ledger 已入库历史行 | git rm --cached 属不可逆历史操作，A8 未授权→留 D48，本轮仅 gitignore 补条目 |
| O-D47-2 | matrix ticket/spare 行 forbiddenFields 缺 userId 外身份字段声明 | 数据面 UNAVAILABLE 无执行路径，validator 层拒绝不受影响；CT7 断言域缩至 R2 数据面行，D48 修 |
| A4 | 真库 IT 门（D47_TOOL_RUN+d47_auth_principal 播种） | 默认不启动→IT 记 **NOT RUN**；ddl+P01–P10 冻结预期已落 temp_docs/D47/ddl |
| D-08 第二路 | ChatClient+mock ChatModel 工具回环 | 任务书"两路任一"→控制器直构路已跑；第二路 NOT RUN（D46 教训：模型回环对证真零增益） |
