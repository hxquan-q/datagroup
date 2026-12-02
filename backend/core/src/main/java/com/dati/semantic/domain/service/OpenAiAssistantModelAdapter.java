package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

@Slf4j
@Component
public class OpenAiAssistantModelAdapter implements AssistantModelAdapter {

    private static final JsonMapper RESPONSE_JSON = JsonMapper.builder().build();
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

    private final AssistantConfigService configService;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    private final ScheduledThreadPoolExecutor streamTimer = new ScheduledThreadPoolExecutor(1, Thread.ofVirtual().factory());

    public OpenAiAssistantModelAdapter(AssistantConfigService configService) {
        this.configService = configService;
        streamTimer.setRemoveOnCancelPolicy(true);
    }

    @PreDestroy
    void shutdown() {
        streamTimer.shutdownNow();
    }

    @Override
    public boolean configured() {
        return configService.resolve().usable();
    }

    @Override
    public JsonNode complete(Map<String, Object> payload, Duration timeout) {
        String body = send(configService.resolve(), payload, timeout, false, HttpResponse.BodyHandlers.ofString());
        return parseResponse(body);
    }

    @Override
    public void stream(AssistantConfigService.ChatModel model, Map<String, Object> payload,
                       Duration timeout, Consumer<JsonNode> events) {
        Map<String, Object> streamPayload = new LinkedHashMap<>(payload);
        if (model.reasoningEffort() != null) {
            streamPayload.put("reasoning_effort", model.reasoningEffort().name());
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        try (InputStream body = send(model.config(), streamPayload, timeout, true, HttpResponse.BodyHandlers.ofInputStream())) {
            // The HTTP request timeout covers headers; close the body to wake a read that is waiting for data.
            var stopReading = streamTimer.schedule(() -> closeExpiredBody(body),
                Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            try {
                var reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
                StringBuilder event = new StringBuilder();
                for (String line; (line = reader.readLine()) != null;) {
                    checkStreamDeadline(deadline, timeout);
                    if (line.isEmpty() && !event.isEmpty()) {
                        if ("[DONE]".contentEquals(event)) return;
                        events.accept(parseResponse(event.toString()));
                        event.setLength(0);
                    } else if (line.startsWith("data:")) {
                        if (!event.isEmpty()) event.append('\n');
                        String data = line.substring(5);
                        event.append(data.startsWith(" ") ? data.substring(1) : data);
                    }
                }
                checkStreamDeadline(deadline, timeout);
                log.warn("Assistant model stream ended without [DONE]");
                throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
            } finally {
                stopReading.cancel(false);
            }
        } catch (IOException e) {
            checkStreamDeadline(deadline, timeout);
            log.warn("Assistant model stream read failed: {}", e.getClass().getSimpleName());
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        }
    }

    private static void checkStreamDeadline(long deadline, Duration timeout) {
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("Model request interrupted");
        }
        if (System.nanoTime() - deadline >= 0) {
            log.warn("Assistant model stream did not finish within {} ms", timeout.toMillis());
            throw new StreamTimeout();
        }
    }

    private static void closeExpiredBody(InputStream body) {
        try {
            body.close();
        } catch (IOException e) {
            log.warn("Assistant model stream close failed: {}", e.getClass().getSimpleName());
        }
    }

    private static JsonNode parseResponse(String body) {
        try {
            return RESPONSE_JSON.readTree(body);
        } catch (JacksonException e) {
            log.warn("Assistant model returned invalid JSON: {}", e.getClass().getSimpleName());
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        }
    }

    private <T> T send(AssistantConfigService.EffectiveConfig config, Map<String, Object> payload,
                       Duration timeout, boolean stream, HttpResponse.BodyHandler<T> handler) {
        Map<String, Object> body = new LinkedHashMap<>(payload);
        if (!config.usable()) {
            log.warn("Assistant model request skipped: no usable model configuration");
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        }
        body.put("model", config.model());
        if (stream) body.put("stream", true);
        try {
            var completions = URI.create(config.baseUrl().replaceFirst("/+$", "") + "/chat/completions");
            var request = HttpRequest.newBuilder(completions)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", stream ? "text/event-stream" : "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(body)));
            if (config.apiKey() != null && !config.apiKey().isBlank()) {
                request.header("Authorization", "Bearer " + config.apiKey());
            }
            HttpResponse<T> response = http.send(request.build(), handler);
            if (response.statusCode() != 200) {
                log.warn("Assistant model request failed with status {}", response.statusCode());
                if (response.body() instanceof InputStream bodyStream) bodyStream.close();
                throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
            }
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("Model request interrupted");
        } catch (HttpTimeoutException e) {
            log.warn("Assistant model request timed out: {}", e.getClass().getSimpleName());
            if (stream && (!(e instanceof HttpConnectTimeoutException) || timeout.compareTo(CONNECT_TIMEOUT) <= 0)) {
                throw new StreamTimeout();
            }
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        } catch (IllegalArgumentException e) {
            log.warn("Assistant model request failed: invalid URL or request header");
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        } catch (IOException e) {
            log.warn("Assistant model request failed: {}", e.getClass().getSimpleName());
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        }
    }
}
