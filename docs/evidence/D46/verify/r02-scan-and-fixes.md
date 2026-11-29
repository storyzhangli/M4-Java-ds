# D46-R02 全盘扫描与重大缺陷整改报告（2026-11-29）

> 范围：R01 交付面全量代码级实读（新增 4 主码 + 修改 3 主码 diff 逐行、契约/schema/yml/gitignore/测试 7 类、关键依赖 ChatHistoryService 实现），非凭交付声明。
> 预算：mvn **1/4**（R02 轮自设）；重启 0；真实模型 0；建表 0。

## 1. 缺陷清单与处置

| ID | 级别 | 描述 | 证据位置 | 处置 |
|---|---|---|---|---|
| **R2-D1** | **P1** | D-04 端口 `lookupEquipmentStatus(args, ctx)` 双参重载**生产路径无人接线**：装配 executor 仍调单参版，行为正确仅因 F08 ThreadLocal 快照-恢复兜底。ctx 为僵尸参数，D-04 意图（身份显式下传、不依赖线程可见性）未实现 | Assembly L115-117 单参调用；service L162-166 snapshot 机制 | **已修**：ToolPortExecutor 增 `execute(args, ctx)` default 重载（零破坏）；service 同步段 `buildContext` 构造 toolCtx 并经双参面下传；equipment 项提取为 `ToolAssemblyConfiguration.equipmentExecutor(port)` 匿名类真实现双参 |
| **R2-D2** | **P1** | 台账实际落盘于模块级 `D46/D46_RODQT/docs/temp_docs/D46/`（ledgerPath 相对 CWD），而 .gitignore 仅含仓根 `/docs/temp_docs/`——D47 commit 将把运行数据误入库 | git status `?? D46/D46_RODQT/docs/` | **已修**：.gitignore 追加 `/D46/D46_RODQT/docs/temp_docs/`；修复后 git status 该条目消失（实证） |
| R2-D3 | P2 | AUTH_*→拒绝码映射在 service 同步段/异步段两处复制（R01/D-15 引入） | L139-147 与 L185-198 逐字重复 | **已修**：提取 `mapAuthDeniedCode(toolName, e)` 唯一映射点，两段共用 |
| R2-D4 | P2 | `registeredPorts()` 端口清单仍列 `SessionScopedEquipmentAdapter`（R01 已换实现，装配说明陈旧） | Assembly L143 | **已修**：改 `SessionDerivedEquipmentAdapter`，删除失效 import |
| R2-D5 | P2 | `buildContext` 对 `policyService.scopeFor(auth)` 无 null 防御（policy bean 缺席即 NPE，且 ctx 现被调用点常态化） | service L344 | **已修**：`policyService == null ? null : scopeFor(...)`（record 允许 null scopeSnapshot，adapter 不消费） |

## 2. 实测排除（疑点→证伪，防误改）

| 疑点 | 实测结论 |
|---|---|
| @ToolParam description "最长 128" 疑与 schema `{4,64}` 漂移 | **不成立**——本仓 schema 实为 `^[A-Za-z0-9._:-]{1,128}$`（`{4,64}` 是 one 线 T1 口径，跨线混淆已自纠）；三点一致 ✓ |
| `pageSessions(owner,1,1)` 取"最新会话"的排序方向 | `orderByDesc(lastMessageAt)` **latest-first ✓ 语义成立** |
| reader multi-catch `DataUnavailableException \| IllegalArgumentException` 父子共存（D45 死路） | 两者为 RuntimeException 平级兄弟 ✓ 合法 |
| extractor 单设备聚合（多设备会话仅一条事实）/ `getContextWindow` 窗口截断早期事实 | 行为为既有 extractor 语义，**能力边界非缺陷**→登记 O-R2-1/2（D47） |

## 3. 新增验收件

`DeviceCtxWiringTest`（3 例，纯 JVM）：
1. **ThreadLocal 清空** + 双参面出数、fake reader 收到 `actorUserId=="user-ctx"`——ctx 通路独立直达证明；
2. 同条件单参面 fail-closed 抛 `AUTH_CONTEXT_MISSING`——对照组排除偶然；
3. `ctx=null` 双参面同码 fail-closed。

## 4. 复跑终账

- **8 类 34/34 全绿，EXIT=0**（d46-r02-full-run1.log）：R01 存量 28 + ctx 新 3 + G2 真库 3（行为等价重验，含清理对账 `session_left=0 message_left=0` 独立 JDBC 复核）。
- 主码修改语义纪律：G3 权限权威位置不变（H5）、超时/异常通道不变（F09）、存量 4-lambda 其余 3 项零改动（default 委托）。
- git：HEAD 恒 f381ba9 未 commit；白名单外 0；本轮增量触碰=3 文件（service/assembly/.gitignore）+1 测试类。

## 5. 遗留 O 项（D47 入口清单更新）

- O-D46-2 维持：G2 @SpringBootTest 5 枚 @MockitoBean → 最小 slice 配置类。
- **O-R2-1**：多设备会话事实聚合（extractor 多实例输出面）——属领域演化议题。
- **O-R2-2**：`getContextWindow` 窗口外的早期设备事实不可见——D47 裁决"全史扫描 or 窗口+声明"。
- **O-R2-3**：@Tool 注解 description 与 catalog JSON description 双源并存（当前逐字一致），D47 考虑单一权威+生成校验。
- O-D46-1/3/4 不变（继承回归 33 类/台账聚合路径/fontcache 复验）。

## 6. 结论

**R01 交付真实存在 1 项 P1 设计未兑现（R2-D1）与 1 项 P1 卫生缺陷（R2-D2），本轮均已修复并以专测+真库复跑闭环；G-2 核心判据在 ctx 新通路上复验成立，D46 整体判定不降级（G-1~G-7 PASS / G-8 仍 CONDITIONAL 待 D47）。**
