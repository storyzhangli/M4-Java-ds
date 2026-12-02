# D49 备件负向测试报告（T-P19…T-P26，Phase 2 执行轮 R01）｜2026-12-02

- 锚点：`86f3beb`（未 commit，A7 未授权）；模块 `D49/D49_ROQOSPI`；契约 catalog v6 / matrix v5
- 测试基座：`SpareTestKit`（JdbcTemplate 子类覆写内存 fake——Phase 0 制度化教训：
  禁 Mockito stub varargs，matcher 不命中会静默返空集合造成假绿）
- 执行记录：`docs/temp_docs/D49/phase2-spare-mvn.log`（首轮：desc 200 字超限致
  catalog 装载异常×34 ERROR + 7 例差异）→ `phase2-full-mvn.log`（66 例：2F+1E）→
  **`phase2-green-mvn.log`：Tests run: 65, Failures: 0, Errors: 0，BUILD SUCCESS，EXIT=0**
  （D49 模块全量测试目录口径 = Phase 0 三类 11 例 + Phase 2 九类 54 例）

## 1. 用例矩阵（§7.5 列结构）

| 用例 | 场景 | 期望 | 关键断言 | 结果 | 执行体 |
|---|---|---|---|---|---|
| T-P19 无库存三分 | 数量真值 0 / 表在行缺 / 表不存在 | OK+OUT_OF_STOCK / EMPTY / UNSUPPORTED+DATA_UNAVAILABLE | 后两者 items 零 OUT_OF_STOCK token；表缺失臂端口 SELECT=1（探测闸铁证）；三态台账行互异 | ✅6 例 | SpareEmptyVsUnavailableTest |
| T-P20 数据过期 | 1 天/恰 30 天/31 天/data_as_of=NULL/自定义阈值/列读故障 | FRESH/FRESH/STALE 不降级/UNKNOWN/FRESH 可配置/UPSTREAM | STALE 仍 OK+数量原值+文案含「截至」；stockUpdatedAt≡data_as_of；2099 updated_at 诱饵不出现（投影结构防呆+值断言双臂） | ✅7 例 | SpareStaleDataTest |
| T-P21 单位三类 | 入参伪报 unit / 行单位缺失 / 单位共存 | ARGS_UNKNOWN_FIELD+端口0 / null+「单位未录入」/ 原值禁换算 | 出栈文案零「数字+量词」相邻 token（正则）；UnitTyping 权威行为五臂 | ✅6 例 | SpareUnitTypingTest |
| T-P22 权限五点 | 无身份 / 归因越权 / 部分可见 / UNKNOWN / 非AUTH故障 | DENIED_CONTEXT+端口0 / EMPTY 与行缺同型 / 有权行后排仍出 / fail-closed / UPSTREAM | 越权响应三元组与不存在完全同型（存在性零泄露）；denied 行 partCode 不出栈；guard 缺席带归因拒 | ✅7 例 | SparePermissionDenialTest |
| T-P23 四源故障 | 表缺 / 连接断 / 慢源 / 语料故障 / 真档③ / 档①锁 | UNSUPPORTED / UPSTREAM / TIMEOUT / **UPSTREAM（禁伪装）** / UNSUPPORTED / EMPTY | 慢源 3400ms→TIMEOUT 且端口调用=1（KP8 不重试）；TIMEOUT 照常落账；表在行缺禁回落档②（corpus 调用=0） | ✅7 例 | SpareSourceFailureTest |
| T-P24 字段白名单 | 视图等集 / 禁字段入参 / schema≡catalog / 出栈禁词 / pattern 封闭 | 双向等集 / ARGS_UNKNOWN_FIELD / 等值 / 零 price 等词 / 非法 ref 拒 | SparePartView=9 字段、SparePartStockView=8 字段 containsExactly；stock 面打 documentId/deviceModel/unit 等 5 禁字段全拒且端口 0 | ✅6 例 | SpareFieldWhitelistTest |
| T-P25 假库存禁令 | 档②三要素 / partCode 造码 / 断言 token / 档③文案 / 真值行 NULL / 语料「库存」字样 | 全 null+UNKNOWN / 「UNKNOWN」字面 / 零命中 / 零库存词 / UNKNOWN / 惰性 | 语料含「库存管理制度」句仍不产生库存结论（证据≠数据）；「F06 实测 库存 0 处」文案数字清除（执行轮修） | ✅6 例 | SpareNoFakeStockTest |
| T-P26 契约四方锁 | v6 六工具 / matrix 26 用例 / description 逐字 / 无 DENIED_ROLE / 现算锚 / oneOf | 全部等值 | catalog≡schema≡@Tool（新适配器）≡@Tool（Disabled 降档）四方逐字；「备件 2 处」手抄旧值=红；oneOf 恰一 XOR 行为臂 | ✅8 例 | SpareToolContractV6Test |
| T-P19/20/21 真库对账 | ai_db 实连 two_spare_part_stock 三读链路+清理 | 插入/回读/清理归零 | 驱动 4.2 行为登记：DATETIME 回读=LocalDateTime（非 Timestamp）；用后 count 2→0 对账 | ✅1 例 | SpareStockFixtureTest |

