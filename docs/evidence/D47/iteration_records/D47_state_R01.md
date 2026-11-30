# D47 状态 · R01（只读故障知识检索工具 · 证真轮）

> 标题纪律：本文件属 **D47**（D45 曾误写 D44 教训）。

## 基线

- 仓根：`E:\AI\project\AI-Learning-two-lp\M4-Java-ds`；锚 HEAD `79efe1f`（D47 项目基础骨架）
- 模块：`D47/D47_ROFKRT`；包 `com.zl.d47`；端口 9090；main 392→395（+3 新主文件）；test 0→7 文件（6 类+1 工装）
- 工作区状态：本轮**未 commit**（G-8）；git changed=13 项全部对应 §7.1 白名单+F23 裁决

## 预算

- mvn：**6/8**（run1 语法败、run2 包名败、run3 枚举败、run4 五败、run5 一败、run6 全绿终态）
- 应用重启：0/2（未启动进程，纯 JVM+surefire）
- 真实模型调用：0（本轮零模型）

## 改动清单（实测）

新增主码 3：`tool/port/DocumentAttributionPort.java`、`tool/port/model/DocumentAttribution.java`、
`tool/port/KnowledgeDocumentAttributionReader.java`
改动主码 3：`tool/adapter/KnowledgeManualSearchAdapter.java`（死分支复活+归因+裁剪+INFO 行，
+~60 行含注释）、`tool/config/ToolAssemblyConfiguration.java`（+reader bean+适配器扩参）、
`tool/web/ToolInvokeController.java`（+1 行 traceId 透传，**F23 偏差裁决**）
契约 3：catalog v3（含 F22 module 错字修正）/ search schema / matrix v2
配置：`src/test/resources/application-tool.yml` +max-sources:5（A1/D-03）；根 `.gitignore` +D47 条目（G-7）
测试 7 文件：ToolTestKit + 6 类 31 用例

## 结果

- `mvn -o test` run6：**BUILD SUCCESS 31/31**（5+7+6+7+3+3）
- 门禁：G-1~G-8 全 **PASS**（verify/gates-G1-G8.md）；G-1 硬判据 times(2)+never() 双向闭合
- 三处口径收敛：maxArgLength 200==query.maxLength；topK 5==maxResultItems==matrix；max-sources 5>语料 3

## 未决与移交（D48）

- O-D47-1 已入库 ledger 历史行出库（A8，git rm --cached 待授权）
- O-D47-2 matrix ticket/spare 行 forbiddenFields 身份字段声明缺口
- A4 真库 IT NOT RUN（ddl+P01–P10 已冻结 temp_docs/D47/ddl/）
- ChatClient 第二路 NOT RUN；D46 33 继承类 NOT RUN（连坐第四次复发）
- INFO 行无 traceId 关联字段（端口签名越界，D48 评估）
- one/two 线 D47 均执行完毕即更新记忆 p1_AUNO9RnTz-Q 至 79efe1f/D47_ROFKRT 口径

---

## §R02 增补（2026-11-30 全盘扫描轮）

- mvn 预算：R02 **1/4** 一次全绿；终态 **7 类 34/34**（31 继承 + RD1–RD3）
- 修复：D-47R2-01 Reader fail-open→fail-fast（P1）/ 02 yml 悬空路径注释×4 / 03 Spec javadoc
  陈旧 128 / 04 matrix 重复 TOOL_DATA_UNAVAILABLE×2 / 05 bean 方法名大写 / 06 e2e 证据
  补 .json / 07 Reader 生产类零覆盖→新测试类
- 复扫维持：G-1~G-8 全 PASS；HEAD 79efe1f 未 commit；D45/D46 零触碰；凭据零净新增
- 证据更新：contract/contract-hashes.md 重锁（matrix 新 SHA 027f5b43）；
  e2e/tool-call-trace.json 补盘；logs/d47-r02-run1.log
- 报告：docs/proj_docs/D47/D47-R02-质量报告.md（总评 B+，P0/P1 清零）
- 遗留不变：O-D47-2 / A4 / A8 / 33+34 继承类未迁 / INFO 无 traceId——见报告§四
