# four-negative-matrix.md｜需求②四类负向 → 用例映射（含四件事对照）

四类负向 = ①无库存 ②数据过期 ③单位错误 ④权限不足；每类四件事 =
码+数据面+台账+有效性对照（有效性对照=同基座下"正例必绿"证明断言非空转）。

| 需求类 | 测试类（例数） | 码断言 | 数据面断言 | 台账断言 | 有效性对照 |
|---|---|---|---|---|---|
| ①无库存 | SpareEmptyVsUnavailableTest（6） | OK+OUT_OF_STOCK / EMPTY / UNSUPPORTED→DATA_UNAVAILABLE 三态互斥 | 后两者 `items=[]`、availability=UNKNOWN≠OUT_OF_STOCK、三要素 null | 三行 status 互不相同（TempDir） | 真值 0 行→OK+OUT_OF_STOCK 同表在位臂必绿 |
| ①无库存（源缺失面） | SpareSourceFailureTest（7） | 表缺=DATA_UNAVAILABLE；SQL 错/解析炸=UPSTREAM_ERROR；权限服务炸=UPSTREAM_ERROR（禁洗 DENIED） | 全臂三要素 null/UNKNOWN | 失败行 status=对应码 | boom 注入臂与正常臂同基座 |
| ②过期 | SpareStaleDataTest（7） | STALE 仍 TOOL_OK（freshness 非状态码） | 阈值±1 天双臂+恰等=FRESH（`>` 比较）；STALE 量原值+文案含"截至"；data_as_of=NULL→UNKNOWN | — | 2099 updated_at 诱饵行在投影层不可达（D-15 结构防呆，红必现） |
| ③单位 | SpareUnitTypingTest（6） | 入参 unit→ARGS_UNKNOWN_FIELD | 按真实行为断言：`"12 件"`→string/null（偏差登记 §3 负向报告）；`"25x52x15"`/`"2..8"`→string/null 禁解析 | — | queryCalls 计数=0 证明无换算运算触达 |
| ④权限 | SparePermissionDenialTest（7） | DENIED_CONTEXT（端口零调）/ DENIED_SCOPE / UNKNOWN 归因丢弃计数 / guard 非 AUTH 异常→UPSTREAM_ERROR | 越权 vs 不存在响应同型（see same-shape-proof.md）；谓词前移铁证（6 行夹具有权在后） | DENIED 行 decision=DENY | 有权臂同夹具必绿 |
| 禁猜（横切） | SpareNoFakeStockTest（6）+SpareFieldWhitelistTest（6） | — | 序列化 token 扫描 `\d+\s*(件|个|套)`/IN_STOCK 命中=0；出参键集=白名单 12 列投影无越权字段 | — | 首轮即抓到 D49-E3 文案数字（扫描有效性实证） |
| 契约 | SpareToolContractV6Test（8） | TOOL_CATALOG_REJECTED 守卫臂（>200 字必拒，D49-E1 系此守卫自证） | 三方逐字（catalog/schema/@Tool/Disabled 降档件） | — | 篡改臂必红（D48 D-17 双臂纪律） |
| 真库 IT | SpareStockFixtureTest（1）+TableDocumentIdRegressionTest（4） | — | 12 列投影回读等值；documentId 非空等值（F09 修复锁） | 真库面不适用 | cleanup 归零断言 |

汇总现算：9 类 54 例（+Phase 0 11 例=65），与 `security/spare-negative-test-report.md`
§1 矩阵、`logs/phase2-green-summary.md` 逐类行三处一致。
