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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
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
                .andExpect(jsonPath("$.password_change_required").value(false))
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
    @DisplayName("Bumping the stored credential version rejects old tokens and the next login succeeds")
    void credentialVersionChange_shouldInvalidateOldToken() throws Exception {
        String name = "qa-version-" + UUID.randomUUID().toString().substring(0, 8);
        String password = "QaTest123456";
        User user = new User();
        user.setName(LoginName.normalize(name));
        user.setDisplayName("Versioned");
        userRepository.save(UserMapper.toUserPO(user, passwordEncoder.encode(password)));

        String oldToken = login(name, password);
        UserPO stored = userRepository.findByName(name).orElseThrow();
        stored.setCredentialVersion(stored.getCredentialVersion() + 1);
        userRepository.saveAndFlush(stored);

        mockMvc.perform(get("/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + oldToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH002"));

        String newToken = login(name, password);
        mockMvc.perform(get("/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + newToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(name));
    }

    @Test
    @DisplayName("Login logs record all five outcomes with the direct client address and are admin-only")
    void loginLogs_shouldRecordAllOutcomesWithResolvedAddress() throws Exception {
        String adminName = "qa-log-admin-" + UUID.randomUUID().toString().substring(0, 8);
        String adminPassword = "QaTest123456";
        User admin = new User();
        admin.setName(LoginName.normalize(adminName));
        admin.setDisplayName("Log Admin");
        admin.setRole(UserRole.ADMIN);
        userRepository.save(UserMapper.toUserPO(admin, passwordEncoder.encode(adminPassword)));

        String userName = "qa-log-user-" + UUID.randomUUID().toString().substring(0, 8);
        String userPassword = "QaTest123456";
        User user = new User();
        user.setName(LoginName.normalize(userName));
        user.setDisplayName("Log User");
        userRepository.save(UserMapper.toUserPO(user, passwordEncoder.encode(userPassword)));

        String adminToken = login(adminName, adminPassword);
        String remote = "203.0.113.10";
        String agent = "QA-Agent/1.0";
        String unknownName = "qa-log-unknown-" + UUID.randomUUID().toString().substring(0, 8);

        MvcResult userLogin = attemptLogin("local", userName, userPassword, remote, agent, "198.51.100.77")
                .andExpect(status().isOk())
                .andReturn();
        String userToken = JsonPath.read(userLogin.getResponse().getContentAsString(), "$.token");

        mockMvc.perform(get("/v1/login-logs").header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));

        attemptLogin("local", userName, "WrongPassword1", remote, agent, null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH001"));

        UserPO stored = userRepository.findByName(userName).orElseThrow();
        stored.setStatus(UserStatus.DISABLED);
        userRepository.saveAndFlush(stored);
        attemptLogin("local", userName, userPassword, remote, agent, null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH001"));

        stored = userRepository.findByName(userName).orElseThrow();
        stored.setStatus(UserStatus.ACTIVE);
        stored.setLockedUntil(Instant.now().plus(1, ChronoUnit.HOURS));
        userRepository.saveAndFlush(stored);
        attemptLogin("local", userName, userPassword, remote, agent, null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH001"));

        attemptLogin("local", unknownName, userPassword, remote, agent, null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH001"));

        MvcResult logs = mockMvc.perform(get("/v1/login-logs")
                        .param("keyword", userName)
                        .param("size", "20")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn();
        String body = logs.getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(body, "$.data[*].result"))
                .containsExactlyInAnyOrder("SUCCESS", "BAD_PASSWORD", "DISABLED", "LOCKED");
        assertThat(JsonPath.<List<String>>read(body, "$.data[*].client_ip")).containsOnly(remote);
        assertThat(JsonPath.<List<String>>read(body, "$.data[*].peer_ip")).containsOnly(remote);
        assertThat(JsonPath.<List<String>>read(body, "$.data[*].user_agent")).containsOnly(agent);
        assertThat(JsonPath.<List<String>>read(body, "$.data[*].login_name")).containsOnly(userName);
        assertThat(JsonPath.<Integer>read(body, "$.total")).isEqualTo(4);

        MvcResult filtered = mockMvc.perform(get("/v1/login-logs")
                        .param("keyword", userName)
                        .param("result", "BAD_PASSWORD")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(JsonPath.<List<String>>read(filtered.getResponse().getContentAsString(), "$.data[*].result"))
                .containsExactly("BAD_PASSWORD");

        MvcResult firstPage = mockMvc.perform(get("/v1/login-logs")
                        .param("keyword", userName)
                        .param("page", "1")
                        .param("size", "2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(JsonPath.<List<String>>read(firstPage.getResponse().getContentAsString(), "$.data[*].result"))
                .hasSize(2);
        assertThat(JsonPath.<Integer>read(firstPage.getResponse().getContentAsString(), "$.total")).isEqualTo(4);

        MvcResult outOfRange = mockMvc.perform(get("/v1/login-logs")
                        .param("keyword", userName)
                        .param("from", Instant.now().plus(1, ChronoUnit.HOURS).toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(JsonPath.<List<String>>read(outOfRange.getResponse().getContentAsString(), "$.data[*].result"))
                .isEmpty();

        MvcResult unknownLogs = mockMvc.perform(get("/v1/login-logs")
                        .param("keyword", unknownName)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn();
        String unknownBody = unknownLogs.getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(unknownBody, "$.data[*].result"))
                .containsExactly("UNKNOWN_USER");
        assertThat(JsonPath.<List<String>>read(unknownBody, "$.data[*].client_ip"))
                .containsExactly(remote);
        assertThat(JsonPath.<List<String>>read(unknownBody, "$.data[*].user_agent"))
                .containsExactly(agent);
    }

    @Test
    @DisplayName("Login names longer than 64 characters are rejected before lookup")
    void loginNameTooLong_shouldBeRejected() throws Exception {
        mockMvc.perform(post("/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type": "local", "name": "%s", "password": "QaTest123456"}
                                """.formatted("a".repeat(65))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));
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

    private ResultActions attemptLogin(String type, String name, String password, String remoteAddr,
                                       String userAgent, String forwardedFor) throws Exception {
        MockHttpServletRequestBuilder request = post("/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"type": "%s", "name": "%s", "password": "%s"}
                        """.formatted(type, name, password))
                .header(HttpHeaders.USER_AGENT, userAgent)
                .with(req -> {
                    req.setRemoteAddr(remoteAddr);
                    return req;
                });
        if (forwardedFor != null) {
            request = request.header("X-Forwarded-For", forwardedFor);
        }
        return mockMvc.perform(request);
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
