# D47 整改轮门禁复验 G-1~G-8（v4 口径，2026-11-30）

> 原 `gates-G1-G8.md` 为 R01 历史记录（6 类 31 例），保留不改写。本文件为整改轮终版门禁面
> （11 类 57 例，run6 BUILD SUCCESS），是封板判据的当前权威。

| 门禁 | 判据（v4 升级点加粗） | 证据 | 判定 |
|---|---|---|---|
| G-1 鉴权分支真实执行 | requireDocumentVisible 调用次数==**ATTRIBUTED 文档数**（三态后 PUBLIC/UNKNOWN 不得计 call）；0 即熔断 | PF2 times(2)+PF3 never()+**PF6 fail-closed**+ATTR-B guard==1 | **PASS** |
| G-2 可追溯 | TR1–TR5 沿袭 + **TR6/TR7 sourceId 恒等可反解/幂等** | Trace 7/7 | **PASS** |
| G-3 空态四码互斥 | ES1–ES6 + **ATTR-A UNKNOWN→EMPTY 禁 OK 假面** | ES 6/6 + ATTR 5/5 | **PASS** |
| G-4 契约闭合 | **v4**：三处版本同步、allowedFields 镜像、**maxArgLength200≥域上限**、四方逐字、**权限声明含三态/前移/LEXICAL**、T-P11/T-P12 在位 | CT1–CT8 全绿 + contract-hashes.md v4 锁 | **PASS** |
| G-5 端到端一致 | traceId 三处逐字、21 列恒等、argsSha256 复算、remoteCalled=false | ET1–ET3（v4 台账列序不变） | **PASS** |
| G-6 空态词面隔离 | **mode=LEXICAL 日志行五计数**；零 Embedding 零网络 | PF5 + ES 桩零远程 + catalog REAL/LEXICAL 声明 | **PASS** |
| G-7 前移与名额（**新增**） | 谓词先于评分/截断；被拒文档不占 Top-K；**回填铁证 diff==被拒数**；参数过滤同受前移 | Prefilter 5/5（PF-05 合成语料：前移 3 vs 旧流程 2） | **PASS** |
| G-8 异常分类（**由"三态分证"升级**） | 仅 AUTH_FORBIDDEN 计越权；权限 DB 故障/非越权 RetrievalException **上抛 UPSTREAM_ERROR 禁伪装/禁一把吞** | ATTR-C/ATTR-D/ES2/ES3/ES4 | **PASS** |

## 附加门禁（本轮新增判据）

| ID | 判据 | 证据 | 判定 |
|---|---|---|---|
| FIX-A | 台账写失败禁静默：主链 OK 但 ERROR 日志必现 | AF1（不存在盘符+ListAppender） | **PASS** |
| FIX-B | 容器资源真回收：destroyMethod=shutdown 声明+幂等 | AF2/AF3 + 启动冒烟 Started 6.034s | **PASS** |
| LOOP | ChatClient 工具闭环：真框架执行/结果回传/台账联动/门禁前置 | TOOL-1~4 | **PASS** |
| FAKE | **假夹具清零**：denyingGuard 必须真实 RetrievalException 同型（R01 一把吞掩盖史，见 fix-summary §4-①） | 修夹具后 run3→run5 全绿 | **PASS** |
| BOOT | 接线冒烟：装配开关端点三门禁臂语义正确 | boot-smoke.log 三响应 | **PASS** |
| REAL | 真实模型工具环 | 阻碍实证（ChatModel 实现=0） | **NOT_RUN**（如实） |
| VEC | pgvector 向量路端到端 | 工具未接入，two_vector_store=8 行存在 | **NOT_RUN**（声明面已锁） |

## 与 R01/R02 门禁的差异说明

- R01 G-1 的 times(2) 语义在 v4 下含义变化：从前"每条 ATTRIBUTED 命中"收敛为"每 ATTRIBUTED 文档"（文档粒度 memo），PF2 断言随之精确化；
- R02 扫修成果全部沿袭（RD5 fail-fast、matrix 去重、注释一致性），且 run2 JSON 尾逗号事故再次验证 R02 教训条款的必要性（已固化 contract-hashes.md）；
- D46 继承 33 类连坐债务不在本模块回归面（沿袭既有裁决，见主仓 D47 测试目录=模块内 11 类口径）。
