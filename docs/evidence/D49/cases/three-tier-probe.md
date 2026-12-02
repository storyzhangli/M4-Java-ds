# three-tier-probe.md｜三档探测决策与真值表

探测入口=`TableOrDocSourcedSparePartAdapter`，构造注入
`TwoSparePartStockRepository`（表探测）+`TableRecordService/检索面`（文档锚）。

## 决策序（代码权威，非文档推测）

```
tableExists()?  ──true──▶ 档① 表数据源
   │false                ├─ 行命中 → 视图（qty 原值，含 0=OUT_OF_STOCK）
   ▼                     ├─ SPARE-UNKNOWN → TOOL_OK 单行 observedFrom=explicit_unknown
   文档锚可用?            └─ 行缺失 → List.of() → TOOL_EMPTY（禁落档②！表在场即"查过没有"）
   ├─true → 档② UNSUPPORTED（库存数据面未建立+文档引用 sectionRef=docId#chunkId）
   └─false→ 档③ UNSUPPORTED（双无源文案）
```

## 关键不变式

1. **表在场锁档①**：探测结果 memo 一次/实例（`tableExists()` 不在每调用重复打库）；
   行缺≠表缺——EMPTY 与 UNSUPPORTED 分界即需求②第一道锁。
2. **禁打成功**：档②③永不产出 IN_STOCK/OUT_OF_STOCK 与数字（NoFakeStock 6 例 +
   token 扫描零命中，G-1）。
3. **探测异常≠表不存在**：probeTable() 捕获 SQLException→保守按"不可用"走档②③，
   但 service 映射层保持 UNSUPPORTED 非 ERROR——与"连接失败上抛 ERROR"
   （查询期故障）分界明确（SourceFailure 7 例双臂）。
4. **D49 现网环境实况**：表存在（0900_ai_ci/15 列/结案 0 行）→ 生产语义=档①空库
   EMPTY 面；档②③为表缺失环境的降档路径，由单测 fake 环境覆盖。
5. byAnchor memo 仅缓存 guard 判定结果；resolve 逐行执行（防跨请求身份串用）。

## 探测证据

`logs/probe-d49-table-exists.txt`（结案重跑原件：exists=true/0 行/15 列全 collation
0900_ai_ci）+ `scan/db-table-probe.md`（Phase 0 首探+列级对账）。
