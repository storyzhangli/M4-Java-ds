# D54 Tool Calling 演示录屏台本与实测记录（A13 / 裁决五）

> **声明（裁决五硬约束）**：本代**未生成任何录屏**。脚本与逐步 JSON 已交付，
> 录屏由用户执行 `docs\temp_docs\D54\d54-demo-walkthrough.ps1` 自行产生，
> 预期落点 `media\D54\D54-toolcalling-demo.mp4`。
>
> **臂别**：全程**桩模型（STUB）**，零外呼（D-05 乙）。真模型（deepseek 在线）臂
> 本代 **NOT RUN**——需用户提供 `AI_API_KEY` 并改判 D-05 甲才可执行。
> 本台本内所有序列均标注 STUB，禁读成"真实模型自主决策"。

## 0 环境与命令

```powershell
# PowerShell 7（本机 Bash 不可用）
$env:JAVA_HOME = 'D:\SoftwareInstall\JDK\JDK21'
$env:MAVEN_OPTS = '-Dfile.encoding=UTF-8'
& E:\AI\project\AI-Learning-two-lp\M4-Java-ds\docs\temp_docs\D54\d54-demo-walkthrough.ps1
# 可单步：... d54-demo-walkthrough.ps1 -Step 2
```

- 日志落点由 `System.setProperty("APP_LOG_HOME", ...)` 决定（logback 只认 JVM 系统属性
  与环境变量，`--APP_LOG_HOME=` 命令行参数**无效**，本代实测）。
- `logback-spring.xml:11` 的 `LOG_HOME` 默认值指向**他仓** `M3-Java-ds/logs`（跨仓残留，
  文件属 L1 未改，仅在演示侧覆盖）。

## 镜头 1　一次对话请求进带 options 的出口

| 项 | 实测 |
|---|---|
| 触发 | 桩模型 `chat(ChatInvocation, ThinkingSettings)`（`DeepSeekAiChatService:211` → `:216`） |
| 提问 | "3号主轴承温度过高伴异响，怎么处理"（见 `StubModelToolLoopTest` CHAIN-1） |
| 链轴 | `chainId=d54c3dc2296b53884164bf00` |
| 臂别 | `STUB` — 脚本化 ChatModel 返回体，非真模型输出；真模型演示臂 NOT RUN（D-05 乙） |

**为什么这一镜头只发一次请求**：乙案的演示形态不是"依次 curl 四个端点"，而是
一次请求让框架自己走完 tool_calls 回路；HTTP 四步 curl 降为对照组（证两条入口同值，
证据见 `verify\s16-fault-both-faces.json` 的码同源同值断言）。

## 镜头 2　工具序列来自模型返回体（非脚本指定）

模型返回体 `AssistantMessage.getToolCalls()` 原文（4 枚，
`id/type/name/arguments` 四字段，完整件 `demo\stub-tool-calls-raw.json`）：

| # | id | type | name | arguments（截断） |
|---|---|---|---|---|
| 1 | `call-1` | function | `search_fault_manual` | `{"query":"温度过高"}` |
| 2 | `call-2` | function | `get_device_status` | `{"deviceId":"two-fixture-DV54"}` |
| 3 | `call-3` | function | `query_ticket` | `{"deviceIdentifier":"two-fixture-DV54"}` |
| 4 | `call-4` | function | `create_ticket_draft` | `{"deviceIdentifier":"two-fixture-DV54","faultCode":"D54-TC…` |

框架实际执行序列（`chain\chain-trace.jsonl` 现读，4 跳）：

| seq | toolName | status | reasonCode | traceId |
|---|---|---|---|---|
| 1 | `search_fault_manual` | OK | TOOL_OK | `acec0996568e…` |
| 2 | `get_device_status` | OK | TOOL_OK | `acf548a1d772…` |
| 3 | `query_ticket` | OK | TOOL_OK | `18bfc263bf65…` |
| 4 | `create_ticket_draft` | OK | TOOL_OK | `279fdb6c75e9…` |

- 顺序与模型返回体逐项对齐：**True**（`orderFromModelNotScript`）
- 执行者是**真 `DefaultToolCallingManager`**，桥接件 `CatalogBackedToolCallback` 把每一次
  调用转投 `ToolInvokeService.invoke()`，因此 G1–G4 四门、三轴、双账全部生效——
  这是"桥接没走后门"的核心判据（禁手工调 `callback.call()`，死路 13）。

## 镜头 3　挂载权威集与守卫（回看装配面）

| 项 | 实测 |
|---|---|
| catalog 版本 / 字节 | **v7 / 19965 B**（L1 零改动） |
| catalog 工具数 | **7** 枚 |
| 挂载名集（守卫日志） | search_fault_manual, get_device_status, query_ticket, get_ticket_detail, query_spare_part, get_spare_part_stock, create_ticket_draft |
| 写面唯一 | `create_ticket_draft` |
| 真进程日志（关） | `2026-12-08 00:06:37.565 INFO  [main] [traceId=] c.z.d.t.config.ToolRegistrationGuard - tool_model_facing_mount modelFacing=false providerCount=0 mount…` |
| 真进程日志（开） | `2026-12-08 00:06:12.385 INFO  [main] [traceId=] c.z.d.t.config.ToolRegistrationGuard - tool_model_facing_mount modelFacing=true providerCount=1 mounte…` |
| 第二 provider | 被第六方守卫拒（`startup\second-provider-rejected.txt`） |
| catalog `module` 字段 | `D54/D54_WODAIK` — **与实建模块不符**，骨架残留错值，L1 未改（登记项） |

## 镜头 4　草稿落库（真库，MySQL）

