# D48 启动冒烟与端点证据（smoke-and-endpoints）

## 一、命令（启动 1/2 预算）

```powershell
& $mvn -o -f "$two\D48\D48_WOQADT\pom.xml" spring-boot:run `
  "-Dspring-boot.run.profiles=tool" `
  "-Dspring-boot.run.arguments=--server.port=9090 --app.access.enabled=false --app.tool.enabled=true --app.tool.ledger-path=$two/docs/temp_docs/D48/tool-ledger.jsonl"
```

- 日志：`logs/D48/d48-smoke1.log`
- **profile 选择纪律**：禁 e2e profile（O-07 组合陷阱，pgvector=true+rerank=false 上下文启动失败，
  D47 教训延续）；主 resources 无 application-tool.yml（test 侧才有），故开关经启动参数显式注入。
- access.enabled=false 仅作 G-7 目录面冒烟参数，**不构成安全结论**（见第三节 fail-closed 实证）。

## 二、结果（2026-12-01 10:06）

| 探针 | 结果 |
| --- | --- |
| 启动 | `Started D48SpringAiApplication in 6.365 s`（9090，无 bean 崩溃——R02/D47 DEFECT-1 同类风险已规避：新 adapter 单构造器） |
| GET /api/v1/tools/catalog | code=200，**tools=5**（get_device_status, get_ticket_detail, query_spare_part, query_ticket, search_fault_manual），catalogVersion=v5 |
| 运行时 catalogSha256 | `8f6ab0ec…4b09f279` == 磁盘哈希（KP10 装载=发布闭环） |
| GET /api/v1/tools/get_ticket_detail/schema | code=200，name=get_ticket_detail，pattern=`^CAND-[0-9a-f]{12}$` |
| POST /api/v1/tools/invoke（query_ticket，无身份） | code=4001 `TOOL_DENIED_CONTEXT: 服务端可信身份缺失` —— **未身份也拒绝，fail-closed 成立** |
| 台账（仓根 docs/temp_docs/D48/tool-ledger.jsonl） | 1 行 21 列：actorUserId=ANONYMOUS（诚实）、permissionDecision=DENY、targetRef=args sha、traceId 非空、elapsedMillis=2、remoteCalled=false |

## 三、边界如实

- HTTP 认证轨（合法 Bearer → OK 全链）：依赖 d48_auth_principal 表未建，**NOT_RUN**（A5）。
- 冒烟 arm 用 access=false 是为目录可读性；invoke 端点在 access=false 下仍走 guard.require
  fail-closed（AuthContextFilter 与 guard 双层独立），deny 留痕证明装配真接线。
- 第 2 次冒烟未耗：run5 全绿后主码零改动（git porcelain 核对仅契约/测试/文档），无复跑必要性，
  登记预算余量 1/2。

## 四、G-8 gitignore 处置

- 根 .gitignore 新增 `/D48/D48_WOQADT/docs/temp_docs/`（check-ignore 新文件验证生效）。
- 已 tracked 的模块级 `D48/D48_WOQADT/docs/temp_docs/D48/tool-ledger.jsonl`（8 行，骨架期入库）：
  gitignore 对 tracked 文件不生效属 git 语义；A4 未授权 git rm --cached，定性维持
  **"迁移前历史快照（含 v2 旧口径行）"**；本轮测试零触碰该文件（TempDir 实证 porcelain 无该路径
  M 标记），冒烟台账全部落仓根新文件。
