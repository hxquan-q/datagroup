package com.dati.mcp.server.pojo;

import java.util.List;
import java.util.Map;

/** Final assistant reply plus the trace of every tool call executed while producing it. */
public record PlaygroundChatResponse(String reply, List<ToolCallTrace> toolCalls) {

    public record ToolCallTrace(String name, Map<String, Object> arguments, boolean success, String resultPreview) {
    }
}
