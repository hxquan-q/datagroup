package com.dati.mcp.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import tools.jackson.databind.JsonNode;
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

        String body = JsonUtils.toJson(payload);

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

    @Override
    public ChatOutcome chatStreaming(List<Map<String, Object>> messages, List<ToolSpec> tools,
                                     java.util.function.Consumer<String> onDelta) {
        return chatStreaming(messages, tools, onDelta, null);
    }

    @Override
    public ChatOutcome chatStreaming(List<Map<String, Object>> messages, List<ToolSpec> tools,
                                     java.util.function.Consumer<String> onDelta, String reasoningEffort) {
        return chatStreaming(messages, tools, onDelta, piece -> { }, reasoningEffort);
    }

    @Override
    public ChatOutcome chatStreaming(List<Map<String, Object>> messages, List<ToolSpec> tools,
                                     java.util.function.Consumer<String> onDelta,
                                     java.util.function.Consumer<String> onReasoning,
                                     String reasoningEffort) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("model", model);
        payload.put("messages", messages);
        payload.put("stream", true);
        if (reasoningEffort != null && !reasoningEffort.isBlank()) {
            payload.put("reasoning_effort", reasoningEffort);
        }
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
        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + "/chat/completions"))
            .timeout(Duration.ofSeconds(120))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + apiKey)
            .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(payload)))
            .build();
        StringBuilder content = new StringBuilder();
        Map<Integer, StringBuilder> toolArgBuilders = new HashMap<>();
        Map<Integer, String[]> toolMeta = new HashMap<>();
        try (java.io.InputStream in = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream()).body();
             java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) {
                    continue;
                }
                String data = line.substring(5).trim();
                if ("[DONE]".equals(data)) {
                    break;
                }
                JsonNode chunk;
                try {
                    chunk = JsonUtils.parseJson(data);
                } catch (RuntimeException e) {
                    continue;
                }
                JsonNode delta = chunk.path("choices").path(0).path("delta");
                JsonNode reasoning = delta.path("reasoning_content").isTextual()
                    ? delta.path("reasoning_content") : delta.path("reasoning");
                if (reasoning.isTextual() && !reasoning.asText().isEmpty()) {
                    onReasoning.accept(reasoning.asText());
                }
                if (delta.path("content").isTextual()) {
                    String piece = delta.path("content").asText();
                    content.append(piece);
                    onDelta.accept(piece);
                }
                for (JsonNode call : delta.path("tool_calls")) {
                    int idx = call.path("index").asInt(0);
                    JsonNode fn = call.path("function");
                    if (call.path("id").isTextual() && !call.path("id").asText().isEmpty()) {
                        toolMeta.put(idx, new String[]{call.path("id").asText(), fn.path("name").asText("")});
                    } else if (fn.path("name").isTextual() && !toolMeta.containsKey(idx)) {
                        toolMeta.put(idx, new String[]{"", fn.path("name").asText("")});
                    }
                    if (fn.path("arguments").isTextual()) {
                        toolArgBuilders.computeIfAbsent(idx, k -> new StringBuilder()).append(fn.path("arguments").asText());
                    }
                }
            }
        } catch (IOException e) {
            throw new DatiException(ErrorCode.MS_LLM_REQUEST_FAILED);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DatiException(ErrorCode.MS_LLM_REQUEST_FAILED);
        }
        List<ToolCall> toolCalls = new ArrayList<>();
        for (Map.Entry<Integer, StringBuilder> entry : toolArgBuilders.entrySet()) {
            String[] meta = toolMeta.getOrDefault(entry.getKey(), new String[]{"", ""});
            Map<String, Object> arguments = Map.of();
            String rawArgs = entry.getValue().toString();
            if (!rawArgs.isBlank()) {
                try {
                    arguments = JsonUtils.toMap(rawArgs);
                } catch (RuntimeException e) {
                    log.warn("LLM returned unparseable tool arguments for {}: {}", meta[1], rawArgs);
                }
            }
            toolCalls.add(new ToolCall(meta[0], meta[1], arguments));
        }
        String text = content.length() > 0 ? content.toString() : null;
        return new ChatOutcome(text, toolCalls);
    }

    private ChatOutcome parseOutcome(String responseBody) {
        JsonNode root;
        try {
            root = JsonUtils.parseJson(responseBody);
        } catch (RuntimeException e) {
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
                    arguments = JsonUtils.toMap(rawArgs);
                } catch (RuntimeException e) {
                    log.warn("LLM returned unparseable tool arguments for {}: {}", fn.path("name").asText(), rawArgs);
                }
            }
            toolCalls.add(new ToolCall(call.path("id").asText(""), fn.path("name").asText(""), arguments));
        }
        return new ChatOutcome(content, toolCalls);
    }
}
