# D48 权限测试报告（permission-test-report）

- 轮次：R01（D48 首个测试面；test=0 第 4 次连坐自本轮终结）
- 基座：`TicketTestKit`（生产同型三段派生链真实实例 + 真 AccessGuard/AuthContextHolder + 真装配 executor 计数装饰）
- 执行：`mvn -o test -Dsurefire.spring.profile=tool` → **42/42 F0 E0 S0**（run5，BUILD SUCCESS）
- 台账纪律：全部测试 `@TempDir` ledger，模块树 tracked 台账零污染（git porcelain 实证）

## 一、五类越权 × 四件事总表（11 列）

| # | 类别 | 用例 | 期望 | 实际 | 端口计数证据 | 台账留痕 | 同型性 | LEAK | 对照臂 | 状态 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| 1 | 数据缺席 | NF-1 无消息 | EMPTY/TOOL_EMPTY | ✅ | query=1 | 1 行 | 与不存在同型 | 0 | NF-5 | PASS | 数据门后诚实缺席 |
| 2 | 数据缺席 | NF-2 无线索语料 | EMPTY | ✅ | query=1 | ✅ | 同型 | 0 | — | PASS | 禁造零候选行 |
| 3 | 数据缺席 | NF-3 历史不可达 | UNSUPPORTED/TOOL_DATA_UNAVAILABLE | ✅ | — | ✅ | 数据面同型 | 0 | NF-1 对照 | PASS | KP4 禁吞 EMPTY |
| 4 | 数据缺席 | NF-4 IO 故障 | ERROR/TOOL_UPSTREAM_ERROR | ✅ | — | ✅ | — | 0 | — | PASS | T-P10 同族 |
| 5 | 非法入参 | IR-1 TK- 业务号冒充 | ARGS_INVALID | ✅ | detail=0 | ✅ | — | 0 | IR-2~6 | PASS | H2 伪造工单号必拒 |
| 6 | 非法入参 | IR-2~6 大写/短/非hex/缺失/空串 | ARGS_INVALID | ✅ ×5 | detail=0 | ✅ | — | 0 | — | PASS | pattern+required |
| 7 | 非法入参 | IR-7 userId 夹带 | ARGS_UNKNOWN_FIELD | ✅ | detail=0 query=0 | ✅ | — | 0 | — | PASS | additionalProperties=false |
| 8 | 非法入参 | IR-8 129 字符 | ARGS_INVALID | ✅ | query=0 | ✅ | — | 0 | — | PASS | maxArgLength 与 schema 口径统一（契约矛盾修复） |
| 9 | 非法入参 | IR-9 category 越枚举 | ARGS_INVALID | ✅ | query=0 | ✅ | — | 0 | — | PASS | enum 域锁 |
| 10 | 跨用户 | CU-1 A→B ref 回读 | DENIED/TOOL_DENIED_SCOPE | ✅ | detail=1（adapter 内拒） | ✅ | CU-3 | 0 | CU-2 | PASS | default 映射（H3 名单未扩） |
| 11 | 跨用户 | CU-2 本人对照 | OK | ✅ | detail=1 | ✅ | — | 0 | CU-1 | PASS | 防恒拒假绿 |
| 12 | 跨用户 | CU-3 DENIED vs EMPTY 同型 | items/totalCount/resultCount 全等 | ✅ | — | ✅ | 主证据 | 0 | — | PASS | 不泄露存在性 |
| 13 | 跨用户 | CU-4 三面 LEAK 扫描 | 响应/台账/audit 零他人 PII | ✅ | — | actor 列正向留痕 | — | **0** | — | PASS | substring 判据 |
| 14 | 角色 | RD-1 USER→query_ticket | DENIED_ROLE | ✅ | **query=0** | 1 行 resultCount=0 | — | 0 | RD-2 | PASS | 先角色后数据（D-05） |
| 15 | 角色 | RD-2 ADMIN 对照 | OK（真实派生） | ✅ | query=1 | ✅ | — | 0 | RD-1 | PASS | |
| 16 | 角色 | RD-3 无身份 | DENIED_CONTEXT | ✅ | query=0 detail=0 | ✅ | — | 0 | — | PASS | |
| 17 | 角色 | RD-4 详情无角色门 | USER 本人 EMPTY/异主 SCOPE | ✅ | — | ✅ | — | 0 | — | PASS | D-05 裁决实证 |
| 18 | 角色 | RD-5 USER dryRun | 仍先 ROLE 拒 | ✅ | query=0 | ✅ | — | 0 | — | PASS | 门序 L146<L168 |
| 19 | 批量边界 | BB-1 oneOf 0/2/1 | INVALID/INVALID/放行 | ✅ | query=1（仅恰一） | ✅ | — | 0 | — | PASS | validateOneOf |
| 20 | 批量边界 | BB-2 category 独参 | INVALID | ✅ | query=0 | ✅ | — | 0 | — | PASS | |
| 21 | 批量边界 | BB-3 6 候选裁剪 | items=5 totalCount=6 | ✅ | query=1 | resultCount=5 | — | 0 | — | PASS | D-06 seam 证伪 |
| 22 | 批量边界 | BB-4 慢源 3.5s | TIMEOUT 读次≤1 | ✅ | reads=1 | ✅ | — | 0 | — | PASS | KP8 不重试 |
| 23 | 批量边界 | BB-5 dryRun 合法参 | 端口零调用+留痕 | ✅ | query=0 | 1 行 | — | 0 | — | PASS | |
| 24 | 批量边界 | BB-6 台账 21 列 | 全键+size21+sha 确定性 | ✅ | — | 三行复算 | — | — | — | PASS | sha 口径=自洽非复算 service 内部（D-18） |
| 25 | 白名单 | WL-1 查询面 6 键 | 双向等集 | ✅ | — | — | — | 0 | — | PASS | |
| 26 | 白名单 | WL-2 详情面 14 键 | 双向等集+原列表键禁出 | ✅ | — | — | — | 0 | — | PASS | |
| 27 | 白名单 | WL-3 截断反例 | 5 条/201 字/5 类别/话术零回显 | ✅ | — | — | — | 0 | — | PASS | candidateOnly=true 必出 |
| 28 | 白名单 | WL-4 updatedAt | null 或消息真实时间≠now | ✅ | — | — | — | 0 | 双臂 | PASS | H2 禁 now 兜底 |
| 29 | 白名单 | WL-5 PII/身份零出栈 | 6 禁词 substring=0 | ✅ | — | — | — | **0** | — | PASS | |
| 30-37 | 契约 | CT-1~8 | 版本同步/四方逐字/三不变量/现状闭合 | ✅ ×8 | — | — | — | — | — | PASS | 含篡改拒载 3 实证 |

