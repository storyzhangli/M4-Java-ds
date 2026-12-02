# logs/smoke-boot-summary.md｜启动冒烟判定行（源：docs/temp_docs/D49/smoke-boot.log）

```
2026-12-02 17:00:44.291 INFO [main] com.zl.d49.D49SpringAiApplication
  - Started D49SpringAiApplication in 8.451 seconds (process running for 9.416)
2026-12-02 17:00:44.527 INFO [main] HikariPool-1 - Start completed.（ai_db 实连）
```

HTTP 面（ACCESS_LOG 摘录）：

```
GET  /api/v1/tools/catalog  → 200 (249ms)
  {"code":200,"data":{"catalogVersion":"v6","catalogSha256":"25fb903a…6b8271",
   "tools":[ … get_spare_part_stock(R2_READONLY_SCOPED, allowedFields=[partRef],
           schemaSha256=5bf1b8ad…) / query_spare_part(R1_READONLY_STATIC,
           allowedFields=[deviceModel,partKeyword,documentId],
           schemaSha256=81e80c7f…) … 共 6 条 ]}}
POST /api/v1/tools/invoke get_spare_part_stock {"partRef":"TBL-1#1"}（无 Authorization）
  → {"code":4001,"msg":"TOOL_DENIED_CONTEXT: 服务端可信身份缺失…"}
POST /api/v1/tools/invoke query_spare_part {"partKeyword":"轴承"}（无 Authorization）
  → 同上
```

台账：3 invoke → 3 行（21 列/targetRef=sha256/permissionDecision=DENY），
迁后文件 `docs/temp_docs/D49/smoke-tool-ledger.jsonl`。

未达成臂：三档探测 stage 日志 NOT RUN（auth 凭据表未建=本轮授权外，带身份请求
无法端到端建立；语义面由单测承接）。进程回收：Stop-Process java pid 24152/2376。
