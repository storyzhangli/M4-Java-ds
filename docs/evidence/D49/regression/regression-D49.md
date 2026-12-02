# regression-D49.md｜回归门禁（R01 执行轮）｜2026-12-02

## 1. 轮内双臂

| 臂 | 口径 | 结果 |
|---|---|---|
| 基线不回滚 | Phase 0 三类 11 例（RED 8F→GREEN 11/11）在功能轮后必须仍绿 | ✅ 11/11（含于终态 65） |
| 终态全量 | D49 模块 `mvn -o test`（profile=tool） | ✅ **65/65 FAIL=0 ERR=0 BUILD SUCCESS**（`docs/temp_docs/D49/phase2-green-mvn.log`） |

## 2. 跨代面（service 公共改动的影响隔离）

本轮唯一公共面改动=`ToolInvokeService` ExecutionException 承接加 AUTH_ 前缀闸
（D49-E2）。隔离证据：

1. **同模块既有面**：fault_manual/ticket/equipment 相关映射由同一 65 例全量覆盖
   （Phase 1 契约/装配既有测试 + 本轮新增），改动后轮 10 全量 66 中该三面零失败、
   终轮零失败 → 行为差异面收敛到"非 AUTH RetrievalException"唯一新语义。
2. **跨模块**：D48 模块为 `com.zl.d48` 独立包，与 `com.zl.d49` 无编译/运行耦合；
   骨架 commit 删 pom groupId 的构建面风险已在 P0-5 实测（D48
   `mvn -o -q test-compile` EXIT=0）。D48 的 42 例执行面非本模块产物，
   按参照轮纪律不计本轮成绩（如需其行为级复核，后续轮 `-f D48` 单独跑）。
3. **运行端**：9090 冒烟 catalog v6 六工具 + ticket/manual 条目原样返回
   （schemaSha256 与 Phase 1 manifest 一致）+ DENIED_CONTEXT 语义未变。

## 3. 契约指纹对账

`contract/v6-sha256-manifest.txt`（Phase 1 落）→ 本轮 D49-E1 修 3 文件
（catalog/stock schema/adapter 注解）后**指纹需刷新**：已重算并附 §4。

## 4. 终态指纹（2026-12-02 R01 结案时现算）

```
25fb903a53a6ea2d972754c6d91331f4cd060e88d95af6feadd7a8293d6b8271  tool-catalog.json
bab13ee5ab6e95d363030db15a11dca6a44a24b86bb244a29b33a75b078539f7  permission-side-effect-matrix.json
5bf1b8adc789b71c48d0371cfe9445319efbfa63e0d722bfbf75b18958a93de8  get_spare_part_stock.schema.json
81e80c7f1f6208c14584f1c242bdd62b1d2270bf0220d1c469a2bc16e5dc2d0e  query_spare_part.schema.json
```

对账三方一致：①catalog 内嵌 `schemaSha256` 字段引用值 = 对应 schema 文件现算值
（SpareToolContractV6Test 四方逐字断言绿）；②catalog 现算值 = 冒烟端点实测
`catalogSha256`（smoke-boot-summary.md）；③与 `contract/v6-sha256-manifest.txt`
（Phase 1 锁版件）无漂移。**D49-E1 描述改动未破坏 manifest 同步**（Phase 1 锁版即
为修后文本）。

## 5. 遗留回归项（下轮候选）

- G-7 档位日志端到端臂（待 auth 凭据表授权建表后复跑冒烟）。
- `ToolCatalogTestSupport.java` L15 过期注释（声称 catalog"仍 D48_WOQADT 原值"，
  实际 L18 已指 D49 模块——注释与契约冲突元规则，下轮随手清）。
- D48 模块 42 例行为级复核（本轮仅编译级）。

