package com.dati.mcp.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.service.AssistantConfigService.EffectiveConfig;
import tools.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;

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
public class OpenAiLlmChatClient implements LlmChatClient {


    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public OpenAiLlmChatClient(String baseUrl, String apiKey, String model) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.apiKey = apiKey;
        this.model = model;
    }

    @Override
    public boolean configured() {
        return EffectiveConfig.usable(baseUrl, apiKey, model);
    }

    private HttpRequest request(String body, int timeoutSeconds) {
        var builder = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
            .timeout(Duration.ofSeconds(timeoutSeconds))
            .header("Content-Type", "application/json");
        if (apiKey != null && !apiKey.isBlank()) {
            builder.header("Authorization", "Bearer " + apiKey);
        }
        return builder.POST(HttpRequest.BodyPublishers.ofString(body)).build();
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

        HttpRequest request = request(body, 60);

        String responseBody;
        try {
            HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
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
        HttpRequest request = request(JsonUtils.toJson(payload), 120);
        StringBuilder content = new StringBuilder();
        Map<Integer, StringBuilder> toolArgBuilders = new HashMap<>();
        Map<Integer, String[]> toolMeta = new HashMap<>();
        try (java.io.InputStream in = openStream(request);
             java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8))) {
            String data;
            boolean completed = false;
            while (!completed && (data = nextEvent(reader)) != null) {
                if ("[DONE]".equals(data)) {
                    completed = true;
                    break;
                }
                JsonNode chunk;
                try {
                    chunk = JsonUtils.parseJson(data);
                } catch (RuntimeException e) {
                    throw new DatiException(ErrorCode.MS_LLM_REQUEST_FAILED);
                }
                if (chunk.hasNonNull("error")) {
                    throw new DatiException(ErrorCode.MS_LLM_REQUEST_FAILED);
                }
                JsonNode choice = chunk.path("choices").path(0);
                JsonNode finish = choice.path("finish_reason");
                completed = finish.isTextual() && !finish.asText().isBlank();
                JsonNode delta = choice.path("delta");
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
            if (!completed) {
                throw new DatiException(ErrorCode.MS_LLM_REQUEST_FAILED);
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

    private java.io.InputStream openStream(HttpRequest request) throws IOException, InterruptedException {
        var response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() != 200) {
            response.body().close();
            throw new DatiException(ErrorCode.MS_LLM_REQUEST_FAILED);
        }
        return response.body();
    }

    private String nextEvent(java.io.BufferedReader reader) throws IOException {
        var data = new StringBuilder();
        for (String line; (line = reader.readLine()) != null;) {
            if (line.isEmpty() && !data.isEmpty()) break;
            if (line.startsWith("event:") && "error".equals(line.substring(6).trim())) {
                throw new DatiException(ErrorCode.MS_LLM_REQUEST_FAILED);
            }
            if (line.startsWith("data:")) {
                if (!data.isEmpty()) data.append('\n');
                data.append(line.substring(5).stripLeading());
            }
        }
        return data.isEmpty() ? null : data.toString().strip();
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
