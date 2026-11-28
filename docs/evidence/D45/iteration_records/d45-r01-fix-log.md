# D45-R01 编码过程偏差与修复留痕（iteration_records）

时间线：契约落盘 → 主码 33 件 → 编译 4 轮 → 主码补齐 3 件 → 测试 7 类 → 契约/测试修正 5 轮 → 终态

## A. 主码编译期自伤（3 处，编码段内已修）

1. ToolInvokeService 内 `record ScopeDeniedException extends RuntimeException`：record 不允许
   继承类 → 改 static final class（栈帧关闭控制流信号）。
2. ToolCatalog `put().equals(null)` NPE 隐患 → putIfAbsent（前段已修）。
3. ToolArgumentValidator 静态 Map 全局态 → 构造注入 ToolCatalog（前段已修）。

## B. 编译失败定界（mvn 1→4 次）

- 失败 1（14 错）：
  - **@ToolParam 无 name() 成员**：P0 复证 F04 的 javap 记录有误（实际成员=description/required）。
    修复=移除 12 处 name= 属性；参数名保留实证：编译日志 `[debug parameters release 21]`
    → -parameters 旗标在父 POM 已开启，字节码含真实形参名，schema 语义零变化。
    设计影响：契约"显式命名"防线由注解面转移到编译旗标面——D46 若换编译配置必须复核此前提
    （登记 I-03）。
  - ToolAssemblyConfiguration 引用不存在的 FaultManualSearchAdapter → 改 KnowledgeManualSearchAdapter。
- 失败 2（1 错）：multi-catch `RuntimeException | UncheckedIOException` 子类冗余 → 删后者。
- 成功：mvn 4/12，388 源文件（352 既有 + 36 tool），数字吻合。

## C. 运行期契约面偏差（mvn 6→10 次逐轮暴露，全部修复）

| # | 现象 | 根因 | 修复 | 定性 |
|---|---|---|---|---|
| C1 | Loader 加载 schema 空路径 | 契约键=schemaRef，Loader 读 schemaResource（KEY_FACTS ④ 预判命中） | Loader 改 schemaRef 优先+别名兼容 | 主码/契约两侧口径统一 |
| C2 | 目录拒载：No enum TOOL_UNSUPPORTED | 契约 possibleReasonCodes 造了 12 码之外的码 | 契约统一改 TOOL_DATA_UNAVAILABLE | 任务书 12 码为权威，契约笔误 |
| C3 | 目录拒载：description 超 200 字（query_spare_part 261 字） | 契约撰写时塞入 D4 裁决背景 | 压缩至 134 字，catalog/schema/adapter 三点同步 | 背景信息移入 matrix.evidenceAnchor，不丢 |
| C4 | 目录拒载：manual description 标点漂移（。/，） | 前轮修复只对了 query_ticket/query_spare_part 两件 | schema+adapter 对齐 catalog"，返回"形 | G-3 三点一线纪律补全 |
| C5 | SchemaContract 4 参数描述漂移 | 契约修正时 schema 追加值域细节，注解未同步 | 12 个 @ToolParam description 对齐 schema 全文 | 注解面=模型可读面，必须逐字 |
| C6 | victools NoClassDefFoundError | Spring AI 反射生成 inputSchema 的运行时件不在本地 m2（F04"全内置"仅注解面成立） | SchemaContract 改纯反射三方对账（-parameters 字节码面，与生成器输入同源） | 环境事实修正 + D46 阻断项 I-02 |

## D. 测试断言口径修正（mvn 9→12 次）

1. 注入用例：manual query pattern=控制字符拦截（非 XSS 字符集）→ 用例改 \u0007 样本（契约语义为准）。
2. 匿名留痕用例：空 args 先触 G1 oneOf 拒 → 改合法最小参数到达 G3（断言门序正确暴露）。
3. matrix 断言：顶层键实为 rows/testCases（非 tools/rules）；列数 20=任务书 19 列"超时默认/上界"
   合写拆分（新偏差 D12）；requiresAuthorization 列语义=本轮新授权需求（中文状态），运行期
   身份门在 identityRequirement 列（新偏差 D13 口径澄清）。
4. auditAction 断言值对齐目录实值 invoke.get_device_status。

## E. 全量回归唯一红（非本轮引入）

- TableRecordPersistenceIntegrationTest：d45_table_extract 物理表缺失；DB 连接正常，
  javadoc 明确该表=one 线在共享 ai_db 预建职责。定界=跨线共享环境前置（I-01），
  白名单纪律内不修既有测试/DDL。

## F. 纪律自检

- 零真实模型调用（无 API 触达；surefire 全程 mock 钉死）✔
- 零写面（无 DDL/DML；台账仅 temp 文件）✔
- 未 commit/push（HEAD 恒 25d54b9）✔
- 既有文件零触碰（git status 白名单外=0）✔
- UTF-8 无 BOM（全部落盘走 [Text.UTF8Encoding]::new($false)）✔
