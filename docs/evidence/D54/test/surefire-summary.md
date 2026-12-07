# D54 全量回归汇总（A17：前代回归本轮重执行，不复用前代数字）

- 命令：`& $mvn -o -f D54\D54_ToolCalling_SA\pom.xml test`（JAVA_HOME=JDK21，MAVEN_OPTS=-Dfile.encoding=UTF-8）
- 原始日志：`docs\temp_docs\D54\full-run3.log`（终版，BUILD SUCCESS）。失败史同样保留：
  `full-run1.log`（该轮 1 错：跨连接装配可见性）、`full-run2.log`、`db-accept-run1..10.log`、
  `mount-test-run1.log`、`callback-test-run1.log`、`loop-test-run1.log`、`smoke-run1..4.log`（证据只追加）。
- 生成时间：2026-12-08 00:08:18；本件由脚本现读生成，禁手抄。
- **双口径核对**：日志现读 + `target\surefire-reports\TEST-*.xml` 逐件 `tests` 相加，两值必须相等。

## 终值

| 口径 | 数值 |
|---|---|
| 控制台 surefire 行 | 14 |
| XML 报告件 | 13 |
| **用例总数（两口径一致）** | **320 / 320** |
| 失败 / 错误 / 跳过 | 0 / 0 / 0 |
| BUILD | SUCCESS |
| 各件 elapsed 相加 | 97.23 s |

## 分组口径（统计必须拆分）

| 组 | 控制台行 | 例数 | 说明 |
|---|---|---|---|
| D53 族移植件（换代到 com.zl.d54） | 9 | 215 | 本轮全量重跑，未复用 D53 历史数字 |
| D54 新建族（守卫 1 + callback 4） | 5 | 105 | D-09 乙（≥90）达标，余量 15 例 |
| **合计** | **14** | **320** | 215 + 105 = 320，与 XML 相加同值 |

## 逐类明细（按例数降序）

| 测试类（surefire 标题） | 例数 | 失败 | 错误 | 跳过 | 耗时(s) |
|---|---|---|---|---|---|
| com.zl.d54.tool.ToolFailureClassifierTest | 76 | 0 | 0 | 0 | 0.121 |
| T-A/T-B/T-C/T-D/T-L 静态：挂载集结构与守卫否决线 | 42 | 0 | 0 | 0 | 1.652 |
| com.zl.d54.tool.ToolRetryLoopServiceTest | 35 | 0 | 0 | 0 | 18.10 |
| T-A/T-G/T-K②/链账：回调运行语义（真治理面 + 计数端口） | 33 | 0 | 0 | 0 | 0.860 |
| com.zl.d54.tool.config.ToolConfigValidationTest | 32 | 0 | 0 | 0 | 0.169 |
| com.zl.d54.tool.config.ToolRetryPolicyTest | 30 | 0 | 0 | 0 | 0.041 |
| T-H/T-L/T-K：桩模型 + 真 ToolCallingManager 端到端 | 17 | 0 | 0 | 0 | 0.382 |
| com.zl.d54.tool.audit.ToolExecRecordLedgerTest | 14 | 0 | 0 | 0 | 0.925 |
| com.zl.d54.tool.ToolContractConsistencyTest | 13 | 0 | 0 | 0 | 0.808 |
| A10 真库超时副作用取证：写面超时 ≠ 无副作用，且不重投 | 8 | 0 | 0 | 0 | 7.873 |
| 臂1 @SpringBootTest 默认容器态（max-attempts=1） | 7 | 0 | 0 | 0 | 4.512 |
| A12 桥接挂载冒烟（真容器七臂） | 7 | 0 | 0 | 0 | 37.59 |
| A10/A11/A15 真库三臂 + 六场景判定 + WARN 取证 | 6 | 0 | 0 | 0 | 6.802 |
| D53 容器装载臂：重试策略与执行记录账的装配面真启动取证 | 0 | 0 | 0 | 0 | 17.39 |

