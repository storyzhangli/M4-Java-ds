# D53 A14 真 java 进程启动冒烟汇总（5 臂）

## 1. 取证口径

- 命令形态：`java -cp <target/classes>;<依赖 classpath> -Dfile.encoding=UTF-8 com.zl.d53.D53SpringAiApplication <覆盖参数>`。
  本模块 `pom.xml` **无** `spring-boot-maven-plugin`（实测 `mvn -o -f pom.xml -Dtest=none test` 之外无 boot 目标可用），
  故必须手工拼 classpath；依赖清单由 `mvn -o dependency:build-classpath -Dmdep.outputFile=docs/temp_docs/D53/d53-cp.txt -Dmdep.includeScope=runtime`
  现算（29429 B，共 200+ jar，未新增任何依赖）。
- 工作目录＝模块根 `D53/D53_TTLAFR`；进程 stdout/stderr 落 `logs/D53/smoke-<arm>.log` / `-err.txt`。
- 凭据：**全部继承宿主环境变量**（实测 `MYSQL_PASSWORD` 已设 6 位、`PG_VECTOR_PASSWORD` 已设 13 位），
  本代脚本 `docs/temp_docs/D53/d53-smoke.ps1` 内**零口令字面**（D52 的 `smoke-arm45.ps1` 写死了明文，本代不照抄该行）。
- 模型面：`$env:AI_MODE='mock'` → 零真实模型调用、零密钥依赖。
- 进程处置：正向臂在检出 `Started D53SpringAiApplication` 后 `Stop-Process` 自身 PID；
  未检出则按臂预算（170 s）超时收尾。全程未触碰非本脚本启动的 java 进程。

## 2. 五臂结果（全部取自 `smoke-arm*-result.txt` 实测值）

| 臂 | 命令行覆盖 | 启动 | 退出码 | 守卫日志 | 判定 |
|---|---|---|---|---|---|
| arm1-baseline | `--app.tool.enabled=true --server.port=9090` | 是 | -1（被本脚本停止） | `maxAttempts=1 writeAttemptsHardCap=1 execRecordPath=docs\temp_docs\D53\tool-exec-record.jsonl` | PASS |
| arm2-retry-on | `--app.tool.max-attempts=2 --app.tool.retry-initial-backoff-millis=0 --app.tool.exec-record-path=…smoke-arm2-exec-record.jsonl` | 是 | -1 | `maxAttempts=2 writeAttemptsHardCap=1`，落点随键改 | PASS |
| arm3-out-of-range | `--app.tool.max-attempts=9` | **否** | 1 | 无 | PASS（必炸且炸在配置校验） |
| arm4-inequality | `--app.tool.max-attempts=3`（默认 500 ms 退避） | **否** | 1 | 无 | PASS（炸在统一不等式） |
| arm5-tool-off | `--app.tool.enabled=false` | 是 | -1 | **无 `tool_registration_guard_ok` 行** | PASS（整链缺席） |

守卫行全文（arm1）：

```
tool_registration_guard_ok catalog=v7 executors=7 annotatedDeclared=7 duplicates=0
maxConcurrent=8 maxInvocations=16 windowMillis=60000 acquireWaitMillis=250 chainBudgetMillis=10000
maxAttempts=1 writeAttemptsHardCap=1 execRecordPath=docs\temp_docs\D53\tool-exec-record.jsonl
```

负向臂原样报错（未经改写）：

```
arm3: TOOL_CONFIG_INVALID: max-attempts 越界（实测=9，合法 1..3，默认 1）
arm4: TOOL_CONFIG_INVALID: 重试最坏耗时越出链预算（acquireWait=250 + 3×timeout=3000
      + Σbackoff=1500 = 10750 ms > chainBudget=10000 ms）。请降低 max-attempts / timeout，或提高 chain-budget-millis
```

arm4 的算术与 §5.1 的事前推导逐位相符（250+9000+1500=10750>10000）：**n=3 配默认退避在链预算 10000 ms 下不可行**，
真进程实测把这条从"纸面推导"升级为"运行时事实"。

## 3. 本臂顺带量出的三条结构事实（非本代改动造成，如实记录）

1. **`tool` profile 下整个 ApplicationContext 不可启动**。`application-tool.yml` L21-22 把
   `app.vectorstore.pgvector.enabled` 置 false，而 `KnowledgeDocumentLifecycleController`（L25 `@RestController`，
   无条件）构造参数 1 需要 `DocumentVectorIndexService`（L59 `@ConditionalOnProperty(...havingValue="true", matchIfMissing=true)`）。
   实测报错：`Parameter 1 of constructor in …KnowledgeDocumentLifecycleController required a bean of type
   '…DocumentVectorIndexService' that could not be found.`
   → 该 yml 首行自述"pgvector/two/hybrid/rerank 全 false 避 O-07（F17 继承缺陷组合）"，本次取证把该缺陷**具体化**为
   上述"无条件消费方 + 条件提供方"的组合，且它使**工具轨无法做整体容器冒烟**（单测轨不受影响，因不走 Spring 装配）。
