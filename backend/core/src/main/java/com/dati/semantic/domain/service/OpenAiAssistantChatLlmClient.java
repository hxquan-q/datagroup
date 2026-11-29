package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import lombok.extern.slf4j.Slf4j;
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

    private final AssistantConfigService configService;
    private final HttpClient httpClient;
    private final java.util.concurrent.ScheduledExecutorService watchdog =
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "assistant-stream-watchdog");
            t.setDaemon(true);
            return t;
        });

    public OpenAiAssistantChatLlmClient(AssistantConfigService configService) {
        this.configService = configService;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    @Override
    public boolean configured() {
        return configService.resolve().usable();
    }

    @Override
    public ChatResult chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools) {
        AssistantConfigService.EffectiveConfig config = configService.resolve();
        String baseUrl = config.baseUrl().endsWith("/")
            ? config.baseUrl().substring(0, config.baseUrl().length() - 1) : config.baseUrl();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", config.model());
        payload.put("messages", messages);
        if (tools != null && !tools.isEmpty()) {
            payload.put("tools", tools);
        }

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + "/chat/completions"))
            .timeout(Duration.ofSeconds(configService.behavior().timeoutSeconds()))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + config.apiKey())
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

    @Override
    public ChatResult chatStream(List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                                 java.util.function.Consumer<String> onDelta) {
        AssistantConfigService.EffectiveConfig config = configService.resolve();
        String baseUrl = config.baseUrl().endsWith("/")
            ? config.baseUrl().substring(0, config.baseUrl().length() - 1) : config.baseUrl();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", config.model());
        payload.put("messages", messages);
        payload.put("stream", true);
        if (tools != null && !tools.isEmpty()) {
            payload.put("tools", tools);
        }

        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + "/chat/completions"))
            .timeout(Duration.ofSeconds(configService.behavior().timeoutSeconds()))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(payload)));
        if (config.apiKey() != null && !config.apiKey().isBlank()) {
            requestBuilder.header("Authorization", "Bearer " + config.apiKey());
        }

        StringBuilder content = new StringBuilder();
        Map<Integer, StringBuilder> toolIds = new LinkedHashMap<>();
        Map<Integer, StringBuilder> toolNames = new LinkedHashMap<>();
        Map<Integer, StringBuilder> toolArgs = new LinkedHashMap<>();
        try {
            HttpResponse<java.io.InputStream> response = httpClient.send(requestBuilder.build(),
                HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 200) {
                log.warn("Assistant streaming LLM failed with status {}", response.statusCode());
                throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
            }
            java.io.InputStream body = response.body();
            java.util.concurrent.ScheduledFuture<?> guard = watchdog.schedule(() -> {
                try {
                    body.close();
                } catch (java.io.IOException ignored) {
                    // best effort close on stall
                }
            }, configService.behavior().timeoutSeconds(), java.util.concurrent.TimeUnit.SECONDS);
            boolean[] completed = {false};
            try (java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(body, java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.startsWith("data:")) {
                        continue;
                    }
                    String data = line.substring(5).trim();
                    if ("[DONE]".equals(data)) {
                        completed[0] = true;
                        continue;
                    }
                    if (data.isEmpty()) {
                        continue;
                    }
                    JsonNode chunk = JsonUtils.parseJson(data);
                    JsonNode firstChoice = chunk.path("choices").path(0);
                    if (firstChoice.path("finish_reason").isTextual()) {
                        completed[0] = true;
                    }
                    JsonNode delta = firstChoice.path("delta");
                    if (delta.path("content").isTextual()) {
                        String token = delta.path("content").asText();
                        content.append(token);
                        onDelta.accept(token);
                    }
                    for (JsonNode call : delta.path("tool_calls")) {
                        int index = call.path("index").asInt(0);
                        if (call.path("id").isTextual() && !call.path("id").asText().isEmpty()) {
                            toolIds.computeIfAbsent(index, k -> new StringBuilder()).append(call.path("id").asText());
                        }
                        JsonNode fn = call.path("function");
                        if (fn.path("name").isTextual() && !fn.path("name").asText().isEmpty()) {
                            toolNames.computeIfAbsent(index, k -> new StringBuilder()).append(fn.path("name").asText());
                        }
                        if (fn.path("arguments").isTextual()) {
                            toolArgs.computeIfAbsent(index, k -> new StringBuilder()).append(fn.path("arguments").asText());
                        }
                    }
                }
            }
            guard.cancel(false);
            if (!completed[0]) {
                log.warn("Assistant streaming LLM ended without completion signal");
                throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
            }
        } catch (DatiException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Assistant streaming LLM request error: {}", e.getMessage());
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        }

        String text = content.length() == 0 ? null : content.toString();
        List<ToolCall> calls = new ArrayList<>();
        List<Map<String, Object>> rawCalls = new ArrayList<>();
        for (Map.Entry<Integer, StringBuilder> entry : toolNames.entrySet()) {
            int index = entry.getKey();
            String id = toolIds.getOrDefault(index, new StringBuilder()).toString();
            String name = entry.getValue().toString();
            String args = toolArgs.getOrDefault(index, new StringBuilder()).length() == 0
                ? "{}" : toolArgs.get(index).toString();
            calls.add(new ToolCall(id, name, args));
            Map<String, Object> rc = new LinkedHashMap<>();
            rc.put("id", id);
            rc.put("type", "function");
            Map<String, Object> fn = new LinkedHashMap<>();
            fn.put("name", name);
            fn.put("arguments", args);
            rc.put("function", fn);
            rawCalls.add(rc);
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("role", "assistant");
        raw.put("content", text == null ? "" : text);
        if (!rawCalls.isEmpty()) {
            raw.put("tool_calls", rawCalls);
        }
        return new ChatResult(text, calls, raw);
    }
}
