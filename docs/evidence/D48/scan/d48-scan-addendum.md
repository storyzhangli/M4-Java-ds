# D48 实扫补充与偏差登记（scan-addendum）

任务书 §4 F01-F18 之外的 R01 新增发现（编制轮后主码/环境演化），按"登记口径漂移、禁拿历史断言"纪律逐条编号。

## 一、新增发现（F19 起）

| 编号 | 发现 | 处置 |
| --- | --- | --- |
| **F19** | catalog `module` 字段骨架残留错字 `D48/D48_ROFKRT`（D47 模块名 ROFKRT 机械迁移产物，与 D47 F22 同类） | v5 修正为 `D48/D48_WOQADT`；CT-1 断言 `doesNotContain("ROFKRT")` 防回退 |
| **F20** | `ToolCallLedger` 生产 ledger-path 相对 CWD=模块树且该文件已 tracked——surefire 若走 Spring 上下文装载 production bean 会直接脏 git | 本轮 7 类测试全纯 JVM 手装 + `@TempDir Path` 构造 ledger（G-5 制度化）；冒烟以启动参数把路径钉到仓根 gitignore 覆盖区 |
| **F21** | `TicketQueryPort` 接口仅单参面，ctx 双面在 adapter 具体类上——Bean 声明必须用具体类型 SessionDerivedTicketAdapter（接口装不上 ctx 重载） | ToolAssemblyConfiguration L112 已按具体类型返回（javadoc 注明理由） |
| **F22** | `mapAuthDeniedCode` 的 DENIED_ROLE 硬编码仅 `"query_ticket".equals(toolName)`（H3 禁改面再证实）；get_ticket_detail 的 AUTH_FORBIDDEN 天然落 default→DENIED_SCOPE | 零改动即正确（§7.1 曾提示"承接归属异常"需改 service——**实际无需**，见 D-16） |
| **F23** | 主 resources 无 application-tool.yml（tool profile yml 仅存在于 src/test/resources）——`spring-boot.run.profiles=tool` 时该文件不在运行 classpath | 冒烟用 `--app.tool.enabled=true` 等显式参数注入；不改文件（A3 范围最小化）；登记差异 |

## 二、执行期偏差（D-11 起，续任务书 D-01~D-10）

| 编号 | 内容 | 方向 |
| --- | --- | --- |
| D-11 | F19 module 错字（任务书未列之骨架残留）修正 + CT-1 锁 | 更严 |
| D-12 | reader 实际调用 ChatHistoryService 三方法（pageSessions/getContextWindow/requireOwnedSession 间接），任务书 C5 枚举不全 | 补全 |
| D-13 | `currentContext()` 包私有→**public static**（装配层跨包调用必需，编译首挂暴露；纯函数零状态） | 必要 |
| D-14 | `ownerTag/refOf` 包私有→**public**（测试复用与生产同一派生算法，防测试侧复制公式造成双源漂移——D47 假夹具教训制度化） | 防漂移 |
| D-15 | detail 跨主首版抛裸 IAE（会落 UPSTREAM_ERROR 错码）→改 RetrievalException AUTH_FORBIDDEN 同型（交付前自查修复，CU-1/3 为回归锁） | 缺陷修复 |
| D-16 | 任务书 §7.1 预期 ToolInvokeService 改 2 处（≤30 行白名单内）：实际 **0 改动**——既有异步 catch + mapAuthDeniedCode default 分支已完整承接 detail 拒绝链；白名单是上限非义务 | 更严（改动面更小） |
| D-17 | 不变量③首版等价模型错误（`groups.size()==oneOf.size()` 在"1 组 N 符号"格式下必假）→ run2 全量拒载 39 红暴露 → 修正为符号数/分支数双守恒。**结构性守卫抓虫自身**：若无 CT-4~6，该缺陷会以"catalog 永远装载失败"形态在下次任意契约变更后复发 | 事故→制度化 |
| D-18 | argsSha256 复算断言口径：不锁 service 内部序列化细节，改锁确定性（同参同摘要/异参异摘要/64-hex 格式）——避免把实现细节固化成契约 | 口径修正 |

## 三、白名单外零越界声明

`git status --porcelain` 全清单（12 项）逐项对照 §7.1：主码 4 新 + 2 改（ToolCatalog/ToolAssembly）+ 契约 3 改 1 新 + test 新目录 + .gitignore——
**无任务书外文件触碰**；D47 模块树、docs/proj_docs/D47、docs/evidence/D47 全程只读（G-6）。

## 四、遗留移交（→ 后续轮）

- O-D48-1：HTTP 认证轨端到端（需 d48_auth_principal 建表，A5）
- O-D48-2：工单主数据建表与候选入库（N1，超出工具轮）
- O-D48-3：chainBudgetMillis 接线（F15/N3）
- O-D48-4：真实模型工具环（N-模型，ChatModel 实现=0 阻碍不变）
- O-D48-5：elapsedMillis 微侧信道（低危，见 same-shape §3）
- O-D48-6：`DisabledTicketQueryAdapter` 类保留但其 @Tool description 与 catalog v5 不再逐字
  （非装配消费者，CT 不校验；建议 D49 删除该死类或同步文案，防"僵尸契约面"）
