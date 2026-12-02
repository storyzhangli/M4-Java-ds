# same-shape-proof.md｜越权与不存在响应同型对照（G-3 交付）

**目的**：证明工具面不向无权限调用方泄露"资源是否存在"（OWASP API1 BOLA 侧信道）。

## 对照表（T-P22 同型断言臂，夹具=同租户他部门可见行 vs 完全不存在 partRef）

| 观察面 | DENIED（越权文档） | 不存在（EMPTY 面） | 同型? |
|---|---|---|---|
| HTTP 层（invoke 端点） | 200 + code 业务码 | 200 + code 业务码 | ✓（无状态码差异泄露） |
| result `items` | `[]` | `[]` | ✓ 字节级等值断言 |
| `totalCount` | 0 | 0 | ✓ |
| 三要素字段 | null/null/null | null/null/null | ✓ |
| `stockAvailability` | UNKNOWN | UNKNOWN | ✓ |
| status 字段 | TOOL_DENIED_SCOPE | TOOL_EMPTY | **✗ 故意保留差异** |
| 台账行 | decision=DENY/status=DENIED | ALLOW/EMPTY | ✗ 审计面必须可区分 |

## 设计裁决

- **数据面同型**（调用方可观测的 items/count/字段全等）→ 存在性不可探测。
- **状态码不同型**是有意为之：`ToolStatus` 是审计/运维语义面（台账留痕、监控），
  不在响应 items 结构内做存在性暗示；若把 DENIED 也伪装成 EMPTY，则违反
  **KP3 三态不可互洗**且台账失真——同型性限定在数据载荷层，此口径 D48 CU-3
  三字段全等表先例延续。
- **UNKNOWN 归因行**（三键缺失）：丢弃并单列 `unknown` 计数，不产出"存在但拒绝"
  也不产出"不存在"——fail-closed 第三形态（PermissionDenial case③）。

## 断言出处

`SparePermissionDenialTest` case②（三元组等值）+ case①③④⑤；
基座 `SpareTestKit` 对两臂使用同一夹具数据集，仅切换身份/归因，排除夹具差异干扰。
