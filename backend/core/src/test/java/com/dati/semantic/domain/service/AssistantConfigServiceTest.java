package com.dati.semantic.domain.service;

import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.dao.AssistantSettingsDAO;
import com.dati.semantic.repository.po.AssistantModelPO;
import com.dati.semantic.repository.po.AssistantProviderPO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("AssistantConfigService tests")
class AssistantConfigServiceTest {

    private AssistantProviderDAO providerDAO;
    private AssistantModelDAO modelDAO;
    private AssistantSettingsDAO settingsDAO;
    private AssistantConfigService service;

    @BeforeEach
    void setUp() {
        providerDAO = mock(AssistantProviderDAO.class);
        modelDAO = mock(AssistantModelDAO.class);
        settingsDAO = mock(AssistantSettingsDAO.class);
        service = new AssistantConfigService(providerDAO, modelDAO, settingsDAO,
            "https://env.example.com/v1", "env-key", "env-model");
    }

    @Test
    @DisplayName("default database model wins over environment config")
    void databaseWins() {
        AssistantModelPO model = new AssistantModelPO();
        model.setProviderId("p1");
        model.setModelName("db-model");
        model.setEnabled(true);
        when(modelDAO.findFirstByIsDefaultTrueAndDeletedFalseOrderByCreatedAtAsc()).thenReturn(Optional.of(model));
        AssistantProviderPO provider = new AssistantProviderPO();
        provider.setBaseUrl("https://db.example.com/v1");
        provider.setApiKey("db-key");
        provider.setEnabled(true);
        when(providerDAO.findById("p1")).thenReturn(Optional.of(provider));

        AssistantConfigService.EffectiveConfig config = service.resolve();

        assertThat(config.baseUrl()).isEqualTo("https://db.example.com/v1");
        assertThat(config.model()).isEqualTo("db-model");
        assertThat(config.source()).isEqualTo("database");
        assertThat(config.usable()).isTrue();
    }

    @Test
    @DisplayName("environment config is the fallback")
    void envFallback() {
        when(modelDAO.findFirstByIsDefaultTrueAndDeletedFalseOrderByCreatedAtAsc()).thenReturn(Optional.empty());

        AssistantConfigService.EffectiveConfig config = service.resolve();

        assertThat(config.baseUrl()).isEqualTo("https://env.example.com/v1");
        assertThat(config.model()).isEqualTo("env-model");
        assertThat(config.source()).isEqualTo("environment");
    }

    @Test
    @DisplayName("disabled provider falls back to environment")
    void disabledProvider() {
        AssistantModelPO model = new AssistantModelPO();
        model.setProviderId("p1");
        model.setEnabled(true);
        when(modelDAO.findFirstByIsDefaultTrueAndDeletedFalseOrderByCreatedAtAsc()).thenReturn(Optional.of(model));
        AssistantProviderPO provider = new AssistantProviderPO();
        provider.setEnabled(false);
        when(providerDAO.findById("p1")).thenReturn(Optional.of(provider));

        assertThat(service.resolve().source()).isEqualTo("environment");
    }

    @Test
    @DisplayName("maskKey keeps only the last four characters")
    void maskKey() {
        assertThat(AssistantConfigService.maskKey("sk-1234567890abcd")).isEqualTo("****abcd");
        assertThat(AssistantConfigService.maskKey("abc")).isEqualTo("****");
        assertThat(AssistantConfigService.maskKey("")).isEmpty();
    }
}
