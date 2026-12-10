package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.semantic.domain.model.AssistantMode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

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

    private final AssistantModelAdapter model;
    private final AssistantConfigService config;

    public OpenAiAssistantLlmClient(AssistantModelAdapter model, AssistantConfigService config) {
        this.model = model;
        this.config = config;
    }

    @Override
    public boolean configured() {
        return model.configured();
    }

    @Override
    public String complete(String systemPrompt, String userPrompt) {
        Map<String, Object> payload = Map.of(
            "messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)),
            "response_format", Map.of("type", "json_object"));

        JsonNode root = model.complete(payload, Duration.ofSeconds(config.behavior(AssistantMode.chat).timeoutSeconds()));
        JsonNode content = root.path("choices").path(0).path("message").path("content");
        if (!content.isTextual() || content.asText().isBlank()) {
            log.warn("Assistant model returned no text content");
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        }
        return content.asText();
    }
}
