# D47-R01 可追溯性对照表（G-2）

夹具：`equipment-fault-corpus.json` 真实语料（3 篇 8 片段）+ 测试内构造片段。
测试类：`KnowledgeToolTraceabilityTest`（5/5 绿，surefire run6）。

| 用例 | 输入 | 期望 | 实测 |
|---|---|---|---|
| TR1 | query=过热（DOC-CNC-COOLING-001-C01 + DOC-SERVO-TROUBLE-002-C02） | documentId/chunkId/title/section/page 与语料逐字段一致 | PASS（page=12 整数透传） |
| TR2 | 同上 | excerpt == `CitationText.excerpt(原文,200)`，短片段原样 | PASS |
| TR3 | c2 无 version/page/url 夹具 | 缺失字段 null 原样，禁补造 v1/0/空串 | PASS |
| TR4 | 2 命中 | relevance=1,2 严格递增（名次语义，非伪分数） | PASS |
| TR5 | topK=1 | 只出首条且 relevance=1 | PASS |

## sha256 对照（台账面，ET3）

- 台账行样例：`docs/evidence/D47/logs/ledger-d47-sample.jsonl`
  `argsSha256=a50fc4c2...b58c68`（64hex，同参确定性复算、异参异哈希，ET3 断言）。
- 适配器 INFO 行：query 只落 sha 前 8 位（`q#46b675eb`），原文零出现（PF5 断言）。

## version/url 缺失语义（F07 复核）

`KnowledgeCorpus` 8 参构造导致 documentVersion/score/pageNumbers/paragraphIndex 恒 null
（词面轨语料 JSON 无这些键）——本轮裁决：**如实透传 null**，禁在适配器层补造默认值；
下游引用格式化为"版本未知"由展示层负责（D48 N 项：语料 schema 增 version 字段需授权）。
