package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.util.stream.Stream;

@Slf4j
@Component
public class OpenAiAssistantModelAdapter implements AssistantModelAdapter {

    private final AssistantConfigService configService;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public OpenAiAssistantModelAdapter(AssistantConfigService configService) {
        this.configService = configService;
    }

    @Override
    public boolean configured() {
        return configService.resolve().usable();
    }

    @Override
    public JsonNode complete(Map<String, Object> payload, Duration timeout) {
        String body = send(payload, timeout, false, HttpResponse.BodyHandlers.ofString());
        return JsonUtils.parseJson(body);
    }

    @Override
    public void stream(Map<String, Object> payload, Duration timeout, Consumer<JsonNode> events) {
        try (Stream<String> body = send(payload, timeout, true, HttpResponse.BodyHandlers.ofLines())) {
            var lines = body.iterator();
            StringBuilder event = new StringBuilder();
            while (lines.hasNext()) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new CancellationException("Model request interrupted");
                }
                String line = lines.next();
                if (line.isEmpty() && !event.isEmpty()) {
                    if ("[DONE]".contentEquals(event)) return;
                    events.accept(JsonUtils.parseJson(event.toString()));
                    event.setLength(0);
                } else if (line.startsWith("data:")) {
                    if (!event.isEmpty()) event.append('\n');
                    String data = line.substring(5);
                    event.append(data.startsWith(" ") ? data.substring(1) : data);
                }
            }
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        } catch (java.io.UncheckedIOException e) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException("Model request interrupted");
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        }
    }

    private <T> T send(Map<String, Object> payload, Duration timeout, boolean stream,
                       HttpResponse.BodyHandler<T> handler) {
        Map<String, Object> body = new LinkedHashMap<>(payload);
        var config = configService.resolve();
        if (!config.usable()) throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        body.put("model", config.model());
        if (stream) body.put("stream", true);
        var completions = URI.create(config.baseUrl().replaceFirst("/+$", "") + "/chat/completions");
        HttpRequest request = HttpRequest.newBuilder(completions)
            .timeout(timeout)
            .header("Content-Type", "application/json")
            .header("Accept", stream ? "text/event-stream" : "application/json")
            .header("Authorization", "Bearer " + config.apiKey())
            .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(body)))
            .build();
        try {
            HttpResponse<T> response = http.send(request, handler);
            if (response.statusCode() != 200) {
                if (response.body() instanceof Stream<?> lines) lines.close();
                log.warn("Assistant model request failed with status {}", response.statusCode());
                throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
            }
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("Model request interrupted");
        } catch (IOException e) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        }
    }
}
