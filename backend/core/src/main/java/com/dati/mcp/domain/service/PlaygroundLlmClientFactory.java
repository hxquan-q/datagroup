package com.dati.mcp.domain.service;

import com.dati.semantic.domain.service.AssistantConfigService;
import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.po.AssistantModelPO;
import com.dati.semantic.repository.po.AssistantProviderPO;
import com.dati.base.EncryptionUtils;
import org.springframework.stereotype.Component;

/**
 * Resolves the effective LLM endpoint for playground chats: an explicitly picked
 * assistant model, the configured default model, or the environment fallback.
 */
@Component
public class PlaygroundLlmClientFactory {

    private final AssistantConfigService configService;
    private final AssistantModelDAO modelDAO;
    private final AssistantProviderDAO providerDAO;
    private final OpenAiLlmChatClient envClient;

    public PlaygroundLlmClientFactory(AssistantConfigService configService,
                                      AssistantModelDAO modelDAO,
                                      AssistantProviderDAO providerDAO,
                                      OpenAiLlmChatClient envClient) {
        this.configService = configService;
        this.modelDAO = modelDAO;
        this.providerDAO = providerDAO;
        this.envClient = envClient;
    }

    /** Client for the given assistant model id, or the platform default when null/blank. */
    public LlmChatClient create(String modelId) {
        if (modelId != null && !modelId.isBlank()) {
            AssistantModelPO model = modelDAO.findById(modelId).orElse(null);
            if (model != null && !Boolean.TRUE.equals(model.getDeleted())) {
                AssistantProviderPO provider = providerDAO.findById(model.getProviderId()).orElse(null);
                if (provider != null && !Boolean.TRUE.equals(provider.getDeleted())) {
                    return new OpenAiLlmChatClient(provider.getBaseUrl(),
                        EncryptionUtils.decrypt(provider.getApiKey()), model.getModelName());
                }
            }
        }
        AssistantConfigService.EffectiveConfig config = configService.resolve();
        if (config.usable() && !"environment".equals(config.source())) {
            return new OpenAiLlmChatClient(config.baseUrl(), config.apiKey(), config.model());
        }
        return envClient;
    }
}
