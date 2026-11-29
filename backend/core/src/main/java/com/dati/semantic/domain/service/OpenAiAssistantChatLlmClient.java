package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI-compatible function-calling client: POST {baseUrl}/chat/completions with
 * a tools array, parsing tool_calls out of the assistant message.
 */
@Slf4j
@Component
public class OpenAiAssistantChatLlmClient implements AssistantChatLlmClient {

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final HttpClient httpClient;

    public OpenAiAssistantChatLlmClient(@Value("${dati.llm.base-url:https://api.openai.com/v1}") String baseUrl,
                                        @Value("${dati.llm.api-key:}") String apiKey,
                                        @Value("${dati.llm.model:gpt-4o-mini}") String model) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    @Override
    public boolean configured() {
        return apiKey != null && !apiKey.isBlank();
    }

    @Override
    public ChatResult chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("messages", messages);
        if (tools != null && !tools.isEmpty()) {
            payload.put("tools", tools);
        }

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + "/chat/completions"))
            .timeout(Duration.ofSeconds(120))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + apiKey)
            .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(payload)))
            .build();

        String body;
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("Assistant chat LLM failed with status {}: {}", response.statusCode(),
                    response.body() == null ? "" : response.body().substring(0, Math.min(300, response.body().length())));
                throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
            }
            body = response.body();
        } catch (DatiException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Assistant chat LLM request error: {}", e.getMessage());
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        }

        JsonNode root = JsonUtils.parseJson(body);
        JsonNode message = root.path("choices").path(0).path("message");
        String content = message.path("content").isTextual() ? message.path("content").asText() : null;
        List<ToolCall> calls = new ArrayList<>();
        for (JsonNode call : message.path("tool_calls")) {
            JsonNode fn = call.path("function");
            calls.add(new ToolCall(call.path("id").asText(""), fn.path("name").asText(""),
                fn.path("arguments").isTextual() ? fn.path("arguments").asText() : "{}"));
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("role", "assistant");
        raw.put("content", content == null ? "" : content);
        if (!calls.isEmpty()) {
            List<Map<String, Object>> rawCalls = new ArrayList<>();
            for (JsonNode call : message.path("tool_calls")) {
                Map<String, Object> rc = new LinkedHashMap<>();
                rc.put("id", call.path("id").asText(""));
                rc.put("type", "function");
                Map<String, Object> fn = new LinkedHashMap<>();
                fn.put("name", call.path("function").path("name").asText(""));
                fn.put("arguments", call.path("function").path("arguments").isTextual()
                    ? call.path("function").path("arguments").asText() : "{}");
                rc.put("function", fn);
                rawCalls.add(rc);
            }
            raw.put("tool_calls", rawCalls);
        }
        return new ChatResult(content, calls, raw);
    }
}