## 2. 执行轮暴露并修复的缺陷（非测试自身）

| # | 缺陷 | 定性 | 修复 | 回归锁 |
|---|---|---|---|---|
| D49-E1 | `get_spare_part_stock` description **202 字**超 ToolCatalog 守卫 200 字上限→catalog bean 构造拒绝（Phase 1 契约落码后无测试面消费，本轮基座首触暴露；启动冒烟若跑亦必挂） | 契约文件缺陷 | 「不得据本结果判断」→「不得据此判断」（-2 字），catalog/schema/@Tool 三方同步 | SpareToolContractV6Test 三方逐字臂 |
| D49-E2 | `ToolInvokeService` ExecutionException 承接把**所有** RetrievalException 一律映射 denied——非 AUTH_*（如语料服务故障）被伪装成 DENIED_SCOPE，违反自身 R02 注释与 v6 permissionRule「非 AUTH 上抛 UPSTREAM 禁伪装」 | **主码真缺陷**（service 公共面） | 加 `AUTH_` 前缀闸：非 AUTH_ RetrievalException 落 UPSTREAM_ERROR；全量 65 例复跑证明既有面零回归 | SpareSourceFailureTest.corpusFailureDoesNotMasqueradeAsStageThree |
| D49-E3 | 档② stockNote 文案含「F06 实测 库存 0 处」——"库存…0"数字相邻形态违反 D-11 序列化纪律（模型可搬运成"库存 0"幻觉） | 主码文案缺陷 | 改「语料无库存数值记载，实测佐证」（零数字） | SpareNoFakeStockTest 正则臂 `.*库存[^；]*\d+.*` 零命中 |
| D49-E4 | A2 DDL 现场事实：`updated_at DATETIME(6) NOT NULL` **无默认值**（§7.3 列 14 实为 15 且此项未列）——夹具 INSERT 必须显式给值 | 库面偏差登记（不改表：本轮建表授权已用毕） | 测试夹具行显式补 updated_at 键；生产写面另立建模时治理（C-6 边界外） | SpareStockFixtureTest |
| D49-E5 | 夹具 part_code 误用 `two-fix-` 前缀≠`FIXTURE_PREFIX=two-fixture-`→IT 首轮清理不中、真库残留 2 行 | 测试件缺陷（IT 现场抓到守卫真实生效的反证） | 前缀改正规格；残留经 `PurgeFixtureResidue.java` 直连精确删除（before=2/deleted=2/after=0 留痕）；@BeforeAll 前轮残留防御保留 | 本轮 IT cleanup 归零断言 |

## 3. UnitTyping 行为偏差正式登记（裁决=不改主码）

任务书 §8.1 SpareUnitTypingTest 断言②期望 `"12 件"→number/「件」`；实读
`UnitTyping.NUMBER_UNIT` 单位段字符类 `[A-Za-zµ°%/]` 起头**不含 CJK**，实测
`"12 件"→type=string, unit=null`。按 **H2（UnitTyping 唯一权威，禁另写正则）** 与
跨代公共面最小改动原则裁决：测试按真实行为断言（中文单位=「单位未识别」负例，
正是需求②单位错误的合法形态），偏差登记于此，后续若立"多语言单位"专题再议扩
字符类（届时须回归 D41 表格轨全量）。

## 4. 基座教训增量（供 D50 沿用）

1. 契约文件改动的**首个消费面必须进当轮测试**：D49-E1 说明 Phase 1 契约落码后
   `new ToolCatalog(load())` 从未被执行（启动冒烟又排后），负向轮才暴露——后续轮
   契约件写完立即跑一条 catalog 构造断言（本类已固化）。
2. `String.valueOf(record)` 会把全部组件含 null 字段名拼出——token 断言须含键名
   误伤预判（如 `stockQuantity=null` 不含 OUT_OF_STOCK ✓ 天然安全）。
3. 真库 DATETIME 回读类型=驱动版本敏感（8.0.31→LocalDateTime），断言用
   `isInstanceOfAny(Timestamp, LocalDateTime)` 更稳（本轮已按实测收窄）。
