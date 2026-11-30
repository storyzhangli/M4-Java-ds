# D47-R01 回归声明（regression-D47）

## 本轮实测

- `mvn -o test`（JAVA_HOME=JDK21，Maven 3.9.16，本地仓离线）：run1–run6，
  run6 终态 **BUILD SUCCESS 31/31**（逐类计数见 surefire-reports 截图行，
  `logs/D47/d47-r01-run6-final.log` SEQ 登记）。
- 编译警告：仅既有 `ClassifiedResponseErrorHandler` deprecation（骨架自带，零触碰）。

## 继承面 NOT RUN 声明（禁写 PASS）

| 项 | 状态 | 说明 |
|---|---|---|
| D46 的 8 类 34 用例 | **NOT RUN** | 骨架 test=0（测试连坐第四次复发：D44→D45 丢 20 类、D45→D46 全丢、D46→D47 全丢）。任务书 H9 明示禁迁移目录，本轮按白名单从零建 6 类 31 用例 |
| D45 期 33 类 | NOT RUN | 同上链，D46 R02 已登记移交，持续挂账 D48 |
| 真库 IT（A4：d47_auth_principal 播种） | NOT RUN | 涉 MySQL 写默认不启动；ddl 冻结预期已落 `docs/temp_docs/D47/ddl/` |
| ChatClient 模型回环第二路 | NOT RUN | D-08"两路任一"，控制器路已 PASS；mock 回环对证真零增益 |
| 真实模型调用 | 0 次 | 本轮零模型（最小调用原则），全程离线 |

## 端点面恒等

本轮未动任何 Controller 路由/DTO 字段语义（ToolInvokeController 仅 +1 行 data key，
F23 裁决），既有 57 端点清单恒等（D46 实证数）；`POST /api/v1/tools/invoke` 响应体
data 面新增 traceId 键（additive，无消费者破坏）。

## 风险与后续

- surefire tmp 台账文件位于 %TEMP%（测试纪律：不入库、gitignore 域外），交付样例已
  复制至 evidence，原始路径在 state 留痕。
- D46 R02 的 5 处缺陷修复（ctx 接线等）随骨架 `79efe1f` 继承，本轮 6 类中 ES/PF 间接
  复证其在线（virtual-NN 线程名+auth 生效），但 8 类全量回归仍待 D48 补迁。
