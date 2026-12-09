package com.dati.mcp.domain.service;

import com.dati.semantic.domain.model.AssistantReasoningEffort;
import com.dati.semantic.domain.service.AssistantConfigService;
import org.springframework.stereotype.Component;

/** Builds the playground client and reasoning setting from a single model selection. */
@Component
public class PlaygroundLlmClientFactory {
    public record Selection(LlmChatClient client, AssistantReasoningEffort effort) {}

    private final AssistantConfigService configService;

    public PlaygroundLlmClientFactory(AssistantConfigService configService) {
        this.configService = configService;
    }

    public Selection create(String modelId, String reasoningEffort) {
        var requested = reasoningEffort == null || reasoningEffort.isBlank() ? null : AssistantReasoningEffort.valueOf(reasoningEffort);
        var selection = configService.resolveChat(modelId == null || modelId.isBlank() ? null : modelId, requested);
        var config = selection.config();
        var client = new OpenAiLlmChatClient(config.baseUrl(), config.apiKey(), config.model());
        return new Selection(client, selection.reasoningEffort());
    }
}