## 二、LEAK 判据汇总（G-1 熔断口径）

- 判据：`userId / tenantId / sessionId / 消息原文` 在响应 items JSON、台账行、auditEntry 三处
  substring 扫描；拼接面（跨用例响应合串）同样为零。
- 本轮 LEAK = **0**（CU-4/WL-5 专项 + 全 42 例台账行抽查含 args 摘要化：targetRef 为 sha256）。

## 三、执行预算与运行史（如实）

| 序 | 命令 | 结果 | 归因 |
|---|---|---|---|
| mvn 1/8 | baseline（骨架 test） | BUILD FAILURE（main 编译） | currentContext 包私有跨包不可见（主码缺陷，修复） |
| mvn 2/8 | run1 | testCompile FAILURE ×4 | spec.possibleReasonCodes 实型 List\<ToolReasonCode\> 等（测试侧修） |
| mvn 3/8 | run2 | 42 run / 39E | 主码不变量③等价模型错（组数≠符号数），被全量拒载杀死（修主码，D-17） |
| mvn 4/8 | run4 | 42 run / 1F 2E | items 为 record 非 Map（测试侧）+ CT-5 消息字序（测试侧） |
| mvn 5/8 | run5 | **42/42 F0E0S0 BUILD SUCCESS** | 终态 |

启动冒烟 1/2：Started 6.365s（tool profile 参数注入，见 verify/smoke）。真实模型 0 预算（NOT_RUN）；建表 0（H1 遵守）。

## 四、NOT_RUN 如实清单

- A5 HTTP 认证轨（d48_auth_principal 表未建）：本轮冒烟仅证**未身份 fail-closed**（invoke 端点
  4001 TOOL_DENIED_CONTEXT + 台账 ANONYMOUS 行）——认证后的 HTTP 全链 NOT_RUN。
- A6 真实模型工具环、链预算（F15 未接线）、真实多工单批量（N2）：NOT_RUN/未实现口径见 matrix.notImplemented（8 项）。
