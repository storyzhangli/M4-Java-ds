# D48-R01 状态文件（工单查询与详情工具轮）

## 标题：D48 R01 交付态（two 线，模块 D48/D48_WOQADT，包 com.zl.d48）

| 维度 | 状态 |
| --- | --- |
| 锚点 | HEAD `e9ccb0a` 之上，A7 commit 前（本轮授权，待终检后执行） |
| 主码 | 4 新（TicketDetailArgs/TicketDetailView/TicketDetailPort/SessionDerivedTicketAdapter）+ 2 改（ToolCatalog 三不变量/ToolAssembly 5 装配）+ 交付前自查 1 修（D-15）+ 可见性 2 修（D-13/14） |
| 契约 | catalog v5（5 工具，module 错字修正）/ matrix v4（rows5/cases18/NI8）/ schema 5 件（2 新 1 改）——哈希锁见 evidence/D48/contract |
| 测试 | **42/42 F0E0S0**（7 类，D48 首个测试面）；台账 TempDir 零污染 |
| 冒烟 | 1/2：Started 6.365s、catalog=5 v5、运行时 sha==磁盘 sha、schema 200、invoke 未身份 fail-closed 4001、台账 21 列 ANONYMOUS 行 |
| 预算 | mvn 5/8；启动 1/2；真实模型 0（NOT_RUN）；建表 0；A4 未做（tracked 台账定性维持） |
| 门禁 | G1 LEAK=0 ✅ G2 三态闭环 ✅ G3 五类四件事 ✅ G4 契约 v5+三不变量 ✅ G5 21 列+证据出模块树 ✅ G6 零越界 ✅ G7 冒烟+端点 5 工具 ✅ G8 gitignore 补+porcelain 核对 ✅ |
| 偏差 | D-11~D-18 登记于 scan/d48-scan-addendum.md（含 D-17 守卫自抓虫事故） |
| NOT_RUN | A5 HTTP 认证轨 / A6 真实模型 / N2 真实多工单 / N3 链预算——报告禁写 PASS 面清单同表 |
| 移交 | O-D48-1~6（凭据表 / 工单主数据 / 链预算接线 / 模型环 / 侧信道 / Disabled 僵尸类） |

## 本轮三条制度化教训

1. **同型性必须物化为断言**：CU-3 三字段全等表取代口头"同型"承诺（D-15 裸 IAE 缺陷即被其逼出）。
2. **结构守卫也会带病上岗**：不变量③自身等价模型错误被 39 红全量杀死（D-17）——新闸上线必须有"现状必过+篡改必拒"双臂。
3. **白名单是上限非义务**：service 0 改动即达成 D-04（F22），改动面比任务书预期更小是"更严"不是"缺失"，但必须登记（D-16）。
