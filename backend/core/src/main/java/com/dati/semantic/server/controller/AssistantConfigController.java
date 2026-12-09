package com.dati.semantic.server.controller;

import com.dati.base.EncryptionUtils;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.IdResponse;
import com.dati.base.RequestContext;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.AssistantReasoningEffort;
import com.dati.semantic.domain.service.AssistantConfigService;
import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.dao.AssistantSettingsDAO;
import com.dati.semantic.repository.po.AssistantModelPO;
import com.dati.semantic.repository.po.AssistantProviderPO;
import com.dati.semantic.repository.po.AssistantSettingsPO;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Assistant administration endpoints: model providers, models, behavior settings.
 * All of them are restricted to global admins.
 */
@RestController
@RequestMapping("/v1/assistant/admin")
public class AssistantConfigController {

    public record ProviderVO(String id, String name, String base_url, String api_key_masked,
                             boolean enabled, String description) {
    }

    public record ProviderRequest(String name, String base_url, String api_key,
                                  Boolean enabled, String description) {
    }

    public record ModelVO(String id, String provider_id, String model_name,
                          boolean is_default, boolean enabled, boolean chat_capable,
                          List<AssistantReasoningEffort> reasoning_efforts,
                          @Schema(nullable = true) AssistantReasoningEffort default_reasoning_effort) {
    }

    public record ModelRequest(String provider_id, String model_name) {
    }

    public static final class ModelPatch {
        @JsonProperty
        private Boolean enabled;
        @JsonProperty("reasoning_efforts")
        private List<AssistantReasoningEffort> reasoningEfforts;
        @JsonProperty("default_reasoning_effort")
        @Schema(nullable = true, description = "Omit to preserve; use null to clear.")
        private AssistantReasoningEffort defaultReasoningEffort;
        private boolean defaultSpecified;

        @JsonSetter("default_reasoning_effort")
        public void setDefaultReasoningEffort(AssistantReasoningEffort value) {
            defaultSpecified = true;
            defaultReasoningEffort = value;
        }
    }

    public record TestResponse(boolean ok, List<String> models) {
    }

    public record AssistantSettingsVO(String system_prompt, Integer timeout_seconds,
                             String effective_source, String effective_model, boolean configured,
                             boolean commands_enabled, boolean mcp_enabled) {
    }

    public record AssistantSettingsRequest(String system_prompt, Integer timeout_seconds,
                                  Boolean commands_enabled, Boolean mcp_enabled) {
    }

    private final AssistantProviderDAO providerDAO;
    private final AssistantModelDAO modelDAO;
    private final AssistantSettingsDAO settingsDAO;
    private final AssistantConfigService configService;
    private final PermissionService permissionService;

    public AssistantConfigController(AssistantProviderDAO providerDAO, AssistantModelDAO modelDAO,
                                     AssistantSettingsDAO settingsDAO, AssistantConfigService configService,
                                     PermissionService permissionService) {
        this.providerDAO = providerDAO;
        this.modelDAO = modelDAO;
        this.settingsDAO = settingsDAO;
        this.configService = configService;
        this.permissionService = permissionService;
    }

