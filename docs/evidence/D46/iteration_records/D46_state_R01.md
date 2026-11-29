# D46 状态 R01（只读设备查询工具·数据可用轮，2026-11-29）

## 1. 本轮目标 / 白名单触碰

目标：让 `get_device_status` 从空心装配（恒 TOOL_EMPTY）变为**真出九字段可溯源设备事实**，同时闭合 victools 依赖仲裁（I-02）与契约 v2。
触碰面（git status 白名单 13 条，白名单外=0，未 commit——H11）：
- 主码修改 3：`ToolInvokeService.java`（G3 owner 轴 DENIED_SCOPE 统一，D-04）、`ToolAssemblyConfiguration.java`（`.empty()`→`SessionDerivedEquipmentAdapter`，A2，≤5 行）、`EquipmentQueryPort.java`（default 重载 `lookupEquipmentStatus(args, ctx)`）。
- 主码新增 4：`adapter/SessionDerivedEquipmentAdapter.java`、`port/SessionEquipmentFactReader.java`、`port/HistorySessionEquipmentFactReader.java`、`port/model/EquipmentFactSource.java`。
- 契约 v2 3 件（catalog/matrix/get_device_status.schema）＋ parent pom pin（A1，≤6 行）＋ `src/test/resources/application-tool.yml`（A3）＋ 测试 7 文件。
- 建表：**零**（复用 chat_session/chat_message 既有表，任务书禁建表 ✓）。

## 2. 门禁

G-1~G-7 **PASS**；G-8 **CONDITIONAL PASS**（33 继承类 NOT RUN→D47）。详 `verify/gates-G1-G8.md`。
§7.4 核心判据 G-2 达成：真库 OK/同形/EMPTY 三断言 + 清理 0/0（独立 JDBC 复核）。

## 3. 测试矩阵

| 面 | 数量 | 结果 | 日志 |
|----|------|------|------|
| 纯 JVM 6 类 | 28 | PASS 28/28 | test-run1~4.log |
| 真库 DeviceG2RealDbTest（A4 门 `-DD46_G2_RUN=true`） | 3 | **PASS 3/3**（mvn#13） | g2-run5~9.log |
| D45 继承 33 类 | — | **NOT RUN**（D-05） | — |

## 4. 依赖裁决（D-01/I-02 闭合）

parent pin victools 三件=4.38.0 后 dependency:tree 实证无 4.31.1/混配（`verify/dependency-tree-victools-PIN-AFTER.txt`）。D45"缺件需联网"旧结论作废，新旧对照留痕于 contract-hashes/BASELINE-NOTE。

## 5. 安全 / 预算 / 熔断

- 零真实模型调用（A5 未启）；零写面主码；remoteCalled 全 false；凭据扫描 0 命中。
- mvn **13/12**（+1 用户追加授权，fix-log 登记）；重启 0/2；单用例超时上限 180s 未触。
- 熔断项零触碰（建表/泄漏/exclusion/意外外呼/为绿引模型）。

## 6. 授权状态收口

A1 pin ✅已用、A2 装配 ✅、A3 tool.yml ✅、A4 真库 IT ✅（G2 终轮含追加）、A5 真实模型 ✖未启、A6 跨库 DDL ✖（转 D47 议题）。历史 W-1/O-09/O-10/O-11 仍无应答（不伪造）。

## 7. O 项（转下轮）

- O-D46-1：D45 33 测试类迁入 D46＋knowledge/rerank 全量回归（G-8 转正条件）。
- O-D46-2：G2 上下文策略升级最小 slice 配置类（当前 5 @MockitoBean 可用但脆）。
- O-D46-3：台账路径 CWD 语义文档化已在 audit 完成；仓根级聚合落盘待 D47 裁决。
- O-D46-4：pdfbox fontcache 目录已按 D-06 建 `docs/temp_docs/D46/pdfbox-cache`（pom 值未动，H10）；ENV-01 告警消除复验并入 D47 全量轮。

## 8. 结论

**D46 R01 成立（tool 数据面真通口径）**：两个"能真出数据"的第一例落地——装配真实、提取真实、库真实、权限真实、审计真实；继承回归按纪律留账。

---

## 9. R02 增补（全盘扫描整改轮，2026-11-29 同日）

- 缺陷处置：R2-D1(P1 ctx 僵尸参→双参面真接线+3 专测) / R2-D2(P1 gitignore 补模块级 temp_docs) / R2-D3(P2 映射去重) / R2-D4(P2 registeredPorts 修正) / R2-D5(P2 policy null 防御)——全修；实测排除 4 疑点（schema 一致/pageSessions 排序/multi-catch/单设备边界）详 `verify/r02-scan-and-fixes.md`。
- 复跑：**8 类 34/34 全绿**（d46-r02-full-run1.log），G2 真库行为等价复验+清理 0/0；R02 预算 mvn 1/4、零新触碰白名单外。
- 判定不变：G-1~G-7 PASS / G-8 CONDITIONAL（D47 继承回归转正）。
