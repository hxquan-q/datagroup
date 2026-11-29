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
import java.util.List;
import java.util.Map;

/**
 * Chat-completions client for any OpenAI-compatible endpoint (OpenAI, DeepSeek,
 * DashScope compatible mode, vLLM, etc.). Wire format: POST {baseUrl}/chat/completions.
 */
@Slf4j
@Component
public class OpenAiAssistantLlmClient implements AssistantLlmClient {

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final HttpClient httpClient;

    public OpenAiAssistantLlmClient(@Value("${dati.llm.base-url:https://api.openai.com/v1}") String baseUrl,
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
    public String complete(String systemPrompt, String userPrompt) {
        Map<String, Object> payload = Map.of(
            "model", model,
            "messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)),
            "response_format", Map.of("type", "json_object"));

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
                log.warn("LLM request failed with status {}: {}", response.statusCode(),
                    response.body() == null ? "" : response.body().substring(0, Math.min(300, response.body().length())));
                throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
            }
            body = response.body();
        } catch (java.io.IOException e) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        }

        JsonNode root = JsonUtils.parseJson(body);
        JsonNode content = root.path("choices").path(0).path("message").path("content");
        if (!content.isTextual() || content.asText().isBlank()) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        }
        return content.asText();
    }
}
