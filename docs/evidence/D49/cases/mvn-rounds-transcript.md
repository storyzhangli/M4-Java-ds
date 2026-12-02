# cases/mvn-rounds-transcript.md｜mvn 各轮判定行（预算 13/10 实况）

原始完整输出恒在 `docs/temp_docs/D49/*.log`，本件仅摘录判定行（汇总现算口径）。

| 轮 | 日志 | 命令面 | 结果 | 定性 |
|---|---|---|---|---|
| 1 | （P0 轮）phase0 D48 基线 | `mvn -o -q -f D48\D48_WOQADT\pom.xml test-compile` | EXIT=0 | 跨代构建面绿（P0-5③） |
| 4/7 | phase0-red / phase0-green | -Dtest 三类锁 | RED 8 fail → GREEN 11/11 | Phase 0 双臂 |
| 8 | phase2-spare-mvn（首） | -Dtest=Spare*,TableDocumentIdRegressionTest | 编译失败：SpareEmptyVsUnavailableTest L95 未声明 IOException | 测试件缺陷（修） |
| 9 | phase2-spare-mvn | 同上 | 全类 ERROR×34：`TOOL_CATALOG_REJECTED: description 超 200 字: get_spare_part_stock` → 修 D49-E1 后 **65 跑：9F/1E→逐条裁决**（首轮断言级 7 差，见负向报告 §2） | **D49-E1 契约缺陷暴露轮** |
| 10 | phase2-full-mvn | 全量（去 filter） | Tests run: 66, Failures: 2, Errors: 1 —— ①真库 IT Timestamp 断言（驱动 4.2 行为）②cleanup 归零 2≠0（D49-E5 前缀）③oneOf 行为臂语义反（validator 恰一为权威） | 既有 63 例对 service 改动零回归 |
| 11 | （中间修 D49-E1/E2/E3/E5 + 测试 4 处） | — | — | 可逆动作软告警继续 |
| 12/13 | phase2-green-mvn | 全量 | **Tests run: 65, Failures: 0, Errors: 0, BUILD SUCCESS, EXIT=0** | 终态主证据 |

> 66→65 差一行说明：轮 10 的 66 含 `SpareStockFixtureTest` cleanup 断言在
> surefire 记为独立失败行（@AfterAll 阶段），轮 13 该类 1 例正常计数——用例集
> 未增删（12 类构成在日志逐类行可复算：4+6+6+4+6+7+7+7+1+3+8+6=65）。
