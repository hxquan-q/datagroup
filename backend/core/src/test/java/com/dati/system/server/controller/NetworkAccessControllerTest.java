package com.dati.system.server.controller;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.AuthenticationService;
import com.dati.system.domain.service.McpConnectivityProbe;
import com.dati.system.domain.service.NetworkAccessService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(NetworkAccessController.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
class NetworkAccessControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private NetworkAccessService settings;

    @MockitoBean
    private McpConnectivityProbe probe;

    @MockitoBean
    private AuthenticationService authenticationService;

    @BeforeEach
    void setUp() {
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(user(UserRole.USER)));
    }

    @AfterEach
    void clearUser() {
        com.dati.base.RequestContext.clear();
    }

    @Test
    void accessProbeIsRemoved() throws Exception {
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(user(UserRole.ADMIN)));
        mockMvc.perform(get("/v1/system/network-access/access").header(HttpHeaders.AUTHORIZATION, "Bearer test"))
            .andExpect(status().isNotFound());
    }

    @Test
    void rejectsNonAdminBeforeReadingWritingOrProbing() throws Exception {
        mockMvc.perform(get("/v1/system/network-access").header(HttpHeaders.AUTHORIZATION, "Bearer test"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        mockMvc.perform(put("/v1/system/network-access")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"publicBaseUrl":"https://mcp.example.com","accessScope":"PUBLIC"}
                            """))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        mockMvc.perform(post("/v1/system/network-access/check/published-service")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        verifyNoInteractions(settings, probe);
    }

    private static User user(UserRole role) {
        User user = new User();
        user.setId("user-id");
        user.setName("viewer");
        user.setRole(role);
        return user;
    }
}
