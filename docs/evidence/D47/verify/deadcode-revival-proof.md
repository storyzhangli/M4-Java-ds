# D47-R01 死分支复活证明（G-1 决定性门禁）

锚：HEAD `79efe1f`（修复前基线）→ 工作区终态（未 commit）。本文件闭合 F03：catalog
`permissionRule` 声称的"逐命中 requireDocumentVisible"自 D45 起运行期从未执行的问题。

## 1. 修复前（79efe1f，`adapter-before-79efe1f.java.txt` 全文留证）

```java
// L58-60（唯一调用点，被恒假门控）
if (guard != null && hasAttribution(chunk)) {
    guard.requireDocumentVisible(attributionTenant(chunk), null, null);
}
// L87-89
private static boolean hasAttribution(KnowledgeChunk chunk) {
    return chunk != null && false;          // ← 恒 false
}
// L92-94
private static String attributionTenant(KnowledgeChunk chunk) {
    return null;                            // ← 恒 null（即使进入分支也是 null,null,null）
}
```

- 静态证真：`hasAttribution` 恒 false ⇒ L60 调用不可达 ⇒ **修复前运行期调用次数恒 0**。
- 该文件全仓仅此一处 `requireDocumentVisible` 调用点（grep 实证，见留证文件），故不存在
  其他路径补偿。D45/D46 两轮测试从未断言调用次数——"结果码全对的假绿"链（KP9 教训本源）。

## 2. 修复后（本轮，三重证据）

### 2.1 单测断言调用次数（KnowledgeToolPermissionFilterTest，7/7 绿）

| 用例 | 场景 | 断言 | run6 实测 |
|---|---|---|---|
| PF2 | 2 带归因命中（T-X 租户文档） | `verify(guard, times(2)).requireDocumentVisible(eq("T-X"),eq("D-X"),any())` | PASS |
| PF3 | 全公共语料 | `verify(guard, never())`（不多调） | PASS |
| PF1 | 部分越权 | 越权 2 条不入结果、公共 1 条保留 | PASS |
| PF6 | guard 缺席 | 带归因命中 fail-closed 丢弃 | PASS |

G-1 硬判据"调用次数==带归因命中数"由 PF2+PF3 双向闭合（=2 且仅归因命中计数）。

### 2.2 运行日志实证（`logs/adapter-info-lines-run6.txt`，24 行 INFO）

```
tool=search_fault_manual hits=3 dropped=2 visible=1 attributionSource=MIXED   ← 越权真实丢弃
tool=search_fault_manual hits=2 dropped=0 visible=2 attributionSource=PUBLIC_UNATTRIBUTED
tool=search_fault_manual hits=0 dropped=0 visible=0 attributionSource=NONE
```

线程名 `[virtual-NN]` 同时证明执行走 ToolPortExecutor 虚拟线程轨（D46 R02 接线态）。

### 2.3 台账实证（`logs/ledger-d47-sample.jsonl`）

21 列全字段行，`catalogVersion=v3`、`remoteCalled=false`、`permissionDecision=ALLOW`——
判定链：guard.require（service G3）→ 命中级 requireDocumentVisible（本轮复活）→ 台账落账。

## 3. 修复前后对照结论

| 维度 | 修复前 | 修复后 |
|---|---|---|
| requireDocumentVisible 运行期调用 | 恒 0（不可达） | ==带归因命中数（times(2) 断言） |
| 归因数据来源 | 硬编码 null | DocumentAttributionPort→knowledge_document 三列（零 DDL） |
| 越权命中 | 恒放行（假过滤） | 丢弃该命中，dropped 计数入日志 |
| 契约声明 | 与实现脱节（假绿面） | v3 可核验表述+矩阵 T-P05 含次数判据 |

**G-1：PASS。**
