# D47-R01 知识工具观测面（§7.5）

## INFO 单行格式（KnowledgeManualSearchAdapter，run6 全 24 行实证）

```
tool=search_fault_manual hits={过滤后原始命中} dropped={越权丢弃} visible={最终返回}
    attributionSource={NONE|ATTRIBUTED|PUBLIC_UNATTRIBUTED|MIXED} q#{sha256(query)前8位}
```

- 完整行样例：`logs/adapter-info-lines-run6.txt`（run6 原始输出摘录，24 行）。
- 线程名 `[virtual-NN]`：执行经 ToolPortExecutor 虚拟线程轨（D46 R02 接线态旁证）。
- 纪律核验：`query 原文零出现`（PF5 断言 `assertFalse(line.contains("冷却液液位"))`）；
  `越权内容零出现`（LEAK-MARK 子串断言）。

## 观测行与门禁映射

| 观测形态 | 语义 | 关联门禁 |
|---|---|---|
| `hits=3 dropped=2 visible=1 MIXED` | 部分越权丢弃（D-05 部分可见） | G-1 |
| `hits=2 dropped=0 visible=2 PUBLIC_UNATTRIBUTED` | 公共语料显式放行（D10） | G-1/G-2 |
| `hits=0 ... NONE` | 空命中（EMPTY 链） | G-3 |

## 台账面（21 列）

`logs/ledger-d47-sample.jsonl`：status/permissionDecision/reasonCode/resultCount/
argsSha256/remoteCalled 等——列序恒等 matrix.auditFields（ET2 断言）。
catalogVersion 全行 **v3**（KP5：请求带旧版本将被拒，历史 v2 行属旧口径禁改写）。

## 未覆盖面（登记 D48）

- INFO 行不含 traceId（行内与台账关联靠时间戳+虚拟线程名）——若需精确串联，D48 候选：
  INFO 行追加 `t#{traceId前8}`（需 service 层 traceId 传入适配器，触碰端口签名，越界）。
- Micrometer/ToolCallingObservation 接入（jar 已含）仍 NOT_STARTED（matrix notImplemented 原文维持）。
