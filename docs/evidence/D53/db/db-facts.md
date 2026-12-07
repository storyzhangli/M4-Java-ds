# D53 A10 真库事实清单（现场实测，非引用前代）

## 1. 连接与取证命令

```powershell
# PowerShell 7；口令仅由环境变量 MYSQL_PASSWORD 注入（实测已设，长度不回显），脚本与本文零口令字面
$cp = (Get-Content 'E:\AI\project\AI-Learning-two-lp\M4-Java-ds\docs\temp_docs\D53\d53-cp.txt' -Raw).Trim() -split ';' |
      Where-Object { $_ -match 'mysql-connector' } | Select-Object -First 1
& 'D:\SoftwareInstall\JDK\JDK21\bin\java.exe' -cp $cp `
  'E:\AI\project\AI-Learning-two-lp\M4-Java-ds\docs\temp_docs\D53\D53DbVer.java'   # 单文件源码直载（JDK 11+ 特性）
```

连接串取自 `D53/D53_TTLAFR/src/test/resources/application-tool.yml` L5-L8（唯一数据源取证口径）：
`jdbc:mysql://127.0.0.1:3306/ai_db`，用户 `root`，驱动类 `com.mysql.cj.jdbc.Driver`。

## 2. 实测结果（原样输出）

```
DB_PRODUCT=MySQL 9.7.0-commercial
DRIVER=mysql-connector-j-8.0.33 (Revision: 7d6b0800528b6b25c68b52dc10d6c1c8429c100c)
DB=9.7.0-commercial
COLUMNS=14
INDEX PRIMARY unique=true cols=id
INDEX uk_two_ticket_draft_id unique=true cols=draft_id
INDEX uk_two_ticket_draft_key unique=true cols=idempotency_key
INDEX idx_two_ticket_draft_actor unique=false cols=tenant_id,actor_user_id,fault_window_bucket
COLLATION=utf8mb4_0900_ai_ci
TWO_TICKET_DRAFT_ROWS=0        # A10 收尾清理后的实测量
```

## 3. 与本轮结论的关系

1. **两个 UNIQUE 并存**（`draft_id` 与 `idempotency_key`）。这决定了"超时后重投"的两种坏结局：
   重投若**换新键** → 直接多出一行脏草稿；重投若**用同键** → 撞 `uk_two_ticket_draft_key` 变成
   一次假故障。两条路都不是用户想要的"重试成功"，故 `isRetryable(DB_WRITE, *) ≡ false`。
2. **`idempotency_key` 值即 `draft_id`**（`CreateTicketDraftToolAdapter.java:102-103`
   `row.setDraftId(decision.draftId()); row.setIdempotencyKey(decision.draftId());`），
   所以 A10 的库面计数按 `WHERE idempotency_key='DR-…'` 查是**可寻址**的，不是猜的。
3. **`idx_two_ticket_draft_actor(tenant_id, actor_user_id, fault_window_bucket)`** 正是 D51 幂等三轴
   （身份 + 故障窗口桶）的库面投影；A10-3 的"同参重投复用同一 `draftId`"走的就是这条轴。
4. 容量口径：本轮**未建表、未 ALTER、未 DROP**（L1 硬熔断），夹具仅以 `fault_code LIKE 'D53-TTLAFR-%'`
   定向删除（A10-5 实测删 4 行），**零全表 DELETE**。

## 4. 记录账实测量（`docs/evidence/D53/fault/timeout-side-effect-db.jsonl`）

| 臂 | 结局 | attemptCount | 库面行数 | draftId 形态 |
|---|---|---|---|---|
| A10-0 裸端口探针（首跑） | `THROWN BindingException: Invalid bound statement (not found): TwoTicketDraftMapper.selectList` | — | — | 定位到"原生 MyBatis `Configuration` 不注入 MP BaseMapper CRUD"，遂改用 `MybatisConfiguration` + `MybatisSqlSessionFactoryBuilder` |
| A10-0 裸端口探针（改后） | `OK views=[DraftView[draftId=DR-9a4c4bf8…, status=PENDING_APPROVAL, reused=false, faultWindowBucket=499058]] rowCount=1` | — | 1 | 真件可写可查 |
| A10-1 写面基线 | `OK / TOOL_OK` | 1 | 1 | `DR-ec560ca5…` |
| A10-2 端口拖 4200 ms（配 max-attempts=3） | `TIMEOUT / TOOL_TIMEOUT` | **1** | **1** | `DR-bcc6bfea…` |
| A10-3 超时后同参恢复 | `OK / TOOL_OK`，`reused=true`，同键 | 1 | 1 | `DR-e7c3bdd…` |
| A10-5 夹具清理 | 定向删 4 行 | — | — | 仅 `D53-TTLAFR-%` 前缀 |

A10-2 与 A10-3 合起来就是本代主题的完整证据：**超时不抹掉已发生的写副作用**，
而写面不重投 + 幂等复用保证了**恢复动作不会把它变成第二行**。
