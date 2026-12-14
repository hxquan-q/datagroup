package com.dati.mcp.server.converter;

import com.dati.common.JsonUtils;
import com.dati.mcp.domain.service.ToolExecuteException;
import com.dati.mcp.server.pojo.ToolTestData;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts ToolTestData (XIAOAI internal result) into MCP {@link McpSchema.CallToolResult}.
 * Protocol errors are JSON-RPC errors (handled by McpProtocolHandler);
 * tool execution errors become isError=true results so LLMs can self-correct.
 */
@Component
public class ToolResultConverter {

    public McpSchema.CallToolResult toResult(ToolTestData data) {
        return toResult(data, Map.of());
    }

    public McpSchema.CallToolResult toResult(ToolTestData data, Map<String, Object> meta) {
        String json = JsonUtils.toJson(data);
        return McpSchema.CallToolResult.builder(List.of(McpSchema.TextContent.builder(json).build()))
            .structuredContent(JsonUtils.toMap(json))
            .meta(meta.isEmpty() ? null : meta)
            .isError(false)
            .build();
    }

    public McpSchema.CallToolResult toError(ToolExecuteException e) {
        return toError(e, Map.of());
    }

    public McpSchema.CallToolResult toError(ToolExecuteException e, Map<String, Object> published) {
        var meta = new HashMap<>(published);
        meta.put("datagroup/errorCode", e.getToolError().name());
        return McpSchema.CallToolResult.builder(List.of(McpSchema.TextContent.builder(e.getMessage()).build()))
            .meta(meta)
            .isError(true)
            .build();
    }
}
