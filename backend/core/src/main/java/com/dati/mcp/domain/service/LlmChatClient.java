package com.dati.mcp.domain.service;

import java.util.List;
import java.util.Map;

/**
 * OpenAI-compatible chat-completions client used by the MCP playground.
 * Implementations hide the provider wire format behind these small records.
 */
public interface LlmChatClient {

    /** One tool exposed to the model: name, description and a JSON-Schema parameters object. */
    record ToolSpec(String name, String description, Map<String, Object> parameters) {
    }

    /** One tool call requested by the model; arguments are already parsed into a map. */
    record ToolCall(String id, String name, Map<String, Object> arguments) {
    }

    /** One completion round: either final content, tool calls to execute, or both. */
    record ChatOutcome(String content, List<ToolCall> toolCalls) {
    }

    /** Whether an API key is configured; the playground stays closed otherwise. */
    boolean configured();

    /** Runs one completion round. Messages use the provider wire format built by the caller. */
    ChatOutcome chat(List<Map<String, Object>> messages, List<ToolSpec> tools);

    /** Streaming variant: emits content deltas as they arrive. Default falls back to non-streaming. */
    default ChatOutcome chatStreaming(List<Map<String, Object>> messages, List<ToolSpec> tools,
                                      java.util.function.Consumer<String> onDelta) {
        return chat(messages, tools);
    }

    /** Streaming variant with an explicit reasoning-effort hint for models that support it. */
    default ChatOutcome chatStreaming(List<Map<String, Object>> messages, List<ToolSpec> tools,
                                      java.util.function.Consumer<String> onDelta, String reasoningEffort) {
        return chatStreaming(messages, tools, onDelta);
    }

    /** Streaming variant that also emits reasoning/thinking deltas for models that produce them. */
    default ChatOutcome chatStreaming(List<Map<String, Object>> messages, List<ToolSpec> tools,
                                      java.util.function.Consumer<String> onDelta,
                                      java.util.function.Consumer<String> onReasoning,
                                      String reasoningEffort) {
        return chatStreaming(messages, tools, onDelta, reasoningEffort);
    }
}
