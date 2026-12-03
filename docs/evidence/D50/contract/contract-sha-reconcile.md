# D50 契约件 SHA 三方对账（R01）

三方＝**git HEAD blob 身份** ↔ **磁盘实测 sha256** ↔ **运行时 catalog/schema sha**。
禁止用"读文件再算"的单一口径自称对账：本件同时给出前代留痕值，验"零漂移"与"授权漂移"分别是哪一件。

## 1 tool-catalog.json

| 腿 | 值 | 取得方式 |
|---|---|---|
| 改前（HEAD blob，sha1） | `2b3843bfa464acc8dd17d1438ee6df774606d61f` | `git rev-parse HEAD:<path>` |
| 改前**重建验证** | `2b3843bf…`（同上，逐位相等） | 把磁盘件 `"D50/D50_TSAID"` 反写回 `"D50/D50_ROQOSPI"` 后 `git hash-object --no-filters` |
| 改后（磁盘 sha256） | `efc076951318ed2a9fc5d09f1cfc735e484f6d612d08c3c0878ce35e88e1d5ed` | `Get-FileHash` |
| 运行时（catalog 端点） | `efc076951318ed2a…88e1d5ed` | `GET /api/v1/tools/catalog → data.catalogSha256` |
| 前代留痕（D49） | `25fb903a…6b8271`（不同） | `docs/evidence/D49/cases/smoke-catalog-v6.md` |

**重建验证成立＝"差异只有 module 那一行"的密码学证明**：若除该 token 外还有任何字节差异，
反写后的对象不可能落回 HEAD 的 `2b3843bf`。`git diff --numstat` 同步给出 `1 1`（1 增 1 删），互为佐证。
与 D49 的 sha 不同属预期：两代契约件本就是两份文件（模块目录不同），且本代改了 `module` 行（A2 授权）。

## 2 六枚 schema（本轮禁改，须与 D49 留痕零漂移）

| 工具 | 磁盘字节 | sha256 前 16 | 运行时 schemaSha 前 16 | 磁盘↔运行时 | D49 留痕 | 零漂移 |
|---|---|---|---|---|---|---|
| get_device_status | 1764 | `d3f8a67b28da9c1a` | `d3f8a67b28da9c1a` | 等 | 未单列 | 是 |
| get_spare_part_stock | 1426 | `5bf1b8adc789b71c` | `5bf1b8adc789b71c` | 等 | `5bf1b8ad…` | **是** |
| get_ticket_detail | 1767 | `a02f8d8dfee5ef11` | `a02f8d8dfee5ef11` | 等 | 未单列 | 是 |
| query_spare_part | 1817 | `81e80c7f1f6208c1` | `81e80c7f1f6208c1` | 等 | `81e80c7f…` | **是** |
| query_ticket | 2070 | `15af176f41879df5` | `15af176f41879df5` | 等 | 未单列 | 是 |
| search_fault_manual | 2418 | `1c5b0e47ad646f5f` | `1c5b0e47ad646f5f` | 等 | 未单列 | 是 |

（运行时列取自 `GET /api/v1/tools/catalog` 实测输出，见 `logs/boot-smoke-R01.txt` 与本轮探测记录。）

## 3 permission-side-effect-matrix.json

`a212e017f342d92d…`｜23731 B｜matrixVersion **v5**｜rows 6｜testCases 26｜NI 12。
`git status` 无该文件 M 标记 → **本轮零改动**（与"扩码须同步 matrix"的 H1-2 前置条件对照：本轮未扩码，故不需动 matrix）。

## 4 结论

1. **catalogVersion 仍 v6**：本轮无扩枚举、无字段变更、无行为契约变化，故不 bump（H1-2 的②条件不适用）。
2. 本轮唯一契约文件改动＝`module` 1 行（A2 授权范围），且已用重建 hash 证明无夹带。
3. 六 schema 与 D49 留痕值在可比的两件上**逐位相同** → schema 面零漂移。
4. 台账列数 21 未变（`T-X3-1` 断言列名列序逐字 + 禁含预算键），预算三轴只进返回视图 `budget` 组件。
---
## 追加｜R02-b 勘误

本件 L18/L41 的「`module` 行（A2 授权）」应为 **A4**（任务书 §11 L429：A4＝`tool-catalog.json` 的 `module` 单行纠正）；
A2 实为「新增 §7.1 列出的 4 个 Java 件」。**授权事实与 hash 结论不受影响**——
`git diff --numstat` 的 `1 1` 与重建 hash 仍证明改动只有该一行、无夹带。