| 项 | 实测 |
|---|---|
| 库版本 | 9.7.0-commercial（ai_db，凭据按 application.yml 冒号后默认值现场取，不落明文） |
| 前后对账 | DB-1 faultCode=D54-TCSA-A10-13 countBefore=0 countAfter=1 draftId=DR-1e1f0c752a97085d3f02b7eb06fc5a73 rowCountByKey=1 |
| draftId | `DR-1e1f0c752a97085d3f02b7eb06fc5a73`（`DR-` + SHA-256 前 32 hex = 35 字符） |
| 库面状态 | **PENDING_APPROVAL** |
| attemptCount | 执行记录面 `ToolExecutionRecord#attemptCount = 1`（模型面视图不外显该键，口径已更正申报） |

## 镜头 5　双账互校

| 项 | 实测 |
|---|---|
| S13 判定 | PASS（断言 5 条） |
| S17 判定 | PASS，同键 draftId 一致（DR-b8e4116e78172…），countBefore=0 → countAfter=1 |
| 链账 distinct traceId | 4 个（4 跳各自一条 service traceId） |
| 链账 distinct chainId | 1 个（同链） |
| 口径更正 | 模型面视图不外显 attemptCount；§5 的 attemptCount=1 判定落执行记录面 ToolExecutionRecord#attemptCount |
| 链轴 | 链轴是 chainId（本代实测口径，取代任务书「同 traceId 串 4 步」写法）；单跳内「台账行 ↔ 执行记录行」同 traceId 逐字成立（S13 断言明细即该证据） |

S13 断言明细（逐条，来自 `verify\e2e-toolcalling-report.json`）：

- `PASS` 四步全部经回调执行 — toolNames=[search_fault_manual, get_device_status, query_ticket, create_ticket_draft]
- `PASS` 每步 status∈{OK,EMPTY} — OK,OK,OK,OK
- `PASS` 末步草稿 PENDING_APPROVAL — draftId=DR-1e1f0c752a97085d3f02b7eb06fc5a73
- `PASS` 双账同 traceId 且链账一致 — ledger=59266a893f3941cb9bd3b0b61e7d78e1 record=59266a893f3941cb9bd3b0b61e7d78e1 chain=59266a893f3941cb9bd3b0b61e7d78e1
- `PASS` 链轴单链四跳 — hops=4

## 镜头 6　停手不批（需求①的唯一可判定证据）

| 项 | 实测 |
|---|---|
| 该草稿的审批记录行数 | **0** |
| 该草稿库面状态 | **PENDING_APPROVAL** |
| shot6 判定（仍待审批且零审批记录） | **True** |
| I6 | 演示脚本与测试链内均无任何 POST .../approval 的 APPROVE 调用（I6） |
| 收尾 | 夹具行由 DB-3 归零；本步取证在清理之前完成（全表审批历史行数 20 为历轮夹具累积，本代未获授权对该表 DELETE，登记为遗留） |

## 六场景判定汇总（A11/A10 现读）

| 场景 | 判定 | 断言条数 |
|---|---|---|
| S13 | PASS | 5 |
| S14 | PASS | 5 |
| S15 | PASS | 2 |
| S16 | PASS | 4 |
| S17 | PASS | 4 |
| S18 | PASS | 5 |

四态计数：{"PASS":6,"FAIL":0,"BLOCKED":0,"NOT_RUN":0}（records 共 6 条，逐项判定与计数自洽；NOT RUN/BLOCKED 未计入通过栏）

申报边界（报告内 `boundaries` 逐条，6 条）：

- TicketApprovalWriter#persist 的 @Transactional 在本类直 new 形态下无代理生效，故 S18 只证双载体各自追加，不证原子性（原子性 NOT RUN）
- 桩模型只脚本化模型决策，工具执行走真 DefaultToolCallingManager（零反射零 mock 框架）
- 真模型（deepseek 在线）演示臂按 D-05 乙处置：NOT RUN
- S14 取 CONTEXT/ROLE/SCOPE 三支——matrix v7 对 create_ticket_draft 无 requireAdmin（forbiddenResultCodes 含 TOOL_DENIED_ROLE），故「非 ADMIN 写面必拒」不成立
- 审批臂夹具码带运行位（RUN_TAG）：two_ticket_approval 只追加且本代未获授权对其做 DELETE，跨轮残行会让「同轴重放」命中上一轮裁决（run6/7/8 实测：首裁落 201、改判臂落 SUCCESS），属夹具形态而非生产路径（生产无草稿删除通道）。
- 审批装配保留两条口径：approvalService()（多连接，暴露边界）与 approvalServiceShared()（单连接，对齐生产 @Transactional）。full-run1 实测多连接口径下重放臂 读不到前一条连接刚提交的行，二次 INSERT 撞 uk_two_ticket_approval_id； 单连接口径 6/6 绿。原子性本体仍 NOT RUN（无 Spring 事务代理）。

## 录屏建议时长与镜头节奏

1. 0:00–0:40 讲"九代没通过过 Tool Calling"的定性（挂载数 0 的骨架证据）
2. 0:40–1:30 步 1 挂载事实：守卫日志两行（off / on）+ catalog 7 枚名集
3. 1:30–3:00 步 2 tool_calls 原文 vs 链账逐跳（**核心镜头**）
4. 3:00–3:40 步 3 双账互校 + 幂等重放零新增行
5. 3:40–4:20 步 4 真库 `PENDING_APPROVAL` + 审批记录 0 行（停手不批）
6. 4:20–5:00 六场景判定表 + 明确说"真模型臂 NOT RUN，桩臂 STUB"

