# D48 同型性证明（same-shape-proof）

KP3/KP4 要求：越权拒绝、对象不存在、合法缺席三态在调用方可观测的数据面上不可区分。

## 一、三态数据面对照表（CU-3 实测，run5 全绿锁定）

| 维度 | ① 跨主 DENIED（他人 namespace 合法 ref） | ② 本人 namespace 无候选 EMPTY | ③ 查询无匹配 EMPTY |
| --- | --- | --- | --- |
| status | DENIED | EMPTY | EMPTY |
| reasonCode | TOOL_DENIED_SCOPE | TOOL_EMPTY | TOOL_EMPTY |
| items | `[]` | `[]` | `[]` |
| totalCount | 0 | 0 | 0 |
| auditEntry.resultCount | 0 | 0 | 0 |
| HTTP 业务 msg（service 统一文案） | "无权访问该资源" | 缺席口径 | 缺席口径 |

**数据面三列 items/totalCount/resultCount 全等**——status/reasonCode 属审计/协议层区分，
不透出候选存在性信息（调用方无法反推"该 ref 是否存在于他人会话"）。

## 二、实现链对照（异常桥同型性）

| 段 | get_ticket_detail 跨主 | 既有 requireOwnedSession（F10 模板） |
| --- | --- | --- |
| 抛点 | adapter L132-141（ownerTag≠本人） | SessionDerivedEquipmentAdapter |
| 异常 | RetrievalException(PARAM_INVALID, "无权访问该资源", "AUTH_FORBIDDEN") | 同码同消息同型 |
| service 承接 | 异步段 L198-201 catch → mapAuthDeniedCode | 同一路径 |
| 映射 | default 分支 → TOOL_DENIED_SCOPE（H3：query_ticket 硬编码名单未扩） | DENIED_ROLE 仅 query_ticket |
| 台账 | 1 行 permissionDecision=DENY | 同 21 列 |

## 三、"不存在"的不可判定性论证

- ref 内容哈希 = sha256(actor|device|fault) 前 8 位：B 无法枚举 A 的 namespace 内有效值
  （需同时知道 A 的 userId 全值与设备/故障码组合），ownerTag=sha4 亦不可逆推身份。
- 跨主探测响应与合法缺席数据面全等 ⇒ 探测收益为零；唯一残留侧信道为 elapsedMillis
  （两者同为个位毫秒级，无统计区分度），登记为已知残余（低危，不建噪声地板——过度设计）。

## 四、R01 自查修复登记（D-15）

首版 detail 跨主抛**裸 IllegalArgumentException**——service 仅映射 RetrievalException，
裸 IAE 会落 TOOL_UPSTREAM_ERROR（错误码失真，且响应文案异型破坏同型性）。
交付前自查修复为 AUTH_FORBIDDEN 同型异常；CU-1/3 断言 reasonCode=DENIED_SCOPE 即该缺陷的
回归锁。**教训**：同型性不仅是设计口径，必须由"两态数据面全等"断言物化——本轮以 CU-3
三字段对照表为契约测试的一部分，防后续改动悄悄打破同型。
