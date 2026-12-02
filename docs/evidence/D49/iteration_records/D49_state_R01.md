# D49 状态 R01（备件库存只读查询，2026-12-02）

| 维度 | 值 |
|---|---|
| 锚点 | HEAD `86f3beb`＋**未提交**（A7 未授权，禁 commit 纪律遵守；porcelain 26 行全授权面见 cases/ledger-and-porcelain.md）；骨架跨代 pom 改动已回归确认（D48 `mvn -o -q test-compile` EXIT=0，phase0 留痕） |
| **Phase 0** | P0-1 documentId 恒空=已修（SELECT 列+键名双修，断言锁 4 例）/ P0-2 存在性探测闸=已加 / P0-3 注释与 collation 对账=已登记（注释失准不顺手改）/ P0-4 module 错字+锚点=已修 / P0-5 已授权建表并回读；RED（8F）与 GREEN（11/11）输出均在 `defect-first/phase0-defect-fix.md`；**G-0=绿** |
| 契约 | catalog v6（SHA `25fb903a…b8271`）/ matrix v5（`bab13ee5…539f7`，rows 6/testCases 26/键名 id）/ stock schema（`5bf1b8ad…93de8`）/ query schema（`81e80c7f…2d0e`）——module=D49/D49_ROQOSPI；三方逐字+守卫双臂=ToolContractV6 8 例；D49-E1（202 字超限）修后指纹三方对账一致（contract/contract-hashes.md） |
| 备件数据面 | 档①=`two_spare_part_stock`（A2 建，0900_ai_ci / **15 列**（§7.3 未列 `updated_at NOT NULL` 无默认值→D49-E4 登记）/ 4 索引 / **结案 0 行**（purge+IT 双对账，探针重跑复核=probe-d49-table-exists.txt））；`d49_table_extract/row` 不存在→档①历史表格轨表级 NOT RUN（只探测禁建）；档②=已实现（D-15 投影防呆锁）；档③=DisabledSparePartQueryAdapter 文案已同步逐字（D-07） |
| 三要素 | stockUpdatedAt 来源=**data_as_of**（行 `updated_at` 未投影：**是**——STOCK_COLUMNS 12 列结构防呆+2099 诱饵双锁）；stockUnit=`stock_unit` 原值零换算；availability 三值封闭（IN_STOCK/OUT_OF_STOCK/UNKNOWN） |
| 四类负向 | 无库存 6+7 / 过期 7 / 单位 6 / 权限 7 + 禁猜 12 + 契约 8 + IT/回归锁 5 → **伪造 token 命中=0**（`\d+\s*(件|个|套)`/`IN_STOCK` 无源档扫描）；映射表=cases/four-negative-matrix.md |
| 缺陷修复 | 功能轮再暴露 D49-E1~E5（负向报告 §2）：E1 契约字数（修）/E2 service 非 AUTH 伪装（修+白名单偏差登记）/E3 档②文案数字（修）/E4 表 DDL 缺省值（登记不改）/E5 测试前缀误写（修+Purge 对账 2→0） |
| 回归 | **D49 首基线：12 类 65 run / 0 fail / 0 error，BUILD SUCCESS**（logs/phase2-green-summary.md；轮 10 曾 66 run/2F/1E——差 1 行系 surefire 将 @AfterAll 失败单列，用例集未增删，逐类构成 4+6+6+4+6+7+7+7+1+3+8+6=65 现算）；参照轮：D48 42/42、D47 57/57、D46 34/34（非本轮，D48 本轮仅编译级） |
| 冒烟 | Started 8.451s / 9090 / catalog 端点 6 工具 v6（双备件可见+schemaSha 一致）/ 无身份 invoke 双面 4001 DENIED_CONTEXT（remoteCalled=false，端口零触达）/ **档位探测日志 NOT RUN**（auth 凭据表未建=授权外，任务书 N4 预置口径，禁写 PASS）/ 进程已回收 |
| 环境 | ENV-01 fontcache 覆盖参数已用；MYSQL_PASSWORD=fallback 本地默认（测试环境口径）；探测与 collation 原始输出在 scan/db-table-probe.md + logs/probe-d49-table-exists.txt |
| **R2.2 命名** | 新增件=`two_spare_part_stock` / `schema-two-spare-part-stock.sql` / `TwoSparePartStockRepository` / `app.tool.spare.*` / `SparePartStockPort/View/Args` / `StockAvailability`（源码文件名零代际号）；既有代际件改名数=**0**；守卫作用域=新增清单（SpareNamingGuardTest 硬/软两级，禁全仓扫描——60+ 既有命中豁免） |
| 偏差 | D-01~D-18 状态沿 Phase 1 登记未变；执行轮新增登记：①service +6/-1（E2 公共面缺陷修复，契约原文准据，请用户验收复核 diff）②Disabled/Repository 两常量改 public（测试可达性）③冒烟台账落点纠偏+历史 ledger 误删已按 HEAD blob 恢复（8 行，G-5 结案行）④mvn 13/10 超支 3（全可逆动作，两级制软告警） |
| 预算 | mvn **13/10**（超支登记）；启动 1/2；真实模型 0/0；新建表 0/1（A2 已用毕，禁再建） |
| §14 移交 | N1 档①链路绿（夹具）不证业务真值→D50 主数据源；N2 data_as_of 已落地（本轮闭合）；N3 chainBudget 不接线维持；N4 HTTP 身份轨 NOT RUN→**D50 候选 A8**（建 `two_auth_principal`+PrincipalRepository 同步，勿改名夹带）；N5 真实模型环不伪造；N6 备件侧已同步/ticket 侧不动；N7 elapsedMillis 登记不改；N8 首基线 65 已建，骨架迁移清单含 test 非空校验建议保留；N9 审计落库/行级归因不做；N10 全仓命名收敛 D50 再议；N11 身份表 STOP 线遵守；N12 跨仓提醒已转达记忆 |
| 下一步 | 用户验收（A7 commit 待授权）→ 授权则 commit + 记忆合并终态；D50 输入见本行 §14 列 |

## 本轮制度化教训（并入 D50 携带）

1. **契约文件必须被真实装载路径消费**：Phase 1 落码的 catalog/schema 从未过
   ToolCatalog bean 装载——"三方逐字"若只测磁盘文本对比，202 字超限会潜伏到
   冒烟才炸。基座首触（bean 构造）=本类缺陷唯一可靠暴露点，后续轮把"装载臂"
   列为契约测试必备第四臂。
2. **同型 fake 基座优先于 mock 框架**：JdbcTemplate 子类覆写按 SQL 列清单裁剪
   投影，使"没 SELECT 的列拿不到"结构性成立（Mockito varargs 已证伪，禁再用）。
3. **前缀纪律=清理唯一判据**：IT 自写前缀错误把 2 行真库残留逼出来，恰好证明
   "用后归零"断言不是装饰。
4. **文件复制/删除历史留痕件前必须先核 HEAD/磁盘双态**（本轮误删模块树
   8 行 ledger，幸有 HEAD blob 可恢复——可逆侥幸不可复制为习惯）。
