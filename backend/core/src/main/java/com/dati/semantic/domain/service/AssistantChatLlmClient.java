package com.dati.semantic.domain.service;

import java.util.List;
import java.util.Map;

/**
 * Function-calling chat client abstraction. Implementations talk to an
 * OpenAI-compatible endpoint; callers stay wire-format agnostic.
 */
public interface AssistantChatLlmClient {

    boolean configured();

    /**
     * Runs one chat completion round. Returns either assistant content or the
     * tool calls the model requested (or both, depending on the provider).
     */
    ChatResult chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools);

    record ToolCall(String id, String name, String argumentsJson) {
    }

    record ChatResult(String content, List<ToolCall> toolCalls, Map<String, Object> rawAssistantMessage) {
    }

    /**
     * Streaming variant: content tokens are forwarded to onDelta as they arrive.
     * The default falls back to a single non-streaming round.
     */
    default ChatResult chatStream(List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                                  java.util.function.Consumer<String> onDelta) {
        ChatResult result = chat(messages, tools);
        if (result.content() != null && !result.content().isEmpty()) {
            onDelta.accept(result.content());
        }
        return result;
    }
}
