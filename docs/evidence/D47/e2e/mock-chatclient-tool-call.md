# D47 整改轮 e2e：ChatClient Mock Tool Calling 闭环证据（任务书 §9.2 第一层，PASS）

> 用例：`KnowledgeToolChatClientMockTest`（4 例）
> 结果：surefire 台账 `logs/surefire-r3/com.zl.d47.tool.KnowledgeToolChatClientMockTest.txt`——
> `Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.626 s`（run5；run6 终版复全绿）

## 1. 为什么必须是这个架构（Spring AI 1.1.8 事实基线）

任务书§9.2 要求"ChatClient + mock 模型完成 Tool Calling 闭环集成测试"。编码前用
`javap` 对本地仓库 spring-ai-client-chat / spring-ai-model **1.1.8** 实测：

1. **不存在** `AbstractChatModel`（旧版模板基类），**不存在** `ToolCallingAdvisor`
   （1.0+ 迁移后由 `ToolCallingManager` 承担）；
2. 工具执行循环的契约位置在 **ChatModel 实现方内部**：实现类检测
   `AssistantMessage.hasToolCalls()` 且 `ToolCallingChatOptions.isInternalToolExecutionEnabled(options)`
   时调用 `ToolCallingManager.executeToolCalls(prompt, response)` 携
   `conversationHistory()` 重入，直至收敛；
3. 推论：**纯 `Mockito.mock(ChatModel)` 结构性无循环**——run3 的 3 红即此根因
   （mock 只会按桩返回，不执行任何环路）。这不是测试写法偏好，而是 1.1.8 的架构事实。

因此"mock 模型"的正确落地 = **ScriptedChatModel**：模型响应序列脚本化（mock 语义：
不依赖真实模型服务），而工具解析、`ToolCallback.call(json)` 执行、
`ToolResponseMessage` 组装、循环收敛判断全部走 **真实框架组件
`DefaultToolCallingManager`**——环路是真框架代码，只有"模型想法"是脚本。

## 2. 闭环链路（TOOL-1 实测路径）

```
ChatClient.builder(scriptedModel)
  .defaultOptions(ToolCallingChatOptions.internalToolExecutionEnabled=true)
  .defaultToolCallbacks(FunctionToolCallback("search_fault_manual", fn))
        │
prompt().call().content()
        ▼
DefaultChatClient → model.call(Prompt#1)          ← observed[0]（含 system+user+工具声明）
        ▼ 脚本响应#1：AssistantMessage.toolCalls=[call search_fault_manual {"query":"冷却液液位"}]
真实 DefaultToolCallingManager.executeToolCalls(prompt, response)
        ▼ 解析回调 → fn(json) → service.invoke(ToolInvocationRequest)   ← 与 HTTP 同门禁+同台账
        ▼ G1 校验→G2 身份→G3 归因三态→检索(前移谓词)→审计落账 → items JSON 作为 responseData
model 携 Prompt#2 = conversationHistory()（含 ToolResponseMessage） ← observed[1]
        ▼ 脚本响应#2：纯文本终答（hasToolCalls=false）→ 循环收敛返回
```

## 3. 断言组（§9.2 要求的"模型选择工具→框架执行→结果回传→终答"逐项）

| 断言 | 实测语义 |
|---|---|
| `answer == 脚本终答` | 终答产出且非工具 JSON 泄漏 |
| `portCalls == 1` | 工具**真实执行恰 1 次**（KP9 计数判据，非返回值推断） |
| `observed.size() == 2` | 第二轮 Prompt 存在（循环真实收敛，非一次性挡板） |
| 第二轮含 `ToolResponseMessage` | 工具结果**真实回传模型上下文** |
| responseData 含 `DOC-MOCK-01` + `TOOL_OK` | 结果载荷非占位，链路数据贯通 |
| TOOL-2 台账 +1 行、actorUserId/traceId 正确 | 模型环路与 HTTP 环路共用主链审计（ThreadLocal 身份在同步链路不丢） |
| TOOL-3 未选工具→端口 0 次、台账 0 行 | 零执行副作用（§9.2 断言组） |
| TOOL-4 非法参数→G1 拒、ARGS_INVALID 回传模型、端口零执行 | **门禁先于端口（KP2）**在模型环路同样成立 |

## 4. 边界声明（禁 mock 充生产）

- 本层证明：**框架工具协议层**闭环成立（选择/执行/回传/审计/门禁五要素）。
- 本层不证明：模型"会不会"选工具、参数质量——那是 §9.3 真实模型层，本轮 NOT_RUN
  （见 `real-model-tool-call.md`）。
- ToolCallback 的 `inputSchema` 即 v4 schema 文件同源（SCHEMA_JSON 逐字对齐四字段），
  工具名 `search_fault_manual` 与 catalog v4 一致。
