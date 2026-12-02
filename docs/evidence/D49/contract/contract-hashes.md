# contract-hashes.md｜契约 v6 指纹双口径对账（2026-12-02 R01 结案现算）

## 1. 主线文件（`D49/D49_ROQOSPI/src/main/resources/tool-catalog/`）

```
25fb903a53a6ea2d972754c6d91331f4cd060e88d95af6feadd7a8293d6b8271  tool-catalog.json
bab13ee5ab6e95d363030db15a11dca6a44a24b86bb244a29b33a75b078539f7  permission-side-effect-matrix.json
5bf1b8adc789b71c48d0371cfe9445319efbfa63e0d722bfbf75b18958a93de8  schema/get_spare_part_stock.schema.json
81e80c7f1f6208c14584f1c242bdd62b1d2270bf0220d1c469a2bc16e5dc2d0e  schema/query_spare_part.schema.json
```

## 2. 证据归档副本（本目录三件，Copy-Item 自主线）

tool-catalog.v6.json / permission-side-effect-matrix.v5.json /
get_spare_part_stock.schema.json —— 与 §1 对应文件哈希一致（复制即同字节；
如需复核 `Get-FileHash` 本目录三件即可复算）。

## 3. 运行时对账

- catalog 内嵌 `tools[].schemaSha256`：get_spare_part_stock=5bf1b8ad…、
  query_spare_part=81e80c7f… = §1 现算值 ✓（SpareToolContractV6Test 四方逐字断言）
- 冒烟端点 `GET /api/v1/tools/catalog` 返回 `catalogSha256`
  =25fb903a…6b8271 = §1 catalog 现算值 ✓（logs/boot-smoke.txt）
- Phase 1 锁版件 `v6-sha256-manifest.txt` 与 §1 无漂移 ✓

## 4. matrix 结构计数（现算）

`rows=6 / testCases=26`，用例键名 `id`（非 caseId，D48 v4 教训沿守）；
get_spare_part_stock 行 riskLevel=R2_READONLY_SCOPED、
forbiddenFields 含裸 `status` 族禁传词。
