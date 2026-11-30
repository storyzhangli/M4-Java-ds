# D47 整改轮 e2e：真实模型 Tool Calling——NOT_RUN（任务书 §9.3 有条件项，阻碍实证）

> 结论：**本轮未执行任何真实模型调用（0 次）**。非"没时间做"，而是存在已实证的
> 结构性阻碍；按 §16 禁令，如实登记 NOT_RUN，禁写 PASS、禁用 mock 结果冒充。

## 1. 阻碍证据链（本轮实测）

| # | 事实 | 证据 |
|---|---|---|
| 1 | 全仓 Spring AI `ChatModel` **接口实现 = 0 个** | 整改扫描 grep `implements ChatModel` 主码零命中；`DeepSeekAiChatService` implements 的是自研接口 `AiChatService`（`com.zl.d47.ai`），非 Spring AI ChatModel |
| 2 | 自研 `AiChatService` 零工具协议 | 类内无 tool_calls 解析、无 ToolCallback 执行、无 conversationHistory 回传逻辑；仅"发消息→拿文本" |
| 3 | 要跑真实模型环路，需先写 ChatModel 适配层 | 把 DEEPSEEK/DASHSCOPE 的 OpenAI 兼容接口封装为 `ChatModel.call(Prompt)`，且必须正确实现工具循环契约（见 mock-chatclient-tool-call.md §1）——这是一个**独立开发工作包**，不是配置开关 |
| 4 | API Key 在位 ≠ 能力在位 | 用户级 `DEEPSEEK_API_KEY`/`DASHSCOPE_API_KEY` 环境变量存在（扫描实测），但在缺步骤 3 的前提下无法产生任何工具环路 |

## 2. 若强行执行的后果（为什么不硬凑）

- 用 `RestClient` 直调补全 API 手工模拟"模型返回了 tool_calls JSON"→ 本质仍是人肉脚本，
  与 §9.2 第一层无差异，反而违反"mock 不得冒充生产"禁令；
- 用真实 key 换一次"模型自由发挥"→ 无 ToolCallback 桥接时工具**永远不会被执行**，
  得到的只是普通问答响应，对任务书验收目标零增益。

## 3. D48 放行路径（已登记进 matrix v3 notImplemented）

1. 实现 `DashScopeChatModel implements ChatModel`（复用 RagProperties 既有 key/base-url 配置，
   按 mock 文档 §1 循环契约 + 真实 `DefaultToolCallingManager`）；
2. 复用本仓既有**有条件真实调用纪律**（D42/D43 模式）：key 在位→执行；不在位→NOT_RUN；
3. 最小断言组：真实模型自主选中 `search_fault_manual` → 端口计数 +1 → 台账 +1 行 →
   终答含手册引用片段；重试预算与费用上限显式声明；
4. 顺带闭合 D46 继承遗留：端点身份接线后 HTTP 全链路（curl→TOOL_OK）同步补证
   （本轮启动冒烟 HTTP 面到 `TOOL_DENIED_CONTEXT` 为止，见 fix-summary §4）。

## 4. 与封板判据的符合性（§15 自查）

- §15-3 要求的是"**ChatClient 闭环集成测试（mock 模型）**"——已由第一层 4/4 满足；
- 真实模型为 §9.3 **有条件**项（key 可得才做），阻碍登记义务已履行；
- 本文件即 §14 交付目录 `e2e/real-model-tool-call.md` 的 NOT_RUN 说明件。
