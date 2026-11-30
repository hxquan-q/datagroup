package com.dati.semantic.server.controller;

import com.dati.base.EncryptionUtils;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.IdResponse;
import com.dati.base.RequestContext;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.service.AssistantConfigService;
import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.dao.AssistantSettingsDAO;
import com.dati.semantic.repository.po.AssistantModelPO;
import com.dati.semantic.repository.po.AssistantProviderPO;
import com.dati.semantic.repository.po.AssistantSettingsPO;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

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
                          boolean is_default, boolean enabled) {
    }

    public record ModelRequest(String provider_id, String model_name) {
    }

    public record TestResponse(boolean ok, List<String> models) {
    }

    public record SettingsVO(String system_prompt, Integer max_rounds, Integer timeout_seconds,
                             String effective_source, String effective_model, boolean configured) {
    }

    public record SettingsRequest(String system_prompt, Integer max_rounds, Integer timeout_seconds) {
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
        if (!hasUsableDefault() && Boolean.TRUE.equals(po.getEnabled())) {
            List<AssistantModelPO> own = modelDAO.findByProviderIdAndDeletedFalse(id);
            own.stream()
                .filter(m -> !looksLikeNonChatModel(m.getModelName()))
                .filter(m -> !Boolean.FALSE.equals(m.getEnabled()))
                .findFirst()
                .ifPresent(this::markDefault);
        }
        return new TestResponse(true, models);
    }

    @GetMapping("/models")
    public List<ModelVO> models() {
        requireAdmin();
        return modelDAO.findByDeletedFalse().stream()
            .map(po -> new ModelVO(po.getId(), po.getProviderId(), po.getModelName(),
                Boolean.TRUE.equals(po.getIsDefault()), Boolean.TRUE.equals(po.getEnabled())))
            .toList();
    }

    @PostMapping("/models")
    public IdResponse createModel(@RequestBody ModelRequest request) {
        requireAdmin();
        AssistantModelPO po = new AssistantModelPO();
        po.setProviderId(request.provider_id());
        po.setModelName(request.model_name());
        boolean first = modelDAO.findByDeletedFalse().isEmpty();
        po.setIsDefault(first);
        return new IdResponse(modelDAO.save(po).getId());
    }

    private boolean hasUsableDefault() {
        return modelDAO.findByDeletedFalse().stream()
            .filter(m -> Boolean.TRUE.equals(m.getIsDefault()))
            .filter(m -> !Boolean.FALSE.equals(m.getEnabled()))
            .anyMatch(m -> providerDAO.findById(m.getProviderId())
                .map(p -> Boolean.TRUE.equals(p.getEnabled())).orElse(false));
    }

    private static boolean looksLikeNonChatModel(String name) {
        String n = name.toLowerCase();
        return n.contains("embed") || n.contains("rerank") || n.contains("bge-") || n.contains("moderation");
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
        modelDAO.save(target);
    }

    @PostMapping("/models/{id}/default")
    public IdResponse setDefault(@PathVariable String id) {
        requireAdmin();
        AssistantModelPO target = modelDAO.findById(id)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "model not found"));
        for (AssistantModelPO po : modelDAO.findByDeletedFalse()) {
            boolean shouldBeDefault = po.getId().equals(id);
            if (!shouldBeDefault == Boolean.TRUE.equals(po.getIsDefault())) {
                po.setIsDefault(false);
                modelDAO.save(po);
            }
        }
        target.setIsDefault(true);
        return new IdResponse(modelDAO.save(target).getId());
    }

    @DeleteMapping("/models/{id}")
    public void deleteModel(@PathVariable String id) {
        requireAdmin();
        AssistantModelPO po = modelDAO.findById(id)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "model not found"));
        po.setDeleted(true);
        modelDAO.save(po);
    }

    @GetMapping("/settings")
    public SettingsVO settings() {
        requireAdmin();
        AssistantSettingsPO po = configService.loadOrCreateSettings();
        AssistantConfigService.EffectiveConfig effective = configService.resolve();
        return new SettingsVO(po.getSystemPrompt(), po.getMaxRounds(), po.getTimeoutSeconds(),
            effective.source(), effective.model(), effective.usable());
    }

    @PutMapping("/settings")
    public void updateSettings(@RequestBody SettingsRequest request) {
        requireAdmin();
        AssistantSettingsPO po = configService.loadOrCreateSettings();
        po.setId("default");
        po.setSystemPrompt(request.system_prompt());
        po.setMaxRounds(request.max_rounds());
        po.setTimeoutSeconds(request.timeout_seconds());
        settingsDAO.save(po);
    }
}
