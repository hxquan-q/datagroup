package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

@Slf4j
@Component
public class OpenAiAssistantChatLlmClient implements AssistantChatLlmClient {

    private final AssistantModelAdapter model;

    public OpenAiAssistantChatLlmClient(AssistantModelAdapter model) {
        this.model = model;
    }

    @Override
    public ChatResult chat(AssistantConfigService.ChatModel selectedModel,
                           List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                           Duration timeout, Consumer<String> deltas, Consumer<String> reasoning) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("messages", messages);
        if (!tools.isEmpty()) payload.put("tools", tools);

        StringBuilder text = new StringBuilder();
        Map<Integer, PendingCall> calls = new TreeMap<>();
        model.stream(selectedModel, payload, timeout, event -> {
            if (event.has("error")) {
                log.warn("Assistant model stream returned an error event");
                throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
            }
            JsonNode delta = event.path("choices").path(0).path("delta");
            String thought = delta.path("reasoning_content").asText("");
            if (thought.isEmpty()) {
                thought = delta.path("reasoning").asText("");
            }
            if (!thought.isEmpty()) {
                reasoning.accept(thought);
            }
            if (delta.path("content").isTextual()) {
                String content = delta.path("content").asText();
                text.append(content);
                if (!content.isEmpty()) deltas.accept(content);
            }
            for (JsonNode tool : delta.path("tool_calls")) {
                calls.computeIfAbsent(tool.path("index").asInt(), ignored -> new PendingCall()).append(tool);
            }
        });

        List<ToolCall> finished = calls.values().stream().map(PendingCall::finish).toList();
        var raw = new LinkedHashMap<String, Object>();
        raw.put("role", "assistant");
        raw.put("content", text.toString());
        if (!finished.isEmpty()) {
            raw.put("tool_calls", finished.stream().map(call -> Map.of(
                "id", call.id(), "type", "function",
                "function", Map.of("name", call.name(), "arguments", call.argumentsJson()))).toList());
        }
        return new ChatResult(text.toString(), finished, raw);
    }

    private static final class PendingCall {
        private String id = "";
        private String name = "";
        private final StringBuilder arguments = new StringBuilder();

        void append(JsonNode fragment) {
            String nextId = fragment.path("id").asText("");
            if (!nextId.isEmpty()) {
                id = nextId;
            }
            JsonNode fn = fragment.path("function");
            String nextName = fn.path("name").asText("");
            if (!nextName.isEmpty()) {
                name = nextName;
            }
            if (fn.path("arguments").isTextual()) {
                arguments.append(fn.path("arguments").asText());
            }
        }

        ToolCall finish() {
            if (id.isEmpty() || name.isEmpty()) {
                log.warn("Assistant model returned an incomplete tool call: missingId={}, missingName={}",
                    id.isEmpty(), name.isEmpty());
                throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
            }
            return new ToolCall(id, name, arguments.isEmpty() ? "{}" : arguments.toString());
        }
    }
}
