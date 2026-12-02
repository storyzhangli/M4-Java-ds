# cases/smoke-catalog-v6.md｜启动冒烟六工具取证（G-7）

- 命令：模块目录 `mvn -o spring-boot:run -Dspring-boot.run.profiles=tool
  -Dspring-boot.run.arguments=--app.tool.enabled=true --server.port=9090`
- 完整日志：`docs/temp_docs/D49/smoke-boot.log`

| 判据 | 实测 |
|---|---|
| 启动 | `Started D49SpringAiApplication in 8.451 seconds`（ToolCatalog bean 构造通过＝v6 契约守卫真实执行；D49-E1 的 202 字超限在此必挂） |
| GET /api/v1/tools/catalog | HTTP 200，`catalogVersion:"v6"`，`catalogSha256:25fb903a…b8271`，tools=6：search_fault_manual / get_device_status / query_ticket / get_ticket_detail / **query_spare_part** / **get_spare_part_stock**（双备件条目含 riskLevel R1/R2、schemaSha256 各独立） |
| POST invoke（无身份）get_spare_part_stock | `4001 TOOL_DENIED_CONTEXT`（ThreadLocal 空 fail-closed，端口零触达——remoteCalled:false） |
| POST invoke（无身份）query_spare_part | 同上 |
| 三档探测日志 | **NOT RUN**：auth 凭据表（d49_auth_principal 面）未建（本轮授权外），带身份请求无法建立；stage=1A/1B/2/3 日志语义由 12 类单测承接（SpareTableProbeAbsentTest/NoFakeStock/SourceFailure 断言 LOG 分支行为等价面） |
| 进程 | 冒烟毕 `Stop-Process` 双 java pid（24152/2376）已回收 |
