package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.model.AssistantReasoningEffort;
import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.dao.AssistantSettingsDAO;
import com.dati.semantic.repository.po.AssistantModelPO;
import com.dati.semantic.repository.po.AssistantProviderPO;
import com.dati.semantic.repository.po.AssistantSettingsPO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
    void listsOnlyUsableChatModelsAndResolvesTheirConfiguredStrength() {
        var chat = model("chat", "p", "provider-chat");
        chat.setIsDefault(true);
        chat.setChatCapable(true);
        chat.setReasoningEfforts(List.of(AssistantReasoningEffort.low, AssistantReasoningEffort.high));
        chat.setDefaultReasoningEffort(AssistantReasoningEffort.low);
        var disabled = model("off", "p", "disabled");
        disabled.setEnabled(false);
        disabled.setChatCapable(true);
        var tts = model("tts", "p", "gpt-4o-mini-tts");
        var transcription = model("whisper", "p", "openai/whisper-1");
        var hosted = model("hosted", "openai", "gpt-4o-mini");
        var deletedProviderModel = model("orphan", "deleted", "orphan-chat");
        hosted.setChatCapable(true);
        deletedProviderModel.setChatCapable(true);
        var p = provider("p", "http://provider.example/v1", "test-key");
        var openai = provider("openai", "https://api.openai.com/v1", null);
        var deleted = provider("deleted", "http://another.example/v1", "test-key");
        deleted.setDeleted(true);
        when(providerDAO.findAllById(List.of("p", "openai", "deleted"))).thenReturn(List.of(p, openai, deleted));
        when(providerDAO.findById("p")).thenReturn(Optional.of(p));
        when(modelDAO.findByDeletedFalse()).thenReturn(List.of(chat, disabled, tts, transcription, hosted, deletedProviderModel));
        when(modelDAO.findById("chat")).thenReturn(Optional.of(chat));
        when(modelDAO.findById("off")).thenReturn(Optional.of(disabled));
        when(modelDAO.findById("tts")).thenReturn(Optional.of(tts));
        when(modelDAO.findById("whisper")).thenReturn(Optional.of(transcription));
        when(modelDAO.findFirstByIsDefaultTrueAndDeletedFalseOrderByCreatedAtAsc()).thenReturn(Optional.of(chat));

        var capabilities = service.capabilities();
        assertThat(capabilities.commandsEnabled()).isTrue();
        assertThat(capabilities.mcpEnabled()).isTrue();
        assertThat(capabilities.models()).singleElement().satisfies(model -> {
            assertThat(model.id()).isEqualTo("chat");
            assertThat(model.isDefault()).isTrue();
            assertThat(model.reasoningEfforts()).containsExactly(AssistantReasoningEffort.low, AssistantReasoningEffort.high);
            assertThat(model.defaultReasoningEffort()).isEqualTo(AssistantReasoningEffort.low);
        });
        assertThat(JsonUtils.toJson(capabilities)).doesNotContain("provider.example", "test-key", "apiKey", "baseUrl");
        assertThat(service.resolveChat("chat", AssistantReasoningEffort.high).reasoningEffort())
            .isEqualTo(AssistantReasoningEffort.high);
        assertThat(service.resolveChat(null, null).reasoningEffort()).isEqualTo(AssistantReasoningEffort.low);
        assertThatThrownBy(() -> service.resolveChat("chat", AssistantReasoningEffort.medium))
            .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> service.resolveChat("tts", null))
            .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> service.resolveChat("whisper", null))
            .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> service.resolveChat("off", null))
            .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    @Test
    void anEmptyModelListStillAllowsEnvironmentDefaultWithoutAnEffort() {
        assertThat(service.capabilities().models()).isEmpty();
        var model = service.resolveChat(null, null);
        assertThat(model.config().model()).isEqualTo("env-model");
        assertThat(model.reasoningEffort()).isNull();
        assertThatThrownBy(() -> service.resolveChat(null, AssistantReasoningEffort.low))
            .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    @Test
    void legacyDefaultForOtherEntrypointsIsNotFilteredByChatCapabilityOrUsability() {
        var model = model("m1", "p", "openai/whisper-1");
        model.setIsDefault(true);
        var provider = provider("p", "https://api.openai.com/v1", null);
        when(modelDAO.findFirstByIsDefaultTrueAndDeletedFalseOrderByCreatedAtAsc()).thenReturn(Optional.of(model));
        when(providerDAO.findById("p")).thenReturn(Optional.of(provider));
        assertThat(service.resolve().model()).isEqualTo("openai/whisper-1");
        assertThat(service.resolve().source()).isEqualTo("database");
        assertThat(service.resolve().usable()).isFalse();
        assertThat(service.resolveChat(null, null).config().model()).isEqualTo("env-model");

        provider.setBaseUrl("http://provider.example/v1");
        assertThat(service.resolveChat(null, null).config().model()).isEqualTo("openai/whisper-1");
        assertThat(service.resolveChat(null, null).reasoningEffort()).isNull();
    }

    @Test
    @DisplayName("playground effort: requested value wins, otherwise the effective model's default")
    void playgroundEffortResolution() {
        var chat = model("chat", "p", "provider-chat");
        chat.setEnabled(true);
        chat.setChatCapable(true);
        chat.setReasoningEfforts(List.of(AssistantReasoningEffort.low, AssistantReasoningEffort.high));
        chat.setDefaultReasoningEffort(AssistantReasoningEffort.low);
        when(modelDAO.findFirstByIsDefaultTrueAndDeletedFalseOrderByCreatedAtAsc()).thenReturn(Optional.of(chat));
        when(modelDAO.findById("chat")).thenReturn(Optional.of(chat));

        assertThat(service.playgroundEffort("chat", "high")).isEqualTo(AssistantReasoningEffort.high);
        assertThat(service.playgroundEffort("chat", null)).isEqualTo(AssistantReasoningEffort.low);
        assertThat(service.playgroundEffort(null, null)).isEqualTo(AssistantReasoningEffort.low);
    }

    @Test
    @DisplayName("playground effort: environment fallback and disabled models have no default effort")
    void playgroundEffortFallbacks() {
        when(modelDAO.findFirstByIsDefaultTrueAndDeletedFalseOrderByCreatedAtAsc()).thenReturn(Optional.empty());
        assertThat(service.playgroundEffort(null, null)).isNull();

        var off = model("off", "p", "off-chat");
        off.setEnabled(false);
        when(modelDAO.findById("off")).thenReturn(Optional.of(off));
        assertThat(service.playgroundEffort("off", null)).isNull();
    }

    private AssistantModelPO model(String id, String providerId, String name) {
        var po = new AssistantModelPO();
        po.setId(id);
        po.setProviderId(providerId);
        po.setModelName(name);
        return po;
    }

    private AssistantProviderPO provider(String id, String url, String key) {
        var po = new AssistantProviderPO();
        po.setId(id);
        po.setName(id);
        po.setBaseUrl(url);
        po.setApiKey(key);
        return po;
    }

    @Test
    @DisplayName("maskKey keeps only the last four characters")
    void maskKey() {
        assertThat(AssistantConfigService.maskKey("sk-1234567890abcd")).isEqualTo("****abcd");
        assertThat(AssistantConfigService.maskKey("abc")).isEqualTo("****");
        assertThat(AssistantConfigService.maskKey("")).isEmpty();
    }

    @Test
    @DisplayName("behavior settings are isolated between chat and platform scopes")
    void scopedBehaviorSettings() {
        var chatPo = new AssistantSettingsPO();
        chatPo.setId("default");
        chatPo.setSystemPrompt("chat prompt");
        chatPo.setMaxRounds(5);
        chatPo.setTimeoutSeconds(90);
        chatPo.setCommandsEnabled(true);
        chatPo.setMcpEnabled(true);
        when(settingsDAO.findById("default")).thenReturn(Optional.of(chatPo));
        when(settingsDAO.findById("platform")).thenReturn(Optional.empty());

        var chatBehavior = service.behavior("chat");
        assertThat(chatBehavior.systemPrompt()).isEqualTo("chat prompt");
        assertThat(chatBehavior.maxRounds()).isEqualTo(5);
        assertThat(chatBehavior.mcpEnabled()).isTrue();

        var platformBehavior = service.behavior("platform");
        assertThat(platformBehavior.systemPrompt()).isNull();
        assertThat(platformBehavior.maxRounds()).isEqualTo(8);
        assertThat(platformBehavior.mcpEnabled()).isFalse();
        assertThat(platformBehavior.commandsEnabled()).isTrue();

        var createdPlatform = service.loadOrCreateSettings("platform");
        assertThat(createdPlatform.getId()).isEqualTo("platform");
        assertThat(createdPlatform.getMcpEnabled()).isFalse();

        assertThatThrownBy(() -> service.behavior("unknown"))
            .isInstanceOf(DatiException.class);
    }
}
