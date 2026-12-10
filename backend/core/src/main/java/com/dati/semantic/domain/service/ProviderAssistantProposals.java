package com.dati.semantic.domain.service;

import com.dati.base.EncryptionUtils;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.AssistantSecret;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.po.AssistantModelPO;
import com.dati.semantic.repository.po.AssistantProviderPO;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Model providers and their models, administrators only. A provider's API key is typed into the confirmation
 * card and arrives as the apply secret, so it never appears in the conversation or the stored draft.
 */
@Service
public class ProviderAssistantProposals implements AssistantProposalHandler {

    private static final Map<String, String> DOCS = Map.of(
        "provider_create", "admin, target_id='providers', payload={name,base_url,description}; "
            + "the confirmation card asks for the API key",
        "provider_model_create", "admin, target_id=provider_id, payload={model_name,is_default}");

    private final AssistantProviderDAO providerDAO;
    private final AssistantModelDAO modelDAO;
    private final PermissionService permissionService;

    public ProviderAssistantProposals(AssistantProviderDAO providerDAO, AssistantModelDAO modelDAO,
                                      PermissionService permissionService) {
        this.providerDAO = providerDAO;
        this.modelDAO = modelDAO;
        this.permissionService = permissionService;
    }

    @Override
    public Set<String> kinds() {
        return DOCS.keySet();
    }

    @Override
    public String describe(String kind) {
        return DOCS.get(kind);
    }

    @Override
    public AssistantSecret secret(String kind) {
        return "provider_create".equals(kind) ? AssistantSecret.api_key : null;
    }

    @Override
    public Proposal propose(String kind, String targetId, JsonNode payload, String reason) {
        permissionService.requireAdmin();
        if ("provider_create".equals(kind)) {
            if (payload.has("api_key")) {
                throw invalid("enter the API key in the confirmation card");
            }
            String name = required(payload, "name");
            Map<String, Object> spec = new LinkedHashMap<>();
            spec.put("name", name);
            spec.put("base_url", required(payload, "base_url"));
            spec.put("description", payload.path("description").asText(""));
            return new Proposal(kind, "providers", name, "create", "", JsonUtils.toJson(spec), reason, "new");
        }
        AssistantProviderPO provider = provider(targetId);
        String modelName = required(payload, "model_name");
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("model_name", modelName);
        spec.put("is_default", payload.path("is_default").asBoolean(false));
        return new Proposal(kind, targetId, provider.getName() + " / " + modelName, "create", "",
            JsonUtils.toJson(spec), reason, "new");
    }

    @Override
    public Current current(Proposal proposal) {
        return null;
    }

    @Override
    public String apply(Proposal proposal, String secret) {
        permissionService.requireAdmin();
        JsonNode spec = JsonUtils.parseJson(proposal.proposedValue());
        if ("provider_create".equals(proposal.kind())) {
            AssistantProviderPO po = new AssistantProviderPO();
            po.setName(spec.path("name").asText());
            po.setBaseUrl(spec.path("base_url").asText());
            po.setDescription(spec.path("description").asText(""));
            if (secret != null && !secret.isBlank()) {
                po.setApiKey(EncryptionUtils.encrypt(secret));
            }
            po.setEnabled(true);
            po.setDeleted(false);
            return providerDAO.save(po).getId();
        }
        AssistantProviderPO provider = provider(proposal.targetId());
        boolean first = modelDAO.findByDeletedFalse().isEmpty();
        boolean setDefault = (spec.path("is_default").asBoolean(false) || first) && Boolean.TRUE.equals(provider.getEnabled());
        if (setDefault) {
            for (AssistantModelPO existing : modelDAO.findByDeletedFalse()) {
                if (Boolean.TRUE.equals(existing.getIsDefault())) {
                    existing.setIsDefault(false);
                    modelDAO.save(existing);
                }
            }
        }
        AssistantModelPO po = new AssistantModelPO();
        po.setProviderId(provider.getId());
        po.setModelName(spec.path("model_name").asText());
        po.setEnabled(true);
        po.setChatCapable(true);
        po.setIsDefault(setDefault);
        po.setDeleted(false);
        return modelDAO.save(po).getId();
    }

    private AssistantProviderPO provider(String id) {
        return providerDAO.findById(id).filter(provider -> !Boolean.TRUE.equals(provider.getDeleted()))
            .orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND, id));
    }

    private static String required(JsonNode payload, String field) {
        String value = payload.path(field).asText("").trim();
        if (value.isEmpty()) {
            throw invalid(field + " is required");
        }
        return value;
    }

    private static DatiException invalid(String message) {
        return new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, message);
    }
}
