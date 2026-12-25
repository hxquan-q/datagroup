package com.dati.auth;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.LoginName;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.UserPO;
import com.dati.semantic.search.SemanticSearchEngine;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end checks for authentication semantics that depend on the whole web stack:
 * the interceptor must produce the unified {@code ErrorResponse} body, and usernames
 * must be loginable regardless of casing.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:authentication-error-response;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("Authentication error response tests")
class AuthenticationErrorResponseTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SemanticSearchEngine semanticIndexService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ApiKeyService apiKeyService;

    @Autowired
    private org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder passwordEncoder;

    @Test
    @DisplayName("Invalid bearer token should return 401 with AUTH002 JSON body and Bearer challenge")
    void invalidToken_shouldReturnAuth002Body() throws Exception {
        mockMvc.perform(get("/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer not.a.jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.code").value("AUTH002"))
                .andExpect(jsonPath("$.message").value("Token invalid or expired"));
    }

    @Test
    @DisplayName("Missing credentials should return 401 with AUTH009 JSON body")
    void missingToken_shouldReturnAuth009Body() throws Exception {
        mockMvc.perform(get("/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.code").value("AUTH009"))
                .andExpect(jsonPath("$.message").value("Authentication token is required"));
    }

    @Test
    @DisplayName("Usernames should be loginable regardless of casing")
    void login_caseInsensitiveUsername() throws Exception {
        String name = "qa-ci-" + UUID.randomUUID().toString().substring(0, 8);
        String password = "QaTest123456";

        User user = new User();
        user.setName(LoginName.normalize(name));
        user.setDisplayName("QA");
        userRepository.save(UserMapper.toUserPO(user, passwordEncoder.encode(password)));

        MvcResult login = mockMvc.perform(post("/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type": "local", "name": "%s", "password": "%s"}
                                """.formatted("  " + name.toUpperCase() + " ", password)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();

        String token = JsonPath.read(login.getResponse().getContentAsString(), "$.token");

        mockMvc.perform(get("/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.admin").doesNotExist());
    }

    @Test
    @DisplayName("Me returns the current display name and role stored in the database")
    void me_shouldReturnCurrentStoredNameAndRole() throws Exception {
        String name = "qa-me-" + UUID.randomUUID().toString().substring(0, 8);
        String password = "QaTest123456";
        User user = new User();
        user.setName(LoginName.normalize(name));
        user.setDisplayName("Old Name");
        userRepository.save(UserMapper.toUserPO(user, passwordEncoder.encode(password)));
        String token = login(name, password);

        mockMvc.perform(get("/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.display_name").value("Old Name"))
                .andExpect(jsonPath("$.role").value("USER"));

        UserPO stored = userRepository.findByName(name).orElseThrow();
        stored.setDisplayName("New Name");
        stored.setRole(UserRole.ADMIN);
        userRepository.saveAndFlush(stored);

        mockMvc.perform(get("/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.display_name").value("New Name"))
                .andExpect(jsonPath("$.role").value("ADMIN"));
    }

    @Test
    @DisplayName("Disabling an account rejects the next web-token and API-key request")
    void disabledAccount_shouldRejectNextRequests() throws Exception {
        String name = "qa-disabled-" + UUID.randomUUID().toString().substring(0, 8);
        String password = "QaTest123456";
        User user = new User();
        user.setName(LoginName.normalize(name));
        user.setDisplayName("Disabled Later");
        UserPO saved = userRepository.save(UserMapper.toUserPO(user, passwordEncoder.encode(password)));
        String token = login(name, password);
        String apiKey = "Bearer " + apiKeyService.create(saved.getId(), "disable test", null).plaintext();

        mockMvc.perform(get("/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/v1/auth/me").header(HttpHeaders.AUTHORIZATION, apiKey))
                .andExpect(status().isOk());

        saved.setStatus(UserStatus.DISABLED);
        userRepository.saveAndFlush(saved);

        mockMvc.perform(get("/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH002"));
        mockMvc.perform(get("/v1/auth/me").header(HttpHeaders.AUTHORIZATION, apiKey))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH002"));
    }

    @Test
    @DisplayName("MCP endpoint should answer unauthenticated event-stream clients with a 401 JSON-RPC error")
    void mcpEndpoint_withoutToken_shouldReturn401Json() throws Exception {
        mockMvc.perform(post("/demo/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.error.message").value("Missing or invalid service access key"));
    }

    private String login(String name, String password) throws Exception {
        MvcResult login = mockMvc.perform(post("/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type": "local", "name": "%s", "password": "%s"}
                                """.formatted(name, password)))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(login.getResponse().getContentAsString(), "$.token");
    }

}
