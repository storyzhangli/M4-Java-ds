# D51 交付前凭据明文扫描（含前代既存项报请裁决）

日期：2026-12-04　作用域与判据见 §1　**本文件不复述任何凭据字面**。

## 1 判据与三套独立方法

判定「明文落件」的标准：**口令字面独立成词**才计泄露；嵌在更长标识符（如夹具 `draft_id` 的十六进制串）内的等长子串不计。

| 方法 | 做法 | 结果 |
|---|---|---|
| M1 邻接判据 | 正则匹配口令字面 → 取前后各一字符 → 若任一侧为字母/数字判为巧合 | D51 交付目录：独立成词 **0**，巧合 14 |
| M2 字面 Contains | `String.Contains(pw)` 逐件布尔 | 与 M1 的「巧合」集合完全对应，无额外独立命中 |
| M3 结构扫描 | 只检索敏感键形态（`password\s*[:=]`、`jdbc:mysql://[^ ]*:.*@`）并检查是否含未掩码口令 | 全 D51 件 JDBC URL 均为 `<user>:<masked>@` 形态，0 命中 |

口令值本身在扫描全程只存在于进程内存变量（由 `application.yml` 第 22 行占位默认值正则现取），用毕 `Remove-Item Env:\MYSQL_PASSWORD`；任何 `-echo`／日志／证据件均未写入其字面。

## 2 D51 本代作用域结果（53 件）

| 目录 | 件数 | 独立成词命中 | 处置 |
|---|---|---|---|
| `docs/evidence/D51/**` | 22 | 原 **1**（`scan/D51-rescan-facts.md` §2-D51-R04 行的 `${MYSQL_PASSWORD:<口令>}`）→ 已脱敏 | **已修**：替换为 `<本机默认值·已脱敏>`，并在同件追加 §12 留痕节（证据只追加，脱敏动作自证） |
| `docs/temp_docs/D51/**` | 6 | 0 | 探针口令一律走 `PROBE_URL/PROBE_USER/PROBE_PW` 环境变量，脚本内零明文凭据 |
| `docs/proj_docs/D51/**` | 2 | 0 | 操作手册的口令行写成 `$env:MYSQL_PASSWORD=[regex]…` 现取形式，不含字面 |
| `logs/D51/**` | 23 | 0 | mvn／java 日志无凭据回显 |
| 交付四件（proj_docs×2 + verify + state） | 4 | 0 | 落盘后逐件回读校验通过（纯 LF／无 BOM／CRLF 0） |

附带修正在扫描中发现的一处自检脚本缺陷：`diff-*.txt` 证据件的相对路径首字符被截（`oncurrency/…`、`canary-…`），根因是 `-f "$repo\docs\evidence\D51\"` 结尾反斜杠把后续引号转义；已重生成，终态路径正确。

## 3 前代既存项（25 处，本代**未擅改**）

扫描作用域＝全仓（排除 D51 交付目录）。分类与定位如下，行号可复核，明细（含掩码上下文）见 `docs/temp_docs/D51/credential-scan-prev.json`。

| 类别 | 处数 | 文件与行 |
|---|---|---|
| 各代模块 `application.yml` 第 22 行占位默认值（同一值逐代复制） | 7 | `D45/D45_TC_PASM`、`D46/D46_RODQT`、`D47/D47_ROFKRT`、`D48/D48_WOQADT`、`D49/D49_ROQOSPI`、`D50/D50_TSAID`、`D51/D51_WODAIK` 各 `:22` |
| 前代测试件 | 1 | `D49/D49_ROQOSPI/src/test/java/com/zl/d49/tool/SpareStockFixtureTest.java:42` |
| 前代证据件 | 5 | `docs/evidence/D45/security/credential-scan.txt:3,4,5,6`（**名为凭据扫描的件自身含明文**）、`docs/evidence/D47/scan/pre-fix-code-scan.md:53`、`docs/evidence/D47/verify/final-regression-report.md:66`、`docs/evidence/D50/security/input-defense-negative-report.md:70` |
| 前代交付文档 | 3 | `docs/proj_docs/D47/D47-R02-质量报告.md:41`、`docs/proj_docs/D45-02-D45实践指南与核验手册.md:32`、`docs/proj_docs/D46-02-D46实践指南与核验手册.md:13` |
| 前代临时脚本与记忆件 | 9 | `docs/temp_docs/D49/{ApplySpareDdl.java:9,CollationProbe.java:4,PurgeFixtureResidue.java:11,RecheckStockTable.java:3,SpareProbe.java:4,TwoTableCheck.java:3,D49-会话全景记忆摘要.md:33}` 等 |

风险实质：该值是**本机开发库口令**且为 6 位纯数字，同时以明文存在于版本库跟踪的 yml 默认值中——`core.autocrlf=true` 且 `.git` 历史已含这些文件，因此单改变量已不足以撤消暴露面。

## 4 处置选项（需用户裁决，本代不擅动前代冻结件）

| 选项 | 动作 | 代价与边界 |
|---|---|---|
| **A（推荐，治本）** | ① 把各代 `application.yml` 的占位默认值改为空（`${MYSQL_PASSWORD:}`），凭据只经环境变量注入（D51 测试侧已是此形态：`application-tool.yml` 为 `${MYSQL_PASSWORD:}`）；② 本机 MySQL 账号改为强口令 | 改配置属 L2；但会让「不带 env 直接跑」的路径失效，需同步改 README/手册的跑测命令。改口令后旧证据中的连接结论仍成立，但复跑需新口令 |
| **B（治标）** | 对 §3 的 18 处文档/脚本类明文做批量脱敏（口令字面 → `<已脱敏>`），保留结论文字 | 前代证据件与交付文档属 L1 冻结件原文，须**逐项授权**；Git 历史中的旧版本仍含明文，脱敏只减当前工作区暴露面 |
| **C（最小）** | 仅保持 D51 现状（本代 0 独立命中），前代项登记为遗留债，不改 | 零风险零返工；明文继续留在工作区与 Git 历史 |
| D（不建议） | `git filter-repo` 重写历史清除 | 改写已推送历史，属高危不可逆操作，且与本轮迭代无关 |

补充建议（任一选项下都适用）：给仓库根加 `.gitignore` 规则或改用本机 `.env`（已忽略）承载凭据；并补一条 pre-commit 钩子扫描敏感键形态（M3 判据可直接复用）。

## 5 本代纪律重申

- 口令在测试与探针中的唯一合法入口：`env:MYSQL_PASSWORD` / `env:PROBE_PW`，由 `application.yml` 现取、用毕即清（`Remove-Item Env:\…`）。
- 证据件写 JDBC URL 一律 `user:masked@host` 形态；异常堆栈落件前须过 M1/M3 双检。
- 若后续轮次需引用本件结论，请注意：**本文件的存在本身即是一次自检失败的记录**（首版扫描发现本代件含明文），修复与留痕同等重要，禁删除本件。
