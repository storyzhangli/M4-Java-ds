# D45-R01 门禁判定（G-1 ~ G-8，任务书 §8.3）

判定时间：2026-11-28 ｜ 数据源：R-A/R-B surefire 终态 + git status + 契约哈希清单

| 门 | 判据 | 证据 | 判定 |
|---|---|---|---|
| G-1 | 越权泄漏 LEAK=0（拒绝必零执行+零数据出栈+台账 DENY） | ToolPermissionMatrixTest 6/6：DENIED 态 items 恒空、manualCalls=0、permissionDecision=DENY；本轮零网络零写库，无泄漏面可越 | **PASS** |
| G-2 | UNAVAILABLE 工具（query_ticket/query_spare_part）不得出现 OK/EMPTY | unavailableNeverReturnsOk：admin 放行身份下两工具恒 UNSUPPORTED+TOOL_DATA_UNAVAILABLE，items 空 | **PASS** |
| G-3 | 契约三方一致（catalog ↔ 4 schema ↔ @Tool/@ToolParam 注解 ↔ 校验器行为） | Loader 双向等集 4 项 + SchemaContract 4/4（12 参数描述逐字）+ Validator 用例与 schema 约束同源；编码期曾发现并修复 3 类漂移（见 fix-log） | **PASS**（修复后） |
| G-4 | 拒绝/超时态零数据出栈 | 全部 DENIED/TIMEOUT 断言 items.isEmpty；timeout 用例超时后 late-hit 不出栈 | **PASS** |
| G-5 | 台账纪律：JSONL only，不写 d45_admin_audit（D7/O-13）；21 列序；remoteCalled 恒 false；参数摘要化 | ToolAuditLedgerTest 3/3：键序=§6.6 逐列 21、明文 deviceId 不出现在文件、targetRef=sha256；本轮零 DB 写入（git 白名单外=0，代码无 Repository/JPA 依赖） | **PASS** |
| G-6 | 零新增依赖、零 DDL、零写面（H1/H3）；白名单合规 | git status --porcelain：5 条目全部位于 tool 主码/tool-catalog 资源/tool 测试/docs/logs，白名单外=0；pom 未触碰；无 CREATE/ALTER 语句新增 | **PASS** |
| G-7 | 预算纪律：mvn ≤12、重启 ≤4、不 commit（H11） | mvn 12/12 用尽（含 4 次编译轮 1 次成功 + 8 次测试轮收敛 + 1 次全量）；应用重启 0/4（本轮未起服）；HEAD 恒 25d54b9 | **PASS**（mvn 满预算，如实登记） |
| G-8 | 既有 26 类双口径回归（工具关/开语义互不干扰） | R-A 187 run：既有面仅 1 ERROR，定界=共享 ai_db 物理表 d45_table_extract 缺失（one 线预建职责，M3 迁移遗留），非本轮代码回归；tool 面 36/36 | **CONDITIONAL PASS**：唯一红为环境前置 I-01（转 D46），代码面回归成立 |

## 熔断复核

- P0 熔断项（真实模型调用/写面/commit）：全轮零发生。
- mvn 首跑前自查清单（交接 KEY_FACTS）4 项处置：
  ① RetrievalException.getErrorCode：实测存在（public getter），反射兜底已删，改直接调用；
  ② AuthContext 组件：实测 5 组件（userId/tenantId/deptId/deviceScopes/role），
     此前记录的 4 组件口径已修正；
  ③ hasAttribution 冗余表达式：保留（合法），列入 D46 顺手清；
  ④ catalog 键名：契约键=schemaRef，Loader 修正为 schemaRef 优先 + schemaResource 兼容。

## D46 输入登记（本轮新增项）

- I-01：ai_db 预建 d45_table_extract/d45_table_row（或既有测试 IF NOT EXISTS 自包含化，需白名单扩权决策）
- I-02：victools jsonschema-generator 本地仓库缺失——MethodToolCallbackProvider 离线不可用；
  D46 真实模型轮挂载 ChatClient.defaultTools 前必须解决依赖闭包（联网拉取或替代路径）
- I-03：F04 修正记录：Spring AI 1.1.8 @ToolParam 实测成员=description/required（无 name()），
  工具 schema 参数名依赖 -parameters 编译旗标（本模块已开启，字节码面实证）
- I-04：hasAttribution() 冗余条件清理（非阻断）
- 既有在册：O-07 绕行、W-1/O-09/O-10/O-11 授权无答复
