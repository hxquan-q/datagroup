package com.dati.mcp.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.semantic.domain.model.AssistantReasoningEffort;
import com.dati.semantic.domain.service.AssistantConfigService;
import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.dao.AssistantSettingsDAO;
import com.dati.semantic.repository.po.AssistantModelPO;
import com.dati.semantic.repository.po.AssistantProviderPO;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlaygroundLlmClientFactoryTest {
    @Test
    void selectsTheConfiguredModelAndRechecksAvailabilityForEachTurn() {
        var models = mock(AssistantModelDAO.class);
        var providers = mock(AssistantProviderDAO.class);
        var config = new AssistantConfigService(providers, models, mock(AssistantSettingsDAO.class),
            "http://localhost/v1", "", "fallback");
        var provider = new AssistantProviderPO();
        provider.setBaseUrl("http://localhost/v1");
        var model = new AssistantModelPO();
        model.setProviderId("provider");
        model.setModelName("selected");
        model.setChatCapable(true);
        model.setReasoningEfforts(List.of(AssistantReasoningEffort.low, AssistantReasoningEffort.high));
        model.setDefaultReasoningEffort(AssistantReasoningEffort.low);
        when(providers.findById("provider")).thenReturn(Optional.of(provider));
        when(models.findById("selected")).thenReturn(Optional.of(model));
        var factory = new PlaygroundLlmClientFactory(config);
        assertThat(factory.create("", null).client().configured()).isTrue();
        var selected = factory.create("selected", null);
        assertThat(selected.client().configured()).isTrue();
        assertThat(selected.effort()).isEqualTo(AssistantReasoningEffort.low);
        assertThat(factory.create("selected", "high").effort()).isEqualTo(AssistantReasoningEffort.high);
        assertThatThrownBy(() -> factory.create("selected", "medium")).isInstanceOf(DatiException.class);

        model.setEnabled(false);
        assertThatThrownBy(() -> factory.create("selected", null))
            .isInstanceOfSatisfying(DatiException.class, error -> assertThat(error.getStatus()).isEqualTo(400));
    }
}
