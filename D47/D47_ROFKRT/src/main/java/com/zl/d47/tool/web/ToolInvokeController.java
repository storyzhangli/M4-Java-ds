package com.zl.d47.tool.web;

import com.zl.d47.common.Result;
import com.zl.d47.tool.ToolExecutionResult;
import com.zl.d47.tool.ToolInvocationRequest;
import com.zl.d47.tool.ToolInvokeService;
import com.zl.d47.tool.ToolReasonCode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 工具调用唯一 HTTP 面（只读语义，POST 仅因请求体传参；无写路径，H3）。
 *
 * <p>响应纪律（KP4 同型）：所有拒绝恒 4001 + "机器码: 中文描述"（对齐 Result.fail 与
 * Rerank 断言范式），无资源存在性信息；items 拒绝态恒空（G-4 零数据出栈）。
 * 身份缺失=ThreadLocal 空→TOOL_DENIED_CONTEXT（access.enabled=false 部署下
 * 全部调用被拒，属 fail-closed 预期而非缺陷）。</p>
 */
@RestController
@RequestMapping("/api/v1/tools")
@ConditionalOnBean(ToolInvokeService.class)
public class ToolInvokeController {

    private final ToolInvokeService invokeService;

    public ToolInvokeController(ToolInvokeService invokeService) {
        this.invokeService = invokeService;
    }

    @PostMapping("/invoke")
    public Result<Map<String, Object>> invoke(@RequestBody ToolInvocationRequest request) {
        ToolExecutionResult result = invokeService.invoke(request);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("toolName", result.toolName());
        data.put("status", result.status().name());
        data.put("reasonCode", result.reasonCode().code());
        data.put("items", result.items());
        data.put("totalCount", result.totalCount());
        data.put("elapsedMillis", result.elapsedMillis());
        data.put("timeoutMillis", result.timeoutMillis());
        // D47/F23：响应体透传 traceId（D-08 三处一致成立的前提；骨架 controller 原缺该字段）
        data.put("traceId", result.auditEntry() == null ? null : result.auditEntry().traceId());
        if (result.status() == com.zl.d47.tool.ToolStatus.OK
                || result.status() == com.zl.d47.tool.ToolStatus.EMPTY) {
            return Result.success(data);
        }
        // 拒绝/异常态：机器码前缀 + 枚举中文描述，无细节（探针面最小化）
        return Result.fail(4001, result.reasonCode().code() + ": "
                + ToolReasonCode.valueOf(result.reasonCode().name()).description());
    }
}
