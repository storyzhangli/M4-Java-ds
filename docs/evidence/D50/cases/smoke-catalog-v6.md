# D50 启动冒烟取证（G-7，R01）

```powershell
# PowerShell 7｜mvn 第 9 次调用（预算 10）
mvn -o -f "$two\D50\D50_TSAID\pom.xml" spring-boot:run "-Dspring-boot.run.profiles=tool" `
  "-Dspring-boot.run.arguments=--app.tool.enabled=true --server.port=9090"
```

完整日志：`docs/evidence/D50/logs/boot-smoke-R01.txt`

| 判据 | 实测 | 结论 |
|---|---|---|
| profile | `The following 1 profile is active: "tool"`（L43） | 生效 |
| **注册守卫真实执行** | L66 `tool_registration_guard_ok catalog=v6 executors=6 annotatedDeclared=6 duplicates=0 maxConcurrent=8 maxInvocations=16 windowMillis=60000 acquireWaitMillis=250 chainBudgetMillis=10000` | **PASS**：三方名集等集在真容器内成立，且预算闸默认值取自 `ToolProperties` 现场装配 |
| 容器启动 | L68 `Tomcat started on port 9090`；L69 `Started D50SpringAiApplication in 9.298 seconds` | PASS（守卫不阻断启动，G-7 前置风险排除） |
| `GET /api/v1/tools/catalog` | HTTP 200，`catalogVersion=v6`，`catalogSha256=efc076951318ed2a…`，tools=6（riskLevel 分布 R1×2/R2×4） | PASS |
| schema 指纹零漂移 | `get_spare_part_stock 5bf1b8ad…`、`query_spare_part 81e80c7f…` 与 D49 留痕逐位同 | PASS |
| POST invoke 有效 args、无身份 | `{"code":4001,"msg":"TOOL_DENIED_CONTEXT: 服务端可信身份缺失…","data":null}` | PASS（fail-closed，端口零触达） |
| POST invoke 缺必填 | `4001 TOOL_ARGS_INVALID` | PASS |
| POST invoke 写语义名 `delete_ticket` | `4001 TOOL_SIDE_EFFECT_FORBIDDEN` | PASS |
| 台账 | 运行时落点 `D50/D50_TSAID/docs/temp_docs/D50/tool-ledger.jsonl`，本轮新增 3 行、**21 列**、无预算键泄漏；三行已另存 `verify/smoke-tool-ledger-3lines.jsonl` | PASS |
| 进程回收 | `TaskStop` + 端口复测 `9090 TcpTestSucceeded=False` | 已回收 |

## 未达成臂（如实记，不写 PASS）

**带身份的 6 工具端到端正常调用（含预算闸不阻断真实链路）＝ NOT RUN。**
原因：`application-e2e.yml` 注明的 principal 夹具表 `d50_auth_principal` 需由 `temp_docs/D50/ddl` 脚本先建后 INSERT，
而 `docs/temp_docs/D50/` 实测只有任务书两件、**无 ddl 脚本**；建表属 §9.2 **H1-1 硬熔断**，须逐表显式授权。
本机 `mysql` CLI 亦不可用，无法在不建表的前提下伪造凭据。
该臂的语义面由 70 例单测承接（真 `ToolCatalog`+真 `ToolInvokeService` 装配臂，非 mock 自证）。
与 D49 同位置同处置（D49 亦记 NOT RUN，理由一致）。

## 工作区副作用（非源码改动）

冒烟向**被 git 跟踪**的 `D50/D50_TSAID/docs/temp_docs/D50/tool-ledger.jsonl` 追加 3 行，
故 `git status` 出现一条 M。台账按设计是只追加审计件，故未回滚；
如需还原工作区可执行 `git checkout -- D50/D50_TSAID/docs/temp_docs/D50/tool-ledger.jsonl`
（**未执行**，等用户裁定；三行内容已另存证据件）。