package com.dati.semantic.domain.service;

import com.dati.base.EncryptionUtils;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.model.AssistantReasoningEffort;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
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
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Resolves the effective model configuration for the assistant. A default model
 * plus its provider stored in the database wins; the environment/deployment
 * properties are the fallback so a fresh install still works.
 */
@Slf4j
@Service
public class AssistantConfigService {

    public record EffectiveConfig(String baseUrl, String apiKey, String model, String source) {
        public boolean usable() {
            if (baseUrl == null || baseUrl.isBlank() || model == null || model.isBlank()) {
                return false;
            }
            // Local OpenAI-compatible servers may not require a key; hosted OpenAI does.
            boolean keyless = apiKey == null || apiKey.isBlank();
            return !keyless || !baseUrl.toLowerCase(java.util.Locale.ROOT).contains("api.openai.com");
        }
    }

    public record ChatModel(EffectiveConfig config, AssistantReasoningEffort reasoningEffort) {}

    public record AvailableModel(String id, String name,
                                 @JsonProperty("provider_name") String providerName,
                                 @JsonProperty("is_default") boolean isDefault,
                                 @JsonProperty("reasoning_efforts") List<AssistantReasoningEffort> reasoningEfforts,
                                 @JsonProperty("default_reasoning_effort") @Schema(nullable = true)
                                 AssistantReasoningEffort defaultReasoningEffort) {}

    public record Capabilities(List<AvailableModel> models,
                               @JsonProperty("commands_enabled") boolean commandsEnabled,
                               @JsonProperty("mcp_enabled") boolean mcpEnabled) {}

    public record BehaviorSettings(String systemPrompt, int maxRounds, int timeoutSeconds,
                                   boolean commandsEnabled, boolean mcpEnabled) {
        public java.time.Duration timeout() {
            return java.time.Duration.ofSeconds(Math.clamp(timeoutSeconds, 1, MAX_TIMEOUT_SECONDS));
        }
    }

    private static final int MAX_TIMEOUT_SECONDS = 600;

    public static final String SCOPE_CHAT = "chat";
    public static final String SCOPE_PLATFORM = "platform";
    private static final int DEFAULT_MAX_ROUNDS = 10;
    private static final int PLATFORM_DEFAULT_MAX_ROUNDS = 8;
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

    /** Legacy default resolution for non-conversational assistant callers. */
    public EffectiveConfig resolve() {
        var model = defaultModel();
        if (model != null && Boolean.TRUE.equals(model.getEnabled())) {
            var provider = enabledProvider(model);
            if (provider != null) return databaseConfig(model, provider);
        }
        return environmentConfig();
    }

