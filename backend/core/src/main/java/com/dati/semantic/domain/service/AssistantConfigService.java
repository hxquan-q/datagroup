package com.dati.semantic.domain.service;

import com.dati.base.EncryptionUtils;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.dao.AssistantSettingsDAO;
import com.dati.semantic.repository.po.AssistantModelPO;
import com.dati.semantic.repository.po.AssistantProviderPO;
import com.dati.semantic.repository.po.AssistantSettingsPO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Resolves the effective model configuration for the assistant. A default model
 * plus its provider stored in the database wins; the environment/deployment
 * properties are the fallback so a fresh install still works.
 */
@Slf4j
@Service
public class AssistantConfigService {

    /** Effective model configuration: where to call, with what key, which model. */
    public record EffectiveConfig(String baseUrl, String apiKey, String model, String source) {
        public boolean usable() {
            if (baseUrl == null || baseUrl.isBlank() || model == null || model.isBlank()) {
                return false;
            }
            // The key is optional for local OpenAI-compatible servers, but calling
            // the hosted OpenAI endpoint without one can never succeed.
            boolean keyless = apiKey == null || apiKey.isBlank();
            return !keyless || !baseUrl.toLowerCase().contains("api.openai.com");
        }
    }

    public record BehaviorSettings(String systemPrompt, int maxRounds, int timeoutSeconds) {
        public java.time.Duration timeout() {
            return java.time.Duration.ofSeconds(Math.clamp(timeoutSeconds, 1, MAX_TIMEOUT_SECONDS));
        }
    }

    private static final int MAX_TIMEOUT_SECONDS = 600;

    private static final int DEFAULT_MAX_ROUNDS = 6;
    private static final int DEFAULT_TIMEOUT = 120;

    private final AssistantProviderDAO providerDAO;
    private final AssistantModelDAO modelDAO;
    private final AssistantSettingsDAO settingsDAO;
    private final String envBaseUrl;
    private final String envApiKey;
    private final String envModel;
    private final HttpClient httpClient;

    public AssistantConfigService(AssistantProviderDAO providerDAO, AssistantModelDAO modelDAO,
                                  AssistantSettingsDAO settingsDAO,
                                  @Value("${dati.llm.base-url:https://api.openai.com/v1}") String envBaseUrl,
                                  @Value("${dati.llm.api-key:}") String envApiKey,
                                  @Value("${dati.llm.model:gpt-4o-mini}") String envModel) {
        this.providerDAO = providerDAO;
        this.modelDAO = modelDAO;
        this.settingsDAO = settingsDAO;
        this.envBaseUrl = envBaseUrl;
        this.envApiKey = envApiKey;
        this.envModel = envModel;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    /** Resolves the effective config: default model's provider first, env fallback. */
    public EffectiveConfig resolve() {
        AssistantModelPO model = modelDAO.findFirstByIsDefaultTrueAndDeletedFalseOrderByCreatedAtAsc().orElse(null);
        if (model != null && Boolean.TRUE.equals(model.getEnabled())) {
            AssistantProviderPO provider = providerDAO.findById(model.getProviderId()).orElse(null);
            if (provider != null && Boolean.TRUE.equals(provider.getEnabled())
                && !Boolean.TRUE.equals(provider.getDeleted())) {
                return new EffectiveConfig(provider.getBaseUrl(), EncryptionUtils.decrypt(provider.getApiKey()),
                    model.getModelName(), "database");
            }
        }
        return new EffectiveConfig(envBaseUrl, envApiKey, envModel, "environment");
    }

    /** Behavior settings with defaults for anything unset. */
    public BehaviorSettings behavior() {
        AssistantSettingsPO po = settingsDAO.findById("default").orElse(null);
        if (po == null) {
            return new BehaviorSettings(null, DEFAULT_MAX_ROUNDS, DEFAULT_TIMEOUT);
        }
        return new BehaviorSettings(po.getSystemPrompt(),
            po.getMaxRounds() == null ? DEFAULT_MAX_ROUNDS : po.getMaxRounds(),
            po.getTimeoutSeconds() == null ? DEFAULT_TIMEOUT : po.getTimeoutSeconds());
    }

    public AssistantSettingsPO loadOrCreateSettings() {
        return settingsDAO.findById("default").orElseGet(AssistantSettingsPO::new);
    }

    /** Tests connectivity of a provider by listing its remote models. */
    public List<String> fetchRemoteModels(String baseUrl, String apiKey) {
        String url = (baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl) + "/models";
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofSeconds(15))
            .GET();
        if (apiKey != null && !apiKey.isBlank()) {
            builder.header("Authorization", "Bearer " + apiKey);
        }
        try {
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
            }
            JsonNode root = JsonUtils.parseJson(response.body());
            List<String> models = new ArrayList<>();
            for (JsonNode node : root.path("data")) {
                String id = node.path("id").asText("");
                if (!id.isBlank()) {
                    models.add(id);
                }
            }
            return models;
        } catch (DatiException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Provider model listing failed: {}", e.getMessage());
            throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
        }
    }

    /** Masks an api key for display: shows only the last 4 characters. */
    public static String maskKey(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            return "";
        }
        return apiKey.length() <= 4 ? "****" : "****" + apiKey.substring(apiKey.length() - 4);
    }
}
