package com.dati.semantic.domain.service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Function-calling chat client abstraction. Implementations talk to an
 * OpenAI-compatible endpoint; callers stay wire-format agnostic.
 */
public interface AssistantChatLlmClient {

    /**
     * Runs one chat completion round. Returns either assistant content or the
     * tool calls the model requested (or both, depending on the provider).
     */
    ChatResult chat(AssistantConfigService.ChatModel model, List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                    Duration timeout, Consumer<String> deltas, Consumer<String> reasoning);

    record ToolCall(String id, String name, String argumentsJson) {
    }

    record ChatResult(String content, List<ToolCall> toolCalls, Map<String, Object> rawAssistantMessage) {
    }
}
