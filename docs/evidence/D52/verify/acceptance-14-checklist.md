# D52 §15 验收十四条自检表（R01，逐条实测）

| # | 条款 | 结论 | 证据定位（均 `docs\evidence\D52\` 下） |
|---|---|---|---|
| 1 | I1 三层证明齐 + catalog 仍 v7/7 | ✅ | `security\security-counts.md`（P-1/P-2/P-3）+ `startup\smoke-arm45-result.txt`（guard_ok catalog=v7 executors=7）+ `contract\contract-hashes.txt`（目录 sha256 留痕，tools 零新增=T1-1） |
| 2 | T5 真并发两 ADMIN 同草稿 | ✅ | `concurrency\cas-race-evidence.json`（5 轮实测：每轮 casWinDelta=1、effective=1、两败者留痕，真库非内存替身） |
| 3 | §6.3 九行逐行有测试 + 两红线显式对比 | ✅ | D52-01 §6 映射表逐行注测试臂；T6-1 显式断言 201≠4095；T3 臂含 4031 不降级断言 |
| 4 | 过期零写库（裁决后逐字 PENDING_APPROVAL） | ✅ | T8-4/T8-6/T8-7 库面对账（run3 绿） |
| 5 | 双载体对账绿，样例为实测产物 | ✅ | T9b 逐字段对账 + `audit\approval-audit-sample.jsonl`（505B，测试生成非手写）+ `audit\approval-db-row-sample.json` |
| 6 | 只追加自证 | ✅ | T7-1 反射零 update/delete + T7-2 源码扫描（去注释）+ T7-4 手工事务回滚臂零残留 |
| 7 | T10 前代回归自带四臂 | ✅ | T10-2 草稿创建、T10-3 幂等零新增、T10-4 statusColumnValue、T10-5 矩阵↔catalog 对账——全部本轮执行，未引用 D51 的 74 例 |
| 8 | 冒烟 ≥3 三态 + 负向必炸 | ✅ | 5 次启动：arm1 mock 绿 / arm2 real 拒 / arm2b fail-fast / arm4 guard_ok / arm5v3 J1 逐字炸 exit=1（`startup\` 6 件） |
| 9 | 文档三交付 + ADR 八节两答辩 | ✅ | D52-01 §4 状态图（graph TD 逐边核对）/ §5 分列表 / §6 码表；D52-02 ADR-1~8，§3=uk 挡不住抢审、§4=不用现成 AuditService |
| 10 | LF 与落件校验 | ✅ | 实测 10 件全 CRLF=0 BOM=False（D52-01 18716B/236LF、D52-02 10430B/89LF、state 2305B/32LF…），三分类和=行数自洽 |
| 11 | 改动登记回填 + diff 无越界 | ✅ | D52-01 §10 A1–A19 逐行；git 实测：M×10 全属 §2 改动清单+`.gitignore`；?? 全部位于 `D52\`、`docs\evidence\D52`、`docs\proj_docs\D52`、`logs\`（任务书④指定日志根，从未入库）。**F02b 预期 M 噪声未复现**：本轮成功工具调用为零（审批链不经 invoke 成功路径），`tool-ledger.jsonl` 内容无变化 |
| 12 | L0 五处冲突处置留痕 | ✅ | F03（代际失真→树 diff 418=418 定性关闭）/F11（§6.3 HTTP 码→D-02 翻译裁决）/F15+F16（旧审计三不能复用→D52DbProbe 库面实锤+ADR-4）/F20（evidenceAnchor 失真→matrix v7 修正）——全部写入文档 1 §11 申报簿，无静默修正 |
| 13 | temp_docs 保留 | ✅ | `docs\temp_docs\D52\` 11 件在盘（probe/ddl 执行件/冒烟脚本/类路径件/备份），未删 |
| 14 | 无密钥泄露 | ✅ | 全证据目录正则扫描 `123456|password=` 命中 **0**；口令链路 env→sysprop→内存默认值，不落盘（D52ApplyDdl/D52Recon 均 System.console 缺省时走注入） |

**结论**：十四条全过，自检无「未发现」类空断言——每条给件级定位。唯一口径修正申报：条款 11 的 F02b 噪声以「未复现」形态关闭（原因如上），非删除处理。