    private static String normalizeUrl(String url) {
        if (url == null) {
            return "";
        }
        String normalized = url.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private void requireAdmin() {
        if (!permissionService.isAdmin(RequestContext.getUser().getName())) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
    }

    private ProviderVO toVO(AssistantProviderPO po) {
        return new ProviderVO(po.getId(), po.getName(), po.getBaseUrl(),
            AssistantConfigService.maskKey(EncryptionUtils.decrypt(po.getApiKey())),
            Boolean.TRUE.equals(po.getEnabled()), po.getDescription());
    }

    /** Whether the current user may manage the assistant. Open to any authenticated user. */
    @GetMapping("/access")
    public Map<String, Boolean> access() {
        return Map.of("admin", permissionService.isAdmin(RequestContext.getUser().getName()));
    }

    @GetMapping("/providers")
    public List<ProviderVO> providers() {
        requireAdmin();
        return providerDAO.findByDeletedFalseOrderByCreatedAtAsc().stream().map(this::toVO).toList();
    }

    @PostMapping("/providers")
    public IdResponse createProvider(@RequestBody ProviderRequest request) {
        requireAdmin();
        AssistantProviderPO po = new AssistantProviderPO();
        po.setName(request.name());
        po.setBaseUrl(request.base_url());
        po.setApiKey(EncryptionUtils.encrypt(request.api_key()));
        po.setEnabled(request.enabled() == null || request.enabled());
        po.setDescription(request.description());
        return new IdResponse(providerDAO.save(po).getId());
    }

    @PutMapping("/providers/{id}")
    @Transactional
    public IdResponse updateProvider(@PathVariable String id, @RequestBody ProviderRequest request) {
        requireAdmin();
        AssistantProviderPO po = providerDAO.findById(id)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "provider not found"));
        if (request.name() != null) {
            po.setName(request.name());
        }
        boolean urlChanged = request.base_url() != null
            && !normalizeUrl(request.base_url()).equals(normalizeUrl(po.getBaseUrl()));
        if (request.base_url() != null) {
            po.setBaseUrl(request.base_url());
        }
        if (request.api_key() != null && !request.api_key().isBlank()) {
            po.setApiKey(EncryptionUtils.encrypt(request.api_key()));
        } else if (urlChanged) {
            // A stored key must never be replayed against a different host.
            po.setApiKey(null);
        }
        if (request.enabled() != null) {
            po.setEnabled(request.enabled());
            if (!request.enabled()) {
                modelDAO.findByProviderIdAndDeletedFalse(id).forEach(model -> model.setIsDefault(false));
            }
        }
        if (request.description() != null) {
            po.setDescription(request.description());
        }
        return new IdResponse(providerDAO.save(po).getId());
    }

    @DeleteMapping("/providers/{id}")
    public void deleteProvider(@PathVariable String id) {
        requireAdmin();
        AssistantProviderPO po = providerDAO.findById(id)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "provider not found"));
        po.setDeleted(true);
        providerDAO.save(po);
        for (AssistantModelPO model : modelDAO.findByProviderIdAndDeletedFalse(id)) {
            model.setDeleted(true);
            modelDAO.save(model);
        }
    }

    @PostMapping("/providers/{id}/test")
    public TestResponse testProvider(@PathVariable String id) {
        requireAdmin();
        AssistantProviderPO po = providerDAO.findById(id)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "provider not found"));
        List<String> models = configService.fetchRemoteModels(po.getBaseUrl(), EncryptionUtils.decrypt(po.getApiKey()));
        for (String modelName : models) {
            boolean exists = modelDAO.findByProviderIdAndDeletedFalse(id).stream()
                .anyMatch(m -> m.getModelName().equals(modelName));
            if (!exists) {
                AssistantModelPO model = new AssistantModelPO();
                model.setProviderId(id);
                model.setModelName(modelName);
                modelDAO.save(model);
            }
        }
        return new TestResponse(true, models);
    }

    @GetMapping("/models")
    public List<ModelVO> models() {
        requireAdmin();
        return modelDAO.findByDeletedFalse().stream().map(this::toVO).toList();
    }

    private ModelVO toVO(AssistantModelPO po) {
        return new ModelVO(po.getId(), po.getProviderId(), po.getModelName(),
            Boolean.TRUE.equals(po.getIsDefault()), Boolean.TRUE.equals(po.getEnabled()),
            Boolean.TRUE.equals(po.getChatCapable()), AssistantConfigService.allowedEfforts(po), po.getDefaultReasoningEffort());
    }

    @Operation(operationId = "updateAssistantModel",
        description = "Enabling a model explicitly confirms it can serve chat. Discovery alone does not confirm chat capability.")
    @PatchMapping("/models/{id}")
    @Transactional
    public ModelVO updateModel(@PathVariable String id, @RequestBody ModelPatch request) {
        requireAdmin();
        var model = findModel(id);
        var efforts = AssistantConfigService.allowedEfforts(model);
        if (request.reasoningEfforts != null) {
            if (request.reasoningEfforts.stream().anyMatch(Objects::isNull)) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER, "reasoning_efforts");
            }
            efforts = request.reasoningEfforts.stream().distinct().toList();
        }
        var defaultEffort = request.defaultSpecified ? request.defaultReasoningEffort : model.getDefaultReasoningEffort();
        if (defaultEffort != null && !efforts.contains(defaultEffort)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "default_reasoning_effort");
        }
        if (request.enabled != null) {
            model.setEnabled(request.enabled);
            if (request.enabled) model.setChatCapable(true);
            else model.setIsDefault(false);
        }
        if (request.reasoningEfforts != null) model.setReasoningEfforts(efforts);
        if (request.defaultSpecified) model.setDefaultReasoningEffort(defaultEffort);
        return toVO(modelDAO.save(model));
    }

    @PostMapping("/models")
    public IdResponse createModel(@RequestBody ModelRequest request) {
        requireAdmin();
        if (request.provider_id() == null || request.provider_id().isBlank()
                || request.model_name() == null || request.model_name().isBlank()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "provider_id and model_name are required");
        }
        var provider = activeProvider(request.provider_id());
        AssistantModelPO po = new AssistantModelPO();
        po.setProviderId(request.provider_id());
        po.setModelName(request.model_name());
        po.setChatCapable(true);
        boolean first = Boolean.TRUE.equals(provider.getEnabled()) && modelDAO.findByDeletedFalse().isEmpty();
        po.setIsDefault(first);
        return new IdResponse(modelDAO.save(po).getId());
    }

    private void markDefault(AssistantModelPO target) {
        for (AssistantModelPO po : modelDAO.findByDeletedFalse()) {
            boolean shouldBeDefault = po.getId().equals(target.getId());
            if (!shouldBeDefault && Boolean.TRUE.equals(po.getIsDefault())) {
                po.setIsDefault(false);
                modelDAO.save(po);
            }
        }
        target.setIsDefault(true);
        target.setChatCapable(true);
        modelDAO.save(target);
    }

    @PostMapping("/models/{id}/default")
    @Transactional
    public IdResponse setDefault(@PathVariable String id) {
        requireAdmin();
        var target = findModel(id);
        if (!Boolean.TRUE.equals(target.getEnabled())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "model is disabled");
        }
        var provider = activeProvider(target.getProviderId());
        if (!Boolean.TRUE.equals(provider.getEnabled())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "provider is disabled");
        }
        markDefault(target);
        return new IdResponse(target.getId());
    }

    @DeleteMapping("/models/{id}")
    public void deleteModel(@PathVariable String id) {
        requireAdmin();
        var model = findModel(id);
        model.setDeleted(true);
        modelDAO.save(model);
    }

    private AssistantProviderPO activeProvider(String id) {
        return providerDAO.findById(id).filter(provider -> !Boolean.TRUE.equals(provider.getDeleted()))
            .orElseThrow(() -> new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "provider not found"));
    }

    private AssistantModelPO findModel(String id) {
        return modelDAO.findById(id).filter(model -> !Boolean.TRUE.equals(model.getDeleted()))
            .orElseThrow(() -> new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "model not found"));
    }

    @GetMapping("/settings")
    public AssistantSettingsVO settings(@RequestParam(name = "scope", required = false) String scope) {
        requireAdmin();
        String normalized = AssistantConfigService.normalizeScope(scope);
        AssistantSettingsPO po = configService.loadOrCreateSettings(normalized);
        AssistantConfigService.BehaviorSettings behavior = configService.behavior(normalized);
        AssistantConfigService.EffectiveConfig effective = configService.resolveChat(null, null).config();
        return new AssistantSettingsVO(po.getSystemPrompt(), behavior.timeoutSeconds(),
            effective.source(), effective.model(), effective.usable(), behavior.commandsEnabled(), behavior.mcpEnabled());
    }

    @PutMapping("/settings")
    public void updateSettings(@RequestParam(name = "scope", required = false) String scope,
                               @RequestBody AssistantSettingsRequest request) {
        requireAdmin();
        String normalized = AssistantConfigService.normalizeScope(scope);
        AssistantSettingsPO po = configService.loadOrCreateSettings(normalized);
        po.setId(AssistantConfigService.settingsRowId(normalized));
        po.setSystemPrompt(request.system_prompt());
        po.setTimeoutSeconds(request.timeout_seconds());
        if (request.commands_enabled() != null) po.setCommandsEnabled(request.commands_enabled());
        if (request.mcp_enabled() != null) po.setMcpEnabled(request.mcp_enabled());
        settingsDAO.save(po);
    }
}