    public ChatModel resolveChat(String modelId, AssistantReasoningEffort requestedEffort) {
        var model = modelId == null ? defaultModel() : modelDAO.findById(modelId).orElse(null);
        boolean confirmed = model != null && Boolean.TRUE.equals(model.getChatCapable());
        // An existing default continues to work for callers that never selected a model.
        // New defaults and selectable models require an explicit administrator action.
        var selected = enabledModel(model) && (modelId == null || confirmed)
            ? usableChatConfig(model, enabledProvider(model)) : null;
        if (selected == null) {
            if (modelId != null) throw new DatiException(ErrorCode.INVALID_PARAMETER, "model_id");
            if (requestedEffort != null) throw new DatiException(ErrorCode.INVALID_PARAMETER, "reasoning_effort");
            return new ChatModel(environmentConfig(), null);
        }
        if (requestedEffort != null && (!confirmed || !allowedEfforts(model).contains(requestedEffort))) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "reasoning_effort");
        }
        return new ChatModel(selected, requestedEffort != null ? requestedEffort : defaultEffort(model));
    }

    /**
     * Reasoning effort for one playground turn: the requested value when given,
     * otherwise the default of the model the playground would use.
     */
    public AssistantReasoningEffort playgroundEffort(String modelId, String requestedEffort) {
        if (requestedEffort != null && !requestedEffort.isBlank()) {
            return AssistantReasoningEffort.valueOf(requestedEffort);
        }
        var model = modelId == null || modelId.isBlank() ? defaultModel() : modelDAO.findById(modelId).orElse(null);
        if (model == null || Boolean.TRUE.equals(model.getDeleted()) || !Boolean.TRUE.equals(model.getEnabled())) {
            return null;
        }
        return defaultEffort(model);
    }

    private AssistantModelPO defaultModel() {
        return modelDAO.findFirstByIsDefaultTrueAndDeletedFalseOrderByCreatedAtAsc().orElse(null);
    }

    private AssistantProviderPO enabledProvider(AssistantModelPO model) {
        if (model.getProviderId() == null) return null;
        return providerDAO.findById(model.getProviderId())
            .filter(AssistantConfigService::enabledProvider).orElse(null);
    }

    private EffectiveConfig environmentConfig() {
        return new EffectiveConfig(envBaseUrl, envApiKey, envModel, "environment");
    }

    private EffectiveConfig databaseConfig(AssistantModelPO model, AssistantProviderPO provider) {
        return new EffectiveConfig(provider.getBaseUrl(), EncryptionUtils.decrypt(provider.getApiKey()),
            model.getModelName(), "database");
    }

    public Capabilities capabilities() {
        return capabilities(SCOPE_CHAT);
    }

    public Capabilities capabilities(String scope) {
        var models = modelDAO.findByDeletedFalse().stream().filter(AssistantConfigService::enabledModel)
            .filter(model -> Boolean.TRUE.equals(model.getChatCapable())).toList();
        var ids = models.stream().map(AssistantModelPO::getProviderId).distinct().toList();
        Map<String, AssistantProviderPO> providers = providerDAO.findAllById(ids).stream()
            .collect(Collectors.toMap(AssistantProviderPO::getId, Function.identity()));
        var available = new ArrayList<AvailableModel>();
        for (var model : models) {
            var provider = providers.get(model.getProviderId());
            if (!enabledProvider(provider) || usableChatConfig(model, provider) == null) continue;
            available.add(new AvailableModel(model.getId(), model.getModelName(), provider.getName(),
                Boolean.TRUE.equals(model.getIsDefault()), allowedEfforts(model), defaultEffort(model)));
        }
        var settings = behavior(scope);
        return new Capabilities(available, settings.commandsEnabled(), settings.mcpEnabled());
    }

    public static List<AssistantReasoningEffort> allowedEfforts(AssistantModelPO model) {
        return model.getReasoningEfforts() == null ? List.of() : model.getReasoningEfforts();
    }

    private static AssistantReasoningEffort defaultEffort(AssistantModelPO model) {
        var effort = model.getDefaultReasoningEffort();
        return Boolean.TRUE.equals(model.getChatCapable()) && effort != null && allowedEfforts(model).contains(effort)
            ? effort : null;
    }

    private static boolean enabledModel(AssistantModelPO model) {
        return model != null && model.getProviderId() != null && !Boolean.TRUE.equals(model.getDeleted())
            && Boolean.TRUE.equals(model.getEnabled()) && model.getModelName() != null && !model.getModelName().isBlank();
    }

    private static boolean enabledProvider(AssistantProviderPO provider) {
        return provider != null && Boolean.TRUE.equals(provider.getEnabled()) && !Boolean.TRUE.equals(provider.getDeleted());
    }

    private EffectiveConfig usableChatConfig(AssistantModelPO model, AssistantProviderPO provider) {
        if (provider == null) return null;
        EffectiveConfig candidate;
        try {
            candidate = databaseConfig(model, provider);
        } catch (IllegalStateException e) {
            log.warn("Assistant provider {} has an unreadable credential", provider.getId());
            return null;
        }
        if (!candidate.usable()) return null;
        try {
            var uri = URI.create(candidate.baseUrl());
            return uri.getHost() != null && ("https".equalsIgnoreCase(uri.getScheme())
                || "http".equalsIgnoreCase(uri.getScheme())) ? candidate : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static String normalizeScope(String scope) {
        if (scope == null || scope.isBlank() || SCOPE_CHAT.equalsIgnoreCase(scope)) {
            return SCOPE_CHAT;
        }
        if (SCOPE_PLATFORM.equalsIgnoreCase(scope)) {
            return SCOPE_PLATFORM;
        }
        throw new DatiException(ErrorCode.INVALID_PARAMETER, "scope");
    }

    public static String settingsRowId(String scope) {
        return SCOPE_PLATFORM.equals(normalizeScope(scope)) ? SCOPE_PLATFORM : "default";
    }

    public BehaviorSettings behavior() {
        return behavior(SCOPE_CHAT);
    }

    public BehaviorSettings behavior(String scope) {
        String normalized = normalizeScope(scope);
        boolean isPlatform = SCOPE_PLATFORM.equals(normalized);
        int defaultRounds = isPlatform ? PLATFORM_DEFAULT_MAX_ROUNDS : DEFAULT_MAX_ROUNDS;
        boolean defaultMcp = !isPlatform;
        AssistantSettingsPO po = settingsDAO.findById(settingsRowId(normalized)).orElse(null);
        if (po == null) {
            return new BehaviorSettings(null, defaultRounds, DEFAULT_TIMEOUT, true, defaultMcp);
        }
        return new BehaviorSettings(po.getSystemPrompt(),
            po.getMaxRounds() == null ? defaultRounds : po.getMaxRounds(),
            po.getTimeoutSeconds() == null ? DEFAULT_TIMEOUT : po.getTimeoutSeconds(),
            po.commandsEnabled(),
            po.getMcpEnabled() == null ? defaultMcp : Boolean.TRUE.equals(po.getMcpEnabled()));
    }

    public AssistantSettingsPO loadOrCreateSettings() {
        return loadOrCreateSettings(SCOPE_CHAT);
    }

    public AssistantSettingsPO loadOrCreateSettings(String scope) {
        String normalized = normalizeScope(scope);
        String rowId = settingsRowId(normalized);
        boolean isPlatform = SCOPE_PLATFORM.equals(normalized);
        return settingsDAO.findById(rowId).orElseGet(() -> {
            AssistantSettingsPO po = new AssistantSettingsPO();
            po.setId(rowId);
            po.setMaxRounds(isPlatform ? PLATFORM_DEFAULT_MAX_ROUNDS : DEFAULT_MAX_ROUNDS);
            po.setTimeoutSeconds(DEFAULT_TIMEOUT);
            po.setCommandsEnabled(true);
            po.setMcpEnabled(!isPlatform);
            return po;
        });
    }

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

    public static String maskKey(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            return "";
        }
        return apiKey.length() <= 4 ? "****" : "****" + apiKey.substring(apiKey.length() - 4);
    }
}
