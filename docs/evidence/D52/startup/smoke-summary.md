== arm1 (AI_MODE=mock 默认态) ==
2026-12-05 21:21:02.849 [34mINFO [0;39m [main] [traceId=] [36mc.z.d.t.a.TicketApprovalConfiguration[0;39m - ticket_approval_ledger_path=E:\AI\project\AI-Learning-two-lp\M4-Java-ds\D52\D52_MAAA\docs\temp_docs\D52\approval-ledger.jsonl ttl_default=86400000ms
2026-12-05 21:21:04.735 [34mINFO [0;39m [main] [traceId=] [36mcom.zl.d52.D52SpringAiApplication[0;39m - Started D52SpringAiApplication in 11.96 seconds (process running for 12.977)
2026-12-05 21:21:07.039 [31mWARN [0;39m [http-nio-9090-exec-1] [traceId=75f3b0f346b744d3aa9095e633f78744] [36mc.z.d.t.a.TicketApprovalController[0;39m - ticket-approval AccessGuard 未装配（app.access.enabled=false）——审批通道 fail-closed 拒绝（M-A：不照搬前代开发放行语义）
ARM1_POST=200 {"code":4031,"msg":"该操作仅限经认证的管理员"} / ARM1_GET 同（见 smoke-arm1-result.txt）
== arm2 (AI_MODE=real 非法值 fail-closed) ==
Binding app.ai.mode="real" 拒绝：mode 仅支持 mock 或 deepseek → APPLICATION FAILED TO START, exit=1
== arm2b (AI_MODE=deepseek 无 DASHSCOPE_API_KEY) ==
AiConfigurationException: 百炼 API Key 为空：必须通过环境变量 DASHSCOPE_API_KEY 注入（fail-fast，禁止空密钥启动）@ TwoPgVectorConfiguration.validate:160, exit=1
== arm4 (app.tool.enabled=true 正常装配态) ==
2026-12-05 21:25:27.253 [34mINFO [0;39m [main] [traceId=] [36mc.z.d.t.config.ToolRegistrationGuard[0;39m - tool_registration_guard_ok catalog=v7 executors=7 annotatedDeclared=7 duplicates=0 maxCon
2026-12-05 21:25:27.332 [34mINFO [0;39m [main] [traceId=] [36mcom.zl.d52.D52SpringAiApplication[0;39m - Started D52SpringAiApplication in 12.587 seconds (process running for 13.651)
== arm5v3 (注入 approve_ticket_draft 负向必炸) ==
TOOL_CATALOG_REJECTED: 审批动词工具禁止进入目录: approve_ticket_draft（命中动词=approve；任务书 §4 路线丙：通道即身份）→ exit=1；src 交付件零改动（仅 target/classes 临时注入，备份还原 hash 一致）
== arm5v2 (附带发现：DB_WRITE 变体被既有白名单闸先拦) ==
TOOL_CATALOG_REJECTED: 写工具不在 Java 权威白名单: approve_ticket_draft → 多层防御任一层皆 fail-closed
