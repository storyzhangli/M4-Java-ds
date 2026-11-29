# D46 BASELINE-NOTE（R01 工作基线与口径）

## 1. 硬锚

| 项 | 值 | 取证方式 |
|---|---|---|
| 仓根 | `E:\AI\project\AI-Learning-two-lp\M4-Java-ds` | 用户指定基线 |
| 骨架提交 | `f381ba9`「D46 项目基础骨架」（417 files / 34,511 ins） | `git log` |
| 模块 | `D46/D46_RODQT`，端口 9090 | pom/application.yml |
| 包 | `com.zl.d46` | 目录实测 |
| 本轮 commit 状态 | **未 commit**（H11：交付后由用户决定） | `git status` 白名单外=0 |

## 2. 骨架实测口径（修正任务书 F 表处已登记）

- main **388** 文件 / test **0**（`src/test/java` 骨架内无 java，本轮新建；`src/test/resources` 原有 3 yml，本轮增 `application-tool.yml`＝A3）。
- `tool` 包 36 文件已 d46 化预置（D45 搬家），本轮改 3 件（ToolInvokeService / ToolAssemblyConfiguration / EquipmentQueryPort）＋新增 4 件（SessionDerivedEquipmentAdapter / SessionEquipmentFactReader / HistorySessionEquipmentFactReader / EquipmentFactSource）。
- 靶心 F04 证实：原 `ToolAssemblyConfiguration.equipmentQueryPort()` → `SessionScopedEquipmentAdapter.empty()`（sessionFacts=()→null）运行期恒 TOOL_EMPTY——本轮已替换为 `SessionDerivedEquipmentAdapter`（A2）。

## 3. 依赖裁决（D-01，pin 落地）

- parent `D46/pom.xml` dependencyManagement 新增三件 victools=**4.38.0**（jsonschema-generator / module-jackson / annotations，共 ≤6 行，A1）。
- 真因留痕：dashscope-sdk-java 传递 4.31.1 经 nearest-wins 压制 4.38.0，module-jackson 4.38.0 引用的 `AnnotationHelper` 在 4.31.1 缺失 → NoClassDefFoundError（D45 gates-G1-G8.md L29 旧结论"缺件需联网"已证伪）。
- PIN-AFTER 证据：`verify/dependency-tree-victools-PIN-AFTER.txt`（三件恒 4.38.0、无 omitted 混配）。
- 本仓 D46 测试面无 MethodToolCallbackProvider 反射生成依赖（沿用 D45 纯反射契约对账范式），pin 属**解锁性修复**，非本轮测试通路必要件——如实区分。

## 4. 环境命令模板（复用有效）

- `JAVA_HOME=D:\SoftwareInstall\JDK\JDK21`；mvn=`D:\SoftwareInstall\Apache\Maven\apache-maven-3.9.16\bin\mvn.cmd`；本地仓 `D:\SoftwareInstall\Apache\repository`（settings.xml `<localRepository>` 实测，非默认 ~/.m2；`settings-offline.xml` 在该 conf 下**不存在**——本轮全程 `-o` 离线上跑成功，联网假设无必要）。
- MySQL 8.x `ai_db`（root，密码 env `MYSQL_PASSWORD` 注入，每 pwsh 块重注入）；JDBC 驱动实测 `mysql-connector-j-8.0.31.jar`。
- PowerShell 7 唯一 shell；输出 UTF-8。

## 5. 预算终账

- mvn：**13 次**（任务书 ≤12；第 13 次＝G-2 真库终轮，用户显式"追加"授权后执行，超支如实登记）。
- 应用重启：0/2。真实模型调用：**0**（A5 未启，全程 mock/纯 JVM/真库读）。
- 独立 JVM 对账 1 次（VerifyPurge.java，走 java 单文件模式，不占 mvn 预算）。
