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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ProviderAssistantProposals tests")
class ProviderAssistantProposalsTest {

    @Mock AssistantProviderDAO providerDAO;
    @Mock AssistantModelDAO modelDAO;
    @Mock PermissionService permissionService;

    private AssistantProposalRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new AssistantProposalRegistry(List.of(
            new ProviderAssistantProposals(providerDAO, modelDAO, permissionService)));
        when(providerDAO.save(any(AssistantProviderPO.class))).thenAnswer(call -> {
            AssistantProviderPO saved = call.getArgument(0);
            saved.setId("provider-new");
            return saved;
        });
        when(modelDAO.save(any(AssistantModelPO.class))).thenAnswer(call -> {
            AssistantModelPO saved = call.getArgument(0);
            saved.setId("model-new");
            return saved;
        });
    }

    private Proposal propose(String kind, String targetId, Map<String, Object> payload) {
        return registry.propose(kind, targetId, JsonUtils.parseJson(JsonUtils.toJson(payload)), "reason");
    }

    @Test
    @DisplayName("provider_create stores the confirmation-card key encrypted and keeps it out of the draft")
    void providerKeyComesOnlyFromTheConfirmation() {
        var proposal = propose("provider_create", "providers",
            Map.of("name", "DeepSeek", "base_url", "https://api.example.com/v1"));
        assertThat(registry.secret("provider_create")).isEqualTo(AssistantSecret.api_key);
        verifyNoInteractions(providerDAO);

        assertThat(registry.apply(proposal, "sk-typed-in-card")).isEqualTo("provider-new");
        var captor = ArgumentCaptor.forClass(AssistantProviderPO.class);
        verify(providerDAO).save(captor.capture());
        var stored = captor.getValue();
        assertThat(stored.getName()).isEqualTo("DeepSeek");
        assertThat(stored.getApiKey()).isNotEqualTo("sk-typed-in-card");
        assertThat(EncryptionUtils.decrypt(stored.getApiKey())).isEqualTo("sk-typed-in-card");
        assertThat(JsonUtils.toJson(proposal)).doesNotContain("sk-typed-in-card", "api_key");
    }

    @Test
    @DisplayName("a blank confirmation key creates the provider without a key")
    void blankKeyCreatesProviderWithoutKey() {
        var proposal = propose("provider_create", "providers",
            Map.of("name", "Local", "base_url", "http://localhost:11434/v1"));

        registry.apply(proposal, " ");
        var captor = ArgumentCaptor.forClass(AssistantProviderPO.class);
        verify(providerDAO).save(captor.capture());
        assertThat(captor.getValue().getApiKey()).isNull();
    }

    @Test
    @DisplayName("an API key in the chat payload is rejected")
    void keyInPayloadIsRejected() {
        assertThatThrownBy(() -> propose("provider_create", "providers",
                Map.of("name", "DeepSeek", "base_url", "https://api.example.com/v1", "api_key", "sk-in-chat")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT));
    }

    @Test
    @DisplayName("only administrators can draft provider changes")
    void nonAdminCannotDraft() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireAdmin();

        assertThatThrownBy(() -> propose("provider_create", "providers",
                Map.of("name", "DeepSeek", "base_url", "https://api.example.com/v1")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
    }

    @Test
    @DisplayName("provider_model_create adds a chat model under the provider and returns its id")
    void providerModelCreateReturnsTheNewId() {
        var provider = new AssistantProviderPO();
        provider.setId("p-1");
        provider.setName("CPA DeepSeek");
        provider.setEnabled(true);
        provider.setDeleted(false);
        when(providerDAO.findById("p-1")).thenReturn(Optional.of(provider));
        when(modelDAO.findByDeletedFalse()).thenReturn(List.of());
        var proposal = propose("provider_model_create", "p-1", Map.of("model_name", "deepseek-v4-pro", "is_default", false));
        assertThat(registry.secret("provider_model_create")).isNull();

        assertThat(registry.apply(proposal, null)).isEqualTo("model-new");
        var captor = ArgumentCaptor.forClass(AssistantModelPO.class);
        verify(modelDAO).save(captor.capture());
        assertThat(captor.getValue().getProviderId()).isEqualTo("p-1");
        assertThat(captor.getValue().getModelName()).isEqualTo("deepseek-v4-pro");
        assertThat(captor.getValue().getChatCapable()).isTrue();
    }
}
