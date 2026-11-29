# D46 R01 回归与测试结果清单（regression-R01）

## 1. 总表（surefire 报告实测，逐类直读 `target/surefire-reports/com.zl.d46.tool.*.txt`）

| # | 测试类 | 用例 | 结果 | 口径 |
|---|---|---|---|---|
| 1 | DeviceNotFoundTest | 4 | PASS | 纯 JVM（不存在设备→TOOL_EMPTY/语义码） |
| 2 | IllegalDeviceIdentifierTest | 7 | PASS | 纯 JVM（非法编号→G1 schema 拒、pattern 边界、注入串） |
| 3 | DevicePermissionDenialTest | 5 | PASS | 纯 JVM（权限不足含跨 owner→DENIED_SCOPE，G3 侧统一） |
| 4 | ModelToolNotSelectedTest | 2 | PASS | 纯 JVM（模型未选工具＋对照组） |
| 5 | ToolExecutionFailureTest | 4 | PASS | 纯 JVM（执行异常→TOOL_UPSTREAM_ERROR，F09 通道零改语义） |
| 6 | DeviceToolContractV2Test | 6 | PASS | 纯 JVM（契约 v2 三方对账：反射参名×catalog×matrix，纯反射范式沿用 D45） |
| 7 | DeviceG2RealDbTest | 3 | **PASS**（mvn#13，用户追加授权） | **真库**：ai_db chat_session/chat_message 播种 d46t- 夹具 → 生产装配 `SessionDerivedEquipmentAdapter` → 九字段真实提取 OK / owner 同形 / 无会话 EMPTY |
| | **合计** | **31** | **31/31 全绿，0 failure / 0 error / 0 skipped** | |

## 2. G-2 核心判据证据（任务书 §7.4）

- `get_device_status` 真出一条**九字段可溯源设备事实**：deviceModel/deviceIdentifier/deviceType/faultCode/observedSymptoms/onset/frequency/currentState/highRiskMentioned（`EquipmentStatusView`，deviceId 由 deviceIdentifier 改名映射）。
- 数据链路：会话消息正文 → `EquipmentInformationExtractor` 六正则（MAX_FACT_LENGTH=160 沿用）→ `EquipmentFacts` 9 字段 → `SessionDerivedEquipmentAdapter` → 端口 default 重载 `lookupEquipmentStatus(args, ToolCallContext ctx)`（D-04）→ ToolInvokeService G3 owner 判定（跨 owner→DENIED_SCOPE；适配器零权限码，H5）→ OK。
- 清理对账：`@AfterAll purge` + **独立 JDBC 复核**（java 单文件，非 mvn）：`session_left=0 message_left=0` ✓。

## 3. 未执行面（NOT RUN，禁计入 PASS）

| 面 | 状态 | 原因 |
|---|---|---|
| D45 已交付 33 测试类（Rerank5/Sync7/故障注入与审计2/Citation2/Table4 等） | **NOT RUN** | D-05 裁决：D46 测试面从零建，33 类未迁入；knowledge/rerank 回归归 D47 |
| 全应用回归（44 端点面） | NOT RUN | 本轮聚焦 tool 面；tool profile 条件缺席族（17 类）经 5 枚 @MockitoBean 闭合仅服务于本测试上下文 |
| owner 轴真库 IT 之外的 A4 场景（并发/超时真库化） | NOT RUN | A4 范围按任务书仅 G2 三用例 |
| 真实模型（A5） | 未启 | 零外呼纪律 |

## 4. 执行序与日志映射

- test-run1~4.log：纯 JVM 6 类 28 用例收敛链（首红→修复→全绿，详 fix-log）。
- g2-run5~8.log：真库轮上下文装配收敛链（三层缺席→seed 列错位）。
- g2-run9.log：**终轮全绿**（EXIT=0，Tests run: 3, F:0, E:0）。
