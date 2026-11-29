# D46 台账（tool-ledger.jsonl）审计说明与样本

## 1. 口径

- 落盘路径（运行期解析）：`D46/D46_RODQT/docs/temp_docs/D46/tool-ledger.jsonl`
  —— ToolProperties 默认 `ledgerPath=docs/temp_docs/D46/tool-ledger.jsonl` 为**相对 CWD** 路径，surefire CWD＝模块根（F11 实测确认，非仓根）。该目录属 git ignore 范围外的新目录，已随 `?? D46/D46_RODQT/docs/` 出现在 git status。
- 21 列键序（实测首行 ConvertFrom-Json 顺序，与 D45/D-09 冻结一致）：
  `ts, toolName, catalogVersion, riskLevel, sideEffect, actorUserId, tenantId, role, action, targetRef, requestId, traceId, argsSha256, paramCount, permissionDecision, status, reasonCode, resultCount, elapsedMillis, timeoutMillis, remoteCalled`

## 2. 样本

- `d46-r01-ledger-sample.jsonl`＝本文件同目录留存副本（2 行）：
  - 行1：get_device_status，status 记 TOOL 成功语义，reasonCode=`TOOL_OK`（G-2 真库轮 OK 断言伴随落账）
  - 行2：get_device_status，reasonCode=`TOOL_EMPTY`（owner 无会话空态断言伴随落账）
- 纯 JVM 31 用例中 dryRun/断言类落账走各测试独立 tmp 路径，不汇入本文件；本文件保留的是**真库轮生产装配链路**实际写出的 2 行，作为格式与键序权威样本。

## 3. 纪律声明

- `remoteCalled` 全 false（本轮零真实模型外呼）。
- 台账追加写为单写者语义（D45 遗留并发议题不在本轮范围）。
- 无凭据字段：argsSha256 摘要化，正文/密钥不入账（G-1 扫描 PASS 联动）。
