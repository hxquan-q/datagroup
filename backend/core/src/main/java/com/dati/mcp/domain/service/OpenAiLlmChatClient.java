package com.dati.mcp.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Chat-completions client for any OpenAI-compatible endpoint (OpenAI, DeepSeek,
 * DashScope compatible mode, vLLM, etc.). Wire format: POST {baseUrl}/chat/completions.
 */
@Slf4j
@Component
public class OpenAiLlmChatClient implements LlmChatClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final HttpClient httpClient;

    public OpenAiLlmChatClient(@Value("${dati.llm.base-url:https://api.openai.com/v1}") String baseUrl,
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
    public ChatOutcome chat(List<Map<String, Object>> messages, List<ToolSpec> tools) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("model", model);
        payload.put("messages", messages);
        if (tools != null && !tools.isEmpty()) {
            payload.put("tools", tools.stream().map(spec -> Map.of(
                "type", "function",
                "function", Map.of(
                    "name", spec.name(),
                    "description", spec.description() == null ? "" : spec.description(),
                    "parameters", spec.parameters() == null ? Map.of("type", "object", "properties", Map.of()) : spec.parameters()
                )
            )).toList());
        }

        String body;
        try {
            body = MAPPER.writeValueAsString(payload);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to serialize LLM request", e);
        }

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + "/chat/completions"))
            .timeout(Duration.ofSeconds(60))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + apiKey)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();

        String responseBody;
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("LLM request failed with status {}: {}", response.statusCode(),
                    response.body() == null ? "" : response.body().substring(0, Math.min(300, response.body().length())));
                throw new DatiException(ErrorCode.MS_LLM_REQUEST_FAILED);
            }
            responseBody = response.body();
        } catch (IOException e) {
            throw new DatiException(ErrorCode.MS_LLM_REQUEST_FAILED);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DatiException(ErrorCode.MS_LLM_REQUEST_FAILED);
        }

        return parseOutcome(responseBody);
    }

    private ChatOutcome parseOutcome(String responseBody) {
        JsonNode root;
        try {
            root = MAPPER.readTree(responseBody);
        } catch (IOException e) {
            throw new DatiException(ErrorCode.MS_LLM_REQUEST_FAILED);
        }
        JsonNode message = root.path("choices").path(0).path("message");
        String content = message.path("content").isTextual() ? message.path("content").asText() : null;

        List<ToolCall> toolCalls = new ArrayList<>();
        for (JsonNode call : message.path("tool_calls")) {
            JsonNode fn = call.path("function");
            Map<String, Object> arguments = Map.of();
            String rawArgs = fn.path("arguments").asText("");
            if (!rawArgs.isBlank()) {
                try {
                    arguments = MAPPER.readValue(rawArgs, Map.class);
                } catch (IOException e) {
                    log.warn("LLM returned unparseable tool arguments for {}: {}", fn.path("name").asText(), rawArgs);
                }
            }
            toolCalls.add(new ToolCall(call.path("id").asText(""), fn.path("name").asText(""), arguments));
        }
        return new ChatOutcome(content, toolCalls);
    }
}