## XML 逐件对账

| XML 件（FQCN） | tests | failures | errors |
|---|---|---|---|
| com.zl.d54.tool.audit.ToolExecRecordLedgerTest | 14 | 0 | 0 |
| com.zl.d54.tool.callback.CatalogCallbackInvokeTest | 33 | 0 | 0 |
| com.zl.d54.tool.callback.ModelFaceDbAcceptanceTest | 6 | 0 | 0 |
| com.zl.d54.tool.callback.ModelFacingSmokeTest | 7 | 0 | 0 |
| com.zl.d54.tool.callback.MountSetGuardTest | 42 | 0 | 0 |
| com.zl.d54.tool.callback.StubModelToolLoopTest | 17 | 0 | 0 |
| com.zl.d54.tool.config.ToolConfigValidationTest | 32 | 0 | 0 |
| com.zl.d54.tool.config.ToolRetryPolicyTest | 30 | 0 | 0 |
| com.zl.d54.tool.D54StartupWiringTest | 7 | 0 | 0 |
| com.zl.d54.tool.fault.D54DbTimeoutSideEffectTest | 8 | 0 | 0 |
| com.zl.d54.tool.ToolContractConsistencyTest | 13 | 0 | 0 |
| com.zl.d54.tool.ToolFailureClassifierTest | 76 | 0 | 0 |
| com.zl.d54.tool.ToolRetryLoopServiceTest | 35 | 0 | 0 |

## 须如实登记项（口径差异，非缺陷）

- **14 条控制台行 vs 13 个 XML 件**：`D54StartupWiringTest`（显示名「D53 容器装载臂：重试策略与
  执行记录账的装配面真启动取证」）自身 0 例，其 7 例全在嵌套类
  `@Nested Arm1SpringBootTestDefault`（显示名「臂1 @SpringBootTest 默认容器态」）内。surefire 把
  「外层 0 例」与「嵌套 7 例」打成两行控制台输出，XML 则合并为一件（`tests=7`）。已逐件核对，
  非「静默漏跑」，也非「假绿」。
- 本代断言修正史（生产码零回改，全部为测试侧修正或口径申报）：`callbackRunsOnCallerThread` 端口
  线程名实测为空串（`ToolInvokeService` 把端口投虚拟线程，身份在 invoke 入口线程快照下传）；预算拒
  发生在取许可阶段（端口零调用，`callCount` 期望由 2 改 1）；`get_device_status` 合法入参实为
  `deviceId`；首裁落 200 而非 201；`decision` 字面量仅 `APPROVED/REJECTED`；模型面不外显 `attemptCount`。
- **跨连接装配边界**（本轮唯一「红→绿」根因）：多连接手工装配下，重放臂读不到前一条连接刚提交的
  行，二次 INSERT 撞 `uk_two_ticket_approval_id`（`full-run1.log` 实测 `Duplicate entry AP-fa979c10
  ...`）。本代保留多连接口径（暴露边界），并新增单连接口径 `D54TestKit#approvalServiceShared`
  （对齐生产 `@Transactional`）用于 §5 断言。审批原子性本体仍 NOT RUN（测试无 Spring 事务代理）。

---

## 补充：终版全量轮次（2026-12-08，boundaries 补丁后）

- 命令：`& $mvn -o -f "$mod\pom.xml" test`（MAVEN_OPTS UTF-8 三件套 + `Out-File -Encoding utf8`）
- 日志：`docs\temp_docs\D54\full-run4.log`（203849 B）
- 末行现读：`Tests run: 320, Failures: 0, Errors: 0, Skipped: 0` + `BUILD SUCCESS`
- 意义：原口径中「320 全量日志早于 boundaries 文案补丁」的缺口已关闭——补丁后受影响族先复跑为绿，再完成全量重跑；`full-run3.log` 与 `full-run4.log` 并存，未覆盖任何原始证据。