2. **`app.vectorstore.pgvector.enabled` 只允许"缺键"这一种取值形态**。显式置 true 会连带装配
   `RerankValueExperimentRunner`（L38 条件 `havingValue="true"`，无 `matchIfMissing`），而它构造参数 9 需要
   `LocalLexicalReranker`——该 Bean 只在 `app.rerank.enabled=true`（主 yml L373 默认 `${RERANK_ENABLED:false}`）时由
   `RerankConfiguration` 产出。实测报错：`Parameter 9 of constructor in …RerankValueExperimentRunner required a bean
   of type '…LocalLexicalReranker' that could not be found.`
   → 结论：默认可启动窗口＝两个开关都**不显式置 true**；任何一处显式 true 都可能把启动打爆。属骨架既有耦合。
3. **surefire 的 `systemPropertyVariables` 优先级高于 `SpringApplicationBuilder#properties()`**。
   首轮容器臂用 `.properties(...)` 传 `spring.profiles.active=default` 无效（日志仍显示 `The following 1 profile is active: "tool"`），
   必须改用 `run("--k=v", …)` 命令行属性源才能压住。该死路已写入本代"踩坑"清单。

## 4. 未执行/不适用

- 端点级 HTTP 探测（D52 的 arm1 曾 POST/GET 草稿审批端点）：本代 §14-D09 甲案＝**零新端点**，
  且工具链 HTTP 面为前代在册件，本轮不重复取证，标 **NOT RUN（不在本轮授权面内）**。
- 真库连接由 arm1/arm2 的进程内装配承担（`spring.datasource` 指向 MySQL，实测无启动报错），
  但**进程内未发起业务写**；写面副作用取证由 §11-A10 的真库测试族单独完成
  （`docs/evidence/D53/fault/timeout-side-effect-db.jsonl`）。
---

## 追加节 · 缺陷扫描整改后真进程复验（4 臂，本轮现跑）

脚本 `docs/temp_docs/D53/d53-q-smoke.ps1`（沿用首轮 5 臂的同一套启动机制：`java -cp target/classes;<deps>`、
凭据全部继承宿主环境变量、脚本内零口令字面）。结果件 `q-smoke-*-result.txt`，汇总 `q-smoke-arms.json`，
日志 `logs/D53/q-smoke-*.log`。

| 臂 | 配置 | 期望 | 实测 | 判定 |
|---|---|---|---|---|
| R1-default-n1 | `app.tool.enabled=true`（其余默认） | 启动成功 | `Started D53SpringAiApplication`；guard 行含 `maxAttempts=1 writeAttemptsHardCap=1`；**逐工具门禁未触发** | **PASS** |
| R2-retry-n2 | `max-attempts=2` + 零初始退避 + 自定义 exec-record 路径 | 启动成功 | 启动成功；guard `maxAttempts=2`；`execRecordPath=docs/temp_docs/D53/q-smoke-R2-exec-record.jsonl` | **PASS** |
| R6-per-tool-only | `n=2, timeout-millis=1000, backoff=0/0, chain-budget=2500` | **拒绝启动**且必须报「逐工具」文案 | `TOOL_CONFIG_INVALID: 逐工具最坏链时越出链预算（chainBudget=2500 ms，越界工具=[…]）`，exit=1，`needleHit=True` | **PASS** |
| R4-global-ineq-n3 | `max-attempts=3`（其余默认） | 拒绝启动且报全局不等式文案 | `重试最坏耗时越出链预算（acquireWait=250 + 3×timeout=3000 + Σbackoff=1500 = 10750 ms > chainBudget=10000 ms）`，exit=1 | **PASS** |

### R6 是本轮最有信息量的一臂

R6 同时证明三件事：

1. **Q1 修复生效**：逐工具算式点名 **7 枚工具**（`create_ticket_draft` 按 `n=1` worst=3250；
   6 枚只读工具按 `n=2` worst=6250）——旧的全局不等式用 `app.tool.timeout-millis=1000` 算得 2250 ≤ 2500 会**放行**；
2. **写面硬顶被如实计入**：`n=1` 而非配置的 2，说明逐工具算式走的是 `DB_WRITE_ATTEMPTS_HARD_CAP`；
3. **门禁不误伤默认态**：R1（`n=1`）与 R2（`n=2` 合法组合）均正常启动，
   本代「零配置零差异」承诺未被新增校验破坏。

首轮 5 臂（A14）结论不变，本节为追加；两批结果件同目录并存，互不覆盖。