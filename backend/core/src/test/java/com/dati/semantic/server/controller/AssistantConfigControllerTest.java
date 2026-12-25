package com.dati.semantic.server.controller;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.AuthenticationService;
import com.dati.base.ClientAddressResolver;
import com.dati.base.RequestContext;
import com.dati.base.exception.GlobalExceptionHandler;
import com.dati.config.Interceptor.AuthInterceptor;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.AssistantReasoningEffort;
import com.dati.semantic.domain.service.AssistantConfigService;
import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.dao.AssistantSettingsDAO;
import com.dati.semantic.repository.po.AssistantModelPO;
import com.dati.semantic.repository.po.AssistantProviderPO;
import com.dati.semantic.repository.po.AssistantSettingsPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AssistantConfigControllerTest {
    private MockMvc mvc;
    private AssistantModelPO model;
    private AssistantModelDAO models;
    private AssistantProviderDAO providers;
    private AssistantConfigService config;
    private AssistantSettingsPO settings;
    private PermissionService permission;
    private AuthenticationService authenticationService;

    @BeforeEach
    void setUp() {
        models = mock(AssistantModelDAO.class);
        providers = mock(AssistantProviderDAO.class);
        var settingsDAO = mock(AssistantSettingsDAO.class);
        permission = mock(PermissionService.class);
        when(permission.isAdmin(any(User.class))).thenReturn(true);
        authenticationService = mock(AuthenticationService.class);
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(user("operator", UserRole.ADMIN)));
        model = new AssistantModelPO();
        model.setId("m1");
        model.setModelName("chat");
        model.setReasoningEfforts(List.of(AssistantReasoningEffort.low));
        model.setDefaultReasoningEffort(AssistantReasoningEffort.low);
        when(models.findById("m1")).thenReturn(Optional.of(model));
        when(models.findByDeletedFalse()).thenReturn(List.of(model));
        when(models.save(any())).thenAnswer(call -> call.getArgument(0));
        settings = new AssistantSettingsPO();
        when(settingsDAO.findById("default")).thenReturn(Optional.of(settings));
        config = spy(new AssistantConfigService(providers, models, settingsDAO, "http://localhost/v1", "", "fallback"));
        mvc = MockMvcBuilders.standaloneSetup(new AssistantConfigController(providers, models, settingsDAO, config, permission))
            .addInterceptors(new AuthInterceptor(authenticationService,
                new ClientAddressResolver(new MockEnvironment())))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @AfterEach
    void clearUser() {
        RequestContext.clear();
    }

    @Test
    void disabledModelCannotReplaceTheDefault() throws Exception {
        model.setEnabled(false);
        var provider = new AssistantProviderPO();
        model.setProviderId("p");
        when(providers.findById("p")).thenReturn(Optional.of(provider));
        mvc.perform(post("/v1/assistant/admin/models/m1/default")).andExpect(status().isBadRequest());
        assertThat(model.getIsDefault()).isFalse();
    }

    @Test
    void disablingAProviderClearsItsModelDefault() throws Exception {
        model.setIsDefault(true);
        when(providers.findById("p")).thenReturn(Optional.of(new AssistantProviderPO()));
        when(providers.save(any())).thenAnswer(call -> call.getArgument(0));
        when(models.findByProviderIdAndDeletedFalse("p")).thenReturn(List.of(model));
        mvc.perform(put("/v1/assistant/admin/providers/p").contentType("application/json")
                .content("{\"enabled\":false}"))
            .andExpect(status().isOk());
        assertThat(model.getIsDefault()).isFalse();
    }

    @Test
    void disablingTheDefaultModelClearsItsDefaultFlag() throws Exception {
        model.setIsDefault(true);
        mvc.perform(patch("/v1/assistant/admin/models/m1").contentType("application/json")
                .content("{\"enabled\":false}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.is_default").value(false));
    }

    @Test
    void addingTheFirstModelToADisabledProviderKeepsItOutOfTheDefaultSlot() throws Exception {
        var provider = new AssistantProviderPO();
        provider.setEnabled(false);
        when(providers.findById("p")).thenReturn(Optional.of(provider));
        when(models.findByDeletedFalse()).thenReturn(List.of());
        mvc.perform(post("/v1/assistant/admin/models").contentType("application/json")
                .content("{\"provider_id\":\"p\",\"model_name\":\"chat\"}"))
            .andExpect(status().isOk());
        var saved = ArgumentCaptor.forClass(AssistantModelPO.class);
        verify(models).save(saved.capture());
        assertThat(saved.getValue().getIsDefault()).isFalse();
    }

    @Test
    void modelPatchValidatesTheResultAndDistinguishesNullFromOmission() throws Exception {
        mvc.perform(patch("/v1/assistant/admin/models/m1").contentType("application/json")
                .content("""
                    {"reasoning_efforts":["medium"]}
                    """))
            .andExpect(status().isBadRequest());
        mvc.perform(patch("/v1/assistant/admin/models/m1").contentType("application/json")
                .content("""
                    {"default_reasoning_effort":"invalid"}
                    """))
            .andExpect(status().isBadRequest());
        assertThat(model.getReasoningEfforts()).containsExactly(AssistantReasoningEffort.low);
        mvc.perform(patch("/v1/assistant/admin/models/m1").contentType("application/json")
                .content("""
                    {"reasoning_efforts":["medium","high","medium"],"default_reasoning_effort":"high"}
                    """))
            .andExpect(status().isOk()).andExpect(jsonPath("$.reasoning_efforts.length()").value(2))
            .andExpect(jsonPath("$.default_reasoning_effort").value("high"));
        mvc.perform(patch("/v1/assistant/admin/models/m1").contentType("application/json")
                .content("""
                    {"enabled":false}
                    """))
            .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false))
            .andExpect(jsonPath("$.default_reasoning_effort").value("high"));
        mvc.perform(patch("/v1/assistant/admin/models/m1").contentType("application/json")
                .content("""
                    {"enabled":true,"reasoning_efforts":[],"default_reasoning_effort":null}
                    """))
            .andExpect(status().isOk()).andExpect(jsonPath("$.reasoning_efforts").isEmpty())
            .andExpect(jsonPath("$.chat_capable").value(true));
        assertThat(model.getDefaultReasoningEffort()).isNull();
        var provider = new AssistantProviderPO();
        provider.setId(model.getProviderId());
        provider.setEnabled(false);
        when(providers.findById(model.getProviderId())).thenReturn(Optional.of(provider));
        mvc.perform(post("/v1/assistant/admin/models/m1/default")).andExpect(status().isBadRequest());
        provider.setEnabled(true);
        mvc.perform(post("/v1/assistant/admin/models/m1/default")).andExpect(status().isOk());
        assertThat(model.getIsDefault()).isTrue();
    }

    @Test
    void providerDiscoveryDoesNotConfirmModelsOrChooseADefault() throws Exception {
        var provider = new AssistantProviderPO();
        provider.setId("p");
        provider.setBaseUrl("http://provider.example/v1");
        when(providers.findById("p")).thenReturn(Optional.of(provider));
        doReturn(List.of("gpt-4o-mini-tts", "openai/whisper-1")).when(config).fetchRemoteModels(provider.getBaseUrl(), null);
        mvc.perform(post("/v1/assistant/admin/providers/p/test")).andExpect(status().isOk());
        var saved = ArgumentCaptor.forClass(AssistantModelPO.class);
        verify(models, times(2)).save(saved.capture());
        assertThat(saved.getAllValues()).allSatisfy(discovered -> {
            assertThat(discovered.getChatCapable()).isNull();
            assertThat(discovered.getIsDefault()).isFalse();
        });
    }

    @Test
    void missingFlagsDefaultTrueAndOldSettingsPutPreservesBothFlags() throws Exception {
        mvc.perform(get("/v1/assistant/admin/settings"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.commands_enabled").value(true)).andExpect(jsonPath("$.mcp_enabled").value(true));
        mvc.perform(put("/v1/assistant/admin/settings").contentType("application/json")
                .content("""
                    {"commands_enabled":false,"mcp_enabled":false}
                    """))
            .andExpect(status().isOk());
        mvc.perform(put("/v1/assistant/admin/settings").contentType("application/json")
                .content("""
                    {"system_prompt":"prompt","timeout_seconds":100}
                    """))
            .andExpect(status().isOk());
        mvc.perform(get("/v1/assistant/admin/settings"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.commands_enabled").value(false)).andExpect(jsonPath("$.mcp_enabled").value(false))
            .andExpect(jsonPath("$.system_prompt").value("prompt"));
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(user("viewer", UserRole.USER)));
        mvc.perform(patch("/v1/assistant/admin/models/m1").contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());
        mvc.perform(put("/v1/assistant/admin/settings").contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());
    }

    private static User user(String name, UserRole role) {
        User user = new User();
        user.setId(name + "-id");
        user.setName(name);
        user.setRole(role);
        return user;
    }
}
