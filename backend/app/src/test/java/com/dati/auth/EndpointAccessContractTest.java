package com.dati.auth;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.UserPO;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.config.Interceptor.OpenToUsers;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryReference;
import com.dati.semantic.domain.model.AssistantMode;
import com.dati.semantic.domain.model.AssistantTrace;
import com.dati.semantic.domain.service.AssistantChatService.ChatReply;
import com.dati.semantic.domain.service.AssistantConversationService;
import com.dati.semantic.domain.service.AssistantConversationService.StartedTurn;
import com.dati.semantic.domain.service.AssistantConversationService.TurnResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties =
    "spring.datasource.url=jdbc:h2:mem:endpoint-access-contract;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("Endpoint access contract tests")
class EndpointAccessContractTest {

    private static final String AUTH = HttpHeaders.AUTHORIZATION;
    private static final String USER_PASSWORD = "Contract123";
    private static final String NEW_PASSWORD = "Contract456";
    private static final Duration TIMEOUT = Duration.ofMinutes(2);
    private static final String LOGIN = routeKey("POST", "/v1/auth/login");
    private static final Set<String> PASSWORD_CHANGE_ENDPOINTS = Set.of(
        routeKey("GET", "/v1/auth/me"),
        routeKey("PUT", "/v1/auth/password")
    );
    private static final Set<String> EXPECTED_OPEN = Set.of(
        routeKey("GET", "/v1/auth/me"),
        routeKey("GET", "/v1/system/config"),
        routeKey("GET", "/v1/assistant/capabilities"),
        routeKey("GET", "/v1/subjects"),
        routeKey("GET", "/v1/mcp-services"),
        routeKey("GET", "/v1/mcp-services/{id}/personal"),
        routeKey("DELETE", "/v1/mcp-services/{id}/personal/connections/{connectionId}"),
        routeKey("GET", "/v1/auth/api-keys"),
        routeKey("POST", "/v1/auth/api-keys"),
        routeKey("DELETE", "/v1/auth/api-keys/{id}"),
        routeKey("GET", "/v1/assistant/sessions"),
        routeKey("POST", "/v1/assistant/sessions"),
        routeKey("GET", "/v1/assistant/sessions/{id}"),
        routeKey("PATCH", "/v1/assistant/sessions/{id}"),
        routeKey("DELETE", "/v1/assistant/sessions/{id}"),
        routeKey("PUT", "/v1/assistant/messages/{id}/feedback"),
        routeKey("POST", "/v1/assistant/turns/{turnId}/report-gap"),
        routeKey("POST", "/v1/assistant/chat"),
        routeKey("DELETE", "/v1/assistant/sessions/{id}/active-turn"),
        routeKey("POST", "/v1/assistant/sessions/{id}/turns/{turnId}/queries/{queryId}"),
        routeKey("GET", "/v1/subjects/{id}"),
        routeKey("GET", "/v1/subjects/{id}/tables"),
        routeKey("GET", "/v1/subjects/{subjectId}/metrics"),
        routeKey("GET", "/v1/metrics/{id}"),
        routeKey("GET", "/v1/metrics/{id}/join-plan"),
        routeKey("GET", "/v1/subjects/{subjectId}/relations"),
        routeKey("GET", "/v1/subjects/{subjectId}/concepts"),
        routeKey("GET", "/v1/subjects/{subjectId}/concepts/{id}"),
        routeKey("GET", "/v1/subjects/{subjectId}/concept-relations"),
        routeKey("GET", "/v1/subjects/{subjectId}/concept-relations/{id}"),
        routeKey("GET", "/v1/subjects/{subjectId}/terms"),
        routeKey("GET", "/v1/terms/{id}"),
        routeKey("GET", "/v1/subjects/{subjectId}/tables/{tableId}/relation-columns"),
        routeKey("GET", "/v1/data-sources/{datasourceId}/tables/{tableId}"),
        routeKey("GET", "/v1/data-sources/{datasourceId}/tables/{tableId}/columns"),
        routeKey("GET", "/v1/data-sources/{datasourceId}/tables/{tableId}/columns/{columnId}/values"),
        routeKey("PUT", "/v1/auth/password")
    );
    private static final Map<String, RequestShape> SPECIAL_REQUESTS = Map.of(
        routeKey("POST", "/v1/subjects/{subjectId}/metrics/gitops-import"), RequestShape.YAML,
        routeKey("POST", "/v1/subjects/{id}/semantic-workbook/preview"), RequestShape.MULTIPART,
        routeKey("POST", "/v1/subjects/{id}/semantic-workbook/apply"), RequestShape.MULTIPART,
        // The route scan only requests routes present in the runtime mapping; upload endpoints that
        // exist are sent as multipart so a 415 response never masks the 403 assertion.
        routeKey("POST", "/v1/users/import/preview"), RequestShape.MULTIPART,
        routeKey("POST", "/v1/users/import"), RequestShape.MULTIPART
    );

    @Autowired
    private MockMvc http;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Autowired
    private UserRepository users;

    @Autowired
    private ApiKeyService apiKeys;

    @Autowired
    private AssistantConversationService conversations;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private BCryptPasswordEncoder passwordEncoder;

    @AfterEach
    void clearRequestContext() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("The login endpoint is public and is the only route outside the authorisation contract")
    void loginEndpointIsPublic() throws Exception {
        List<Route> routes = v1Routes();
        assertThat(routes).extracting(Route::key).contains(LOGIN);
        assertThat(routes).extracting(Route::key).noneMatch(key -> key.contains("/v1/public/"));
        Route login = routes.stream().filter(route -> route.key().equals(LOGIN)).findFirst().orElseThrow();
        assertThat(login.open()).isFalse();

        Account account = account("contract-login", UserRole.USER, false, false);
        assertThat(account.token()).isNotBlank();
    }

    @Test
    @DisplayName("Open endpoints and @OpenToUsers annotations are exactly the same list")
    void openEndpointsMatchTheContractList() {
        assertThat(EXPECTED_OPEN).hasSize(37);
        List<Route> routes = v1Routes();

        Set<String> annotated = routes.stream().filter(Route::open).map(Route::key)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        assertThat(annotated).containsExactlyInAnyOrderElementsOf(EXPECTED_OPEN);

        Set<String> passwordChangeAllowed = routes.stream()
            .filter(route -> route.openToUsers() != null && route.openToUsers().whilePasswordChangeRequired())
            .map(Route::key)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        assertThat(passwordChangeAllowed).containsExactlyInAnyOrderElementsOf(PASSWORD_CHANGE_ENDPOINTS);
        assertThat(routes.stream().filter(route -> route.key().equals(LOGIN)).findFirst().orElseThrow().open())
            .isFalse();
    }

    @Test
    @DisplayName("Every other /v1 endpoint returns 403 to regular users with a web token and with an sk_ key")
    void remainingEndpointsRejectRegularUsersWithWebAndApiKeyCredentials() throws Exception {
        Account account = account("contract-admin-only", UserRole.USER, false, true);
        List<Route> routes = v1Routes();
        List<Route> adminRoutes = routes.stream()
            .filter(route -> !route.key().equals(LOGIN) && !route.open())
            .toList();
        assertThat(adminRoutes).isNotEmpty();

        List<String> failures = new ArrayList<>();
        for (Route route : adminRoutes) {
            assertCode(route, account.webAuthorization(), "web token", 403, "PM001", failures);
            assertCode(route, account.apiKeyAuthorization(), "sk_ key", 403, "PM001", failures);
        }
        assertThat(failures).as("Endpoints that did not reject a regular user").isEmpty();
    }

    @Test
    @DisplayName("A password-change-required user reaches only the profile and password-change endpoints")
    void passwordChangeRequiredUserOnlyReachesProfileAndPasswordChangeEndpoints() throws Exception {
        Account account = account("contract-must-change", UserRole.USER, true, false);
        List<Route> routes = v1Routes();
        List<Route> blockedOpenRoutes = routes.stream()
            .filter(Route::open)
            .filter(route -> !PASSWORD_CHANGE_ENDPOINTS.contains(route.key()))
            .toList();
        assertThat(blockedOpenRoutes).hasSize(EXPECTED_OPEN.size() - PASSWORD_CHANGE_ENDPOINTS.size());

        List<String> failures = new ArrayList<>();
        for (Route route : blockedOpenRoutes) {
            assertCode(route, account.webAuthorization(), "must-change web token", 403, "AUTH010", failures);
        }
        assertThat(failures).as("Open endpoints that did not require a password change").isEmpty();

        http.perform(get("/v1/auth/me").header(AUTH, account.webAuthorization()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.password_change_required").value(true));

        MvcResult changed = http.perform(put("/v1/auth/password")
                .header(AUTH, account.webAuthorization())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"current_password\":\"%s\",\"new_password\":\"%s\"}"
                    .formatted(USER_PASSWORD, NEW_PASSWORD)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.token").isNotEmpty())
            .andReturn();
        String newToken = JsonUtils.parseJson(changed.getResponse().getContentAsString()).path("token").asText();

        http.perform(get("/v1/auth/me").header(AUTH, "Bearer " + account.token()))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("AUTH002"));
        http.perform(get("/v1/auth/me").header(AUTH, "Bearer " + newToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.password_change_required").value(false));

        Account admin = account("contract-must-change-admin", UserRole.ADMIN, true, false);
        http.perform(get("/v1/users").header(AUTH, admin.webAuthorization()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("AUTH010"));
    }

    @Test
    @DisplayName("A password-change-required sk_ key is blocked outside the whitelist and a must-change administrator reaches /v1/auth/me")
    void passwordChangeRequiredGateCoversApiKeysAndAdministrators() throws Exception {
        Account apiKeyAccount = account("contract-must-change-key", UserRole.USER, true, true);
        http.perform(get("/v1/subjects").header(AUTH, apiKeyAccount.apiKeyAuthorization()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("AUTH010"));
        http.perform(get("/v1/users").header(AUTH, apiKeyAccount.apiKeyAuthorization()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("AUTH010"));

        Account admin = account("contract-must-change-admin-profile", UserRole.ADMIN, true, false);
        http.perform(get("/v1/auth/me").header(AUTH, admin.webAuthorization()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.password_change_required").value(true));
    }

    @Test
    @DisplayName("A denied request leaves no user in the request context for the next request on the same thread")
    void deniedRequestLeavesNoUserInRequestContext() throws Exception {
        Account account = account("contract-context", UserRole.USER, false, false);
        RequestContext.clear();

        http.perform(get("/v1/users/search").header(AUTH, account.webAuthorization()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        assertThat(RequestContext.getUser()).isNull();
        assertThat(RequestContext.clientCall()).isNull();

        http.perform(get("/v1/auth/me"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("AUTH009"));
        assertThat(RequestContext.getUser()).isNull();
        assertThat(RequestContext.clientCall()).isNull();
    }

    @Test
    @DisplayName("Open endpoints address only the caller's own API keys, sessions, messages and turns")
    void openEndpointsOnlyOperateOnTheCallersOwnData() throws Exception {
        Account alice = account("contract-alice", UserRole.USER, false, false);
        Account bob = account("contract-bob", UserRole.USER, false, false);
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);

        // API keys: list, create and delete touch only the caller's keys.
        MvcResult aliceKeyCreated = http.perform(post("/v1/auth/api-keys")
                .header(AUTH, alice.webAuthorization())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"alice contract key\"}"))
            .andExpect(status().isCreated())
            .andReturn();
        String aliceKeyId = JsonUtils.parseJson(aliceKeyCreated.getResponse().getContentAsString()).path("id").asText();
        assertThat(apiKeyIds(alice)).contains(aliceKeyId);
        assertThat(apiKeyIds(bob)).isEmpty();

        http.perform(delete("/v1/auth/api-keys/" + aliceKeyId).header(AUTH, bob.webAuthorization()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("AUTH005"));
        assertThat(apiKeyIds(alice)).contains(aliceKeyId);

        MvcResult bobKeyCreated = http.perform(post("/v1/auth/api-keys")
                .header(AUTH, bob.webAuthorization())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"bob contract key\"}"))
            .andExpect(status().isCreated())
            .andReturn();
        String bobKeyId = JsonUtils.parseJson(bobKeyCreated.getResponse().getContentAsString()).path("id").asText();
        assertThat(apiKeyIds(bob)).containsExactly(bobKeyId);
        assertThat(apiKeyIds(alice)).containsExactly(aliceKeyId);

        // Sessions: Alice owns a session with one answered turn.
        String aliceSessionId = createSession(alice);
        String queryId = "query-" + suffix;
        CompletedTurn aliceTurn = completeTurn(alice, aliceSessionId, queryId, suffix);

        assertThat(sessionIds(bob)).doesNotContain(aliceSessionId);
        assertThat(sessionIds(alice)).contains(aliceSessionId);
        http.perform(get("/v1/assistant/sessions/" + aliceSessionId).header(AUTH, bob.webAuthorization()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CM002"));
        http.perform(get("/v1/assistant/sessions/" + aliceSessionId).header(AUTH, alice.webAuthorization()))
            .andExpect(status().isOk());

        MvcResult bobSessionCreated = http.perform(post("/v1/assistant/sessions")
                .header(AUTH, bob.webAuthorization())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"mode\":\"chat\"}"))
            .andExpect(status().isOk())
            .andReturn();
        String bobSessionId = JsonUtils.parseJson(bobSessionCreated.getResponse().getContentAsString()).path("id").asText();
        http.perform(get("/v1/assistant/sessions/" + bobSessionId).header(AUTH, bob.webAuthorization()))
            .andExpect(status().isOk());
        http.perform(get("/v1/assistant/sessions/" + bobSessionId).header(AUTH, alice.webAuthorization()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CM002"));

        http.perform(patch("/v1/assistant/sessions/" + aliceSessionId)
                .header(AUTH, bob.webAuthorization())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"hijacked\"}"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CM002"));
        assertThat(sessionTitle(alice, aliceSessionId)).isNotEqualTo("hijacked");

        http.perform(delete("/v1/assistant/sessions/" + aliceSessionId).header(AUTH, bob.webAuthorization()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CM002"));
        http.perform(get("/v1/assistant/sessions/" + aliceSessionId).header(AUTH, alice.webAuthorization()))
            .andExpect(status().isOk());

        http.perform(put("/v1/assistant/messages/" + aliceTurn.replyId() + "/feedback")
                .header(AUTH, bob.webAuthorization())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"feedback\":\"UP\"}"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CM002"));
        assertThat(jdbc.queryForObject("select feedback from assistant_message where id = ?",
            String.class, aliceTurn.replyId())).isNull();

        long gapsBefore = jdbc.queryForObject("select count(*) from mcp_qa_log", Long.class);
        http.perform(post("/v1/assistant/turns/" + aliceTurn.turnId() + "/report-gap")
                .header(AUTH, bob.webAuthorization())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"category\":\"OTHER\"}"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CM002"));
        assertThat(jdbc.queryForObject("select count(*) from mcp_qa_log", Long.class)).isEqualTo(gapsBefore);

        long messageCountBefore = messageCount(aliceSessionId);
        http.perform(post("/v1/assistant/chat")
                .header(AUTH, bob.webAuthorization())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"conversation_id\":\"%s\",\"message\":\"hello\"}".formatted(aliceSessionId)))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CM002"));
        assertThat(messageCount(aliceSessionId)).isEqualTo(messageCountBefore);

        // An active turn on another user's session is not cancelled and stays active.
        RequestContext.setUser(alice.user());
        String runningSessionId;
        StartedTurn running;
        try {
            runningSessionId = conversations.create(alice.login(), AssistantMode.chat).id();
            running = conversations.start(alice.login(), runningSessionId, "Running question",
                false, null, null, TIMEOUT);
        } finally {
            RequestContext.clear();
        }
        http.perform(delete("/v1/assistant/sessions/" + runningSessionId + "/active-turn")
                .param("attempt_id", running.attemptId())
                .header(AUTH, bob.webAuthorization()))
            .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select attempt_id from assistant_message where id = ?",
            String.class, running.turnId())).isEqualTo(running.attemptId());

        http.perform(post("/v1/assistant/sessions/" + aliceSessionId + "/turns/" + aliceTurn.turnId()
                + "/queries/" + queryId)
                .header(AUTH, bob.webAuthorization()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CM002"));
    }

    private void assertCode(Route route, String authorization, String identity, int status, String code,
                            List<String> failures) {
        String path = concretePath(route.pattern());
        try {
            MvcResult result = perform(route, path, authorization).andReturn();
            int actualStatus = result.getResponse().getStatus();
            String body = result.getResponse().getContentAsString();
            if (actualStatus != status || !body.contains("\"" + code + "\"")) {
                failures.add(route.key() + " (" + identity + "): expected " + status + " " + code
                    + " but got " + actualStatus + " " + abbreviate(body));
            }
        } catch (Exception error) {
            failures.add(route.key() + " (" + identity + ") threw " + error);
        }
    }

    private ResultActions perform(Route route, String path, String authorization) throws Exception {
        RequestShape shape = SPECIAL_REQUESTS.getOrDefault(route.key(), RequestShape.JSON);
        if (shape == RequestShape.MULTIPART) {
            return http.perform(multipart(path)
                .file(new MockMultipartFile("file", "contract-probe.xlsx",
                    MediaType.APPLICATION_OCTET_STREAM_VALUE, new byte[] {1}))
                .param("preview_token", "contract-probe")
                .header(AUTH, authorization));
        }
        MockHttpServletRequestBuilder request;
        if (shape == RequestShape.YAML) {
            request = switch (route.method()) {
                case POST -> post(path).contentType("application/x-yaml").content("metrics: []\n");
                default -> throw new IllegalStateException("YAML endpoint must use POST: " + route.key());
            };
        } else {
            request = switch (route.method()) {
                case GET -> get(path);
                case POST -> post(path).contentType(MediaType.APPLICATION_JSON).content("{}");
                case PUT -> put(path).contentType(MediaType.APPLICATION_JSON).content("{}");
                case PATCH -> patch(path).contentType(MediaType.APPLICATION_JSON).content("{}");
                case DELETE -> delete(path);
                default -> throw new IllegalStateException("Unsupported endpoint method: " + route.key());
            };
        }
        request.header(AUTH, authorization);
        return http.perform(request);
    }

    private String createSession(Account account) throws Exception {
        MvcResult result = http.perform(post("/v1/assistant/sessions")
                .header(AUTH, account.webAuthorization())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"mode\":\"chat\"}"))
            .andExpect(status().isOk())
            .andReturn();
        return JsonUtils.parseJson(result.getResponse().getContentAsString()).path("id").asText();
    }

    private CompletedTurn completeTurn(Account account, String sessionId, String queryId, String suffix) {
        RequestContext.setUser(account.user());
        try {
            StartedTurn started = conversations.start(account.login(), sessionId, "Ownership question",
                false, null, null, TIMEOUT);
            var artifacts = new AssistantArtifacts(List.of(), List.of(),
                List.of(new QueryReference(queryId, "service-" + suffix, "subject-" + suffix,
                    Map.of("metric", "contract-metric"))));
            var reply = new ChatReply("Ownership answer", List.of(), true, artifacts, AssistantTrace.EMPTY,
                Set.of(), Set.of());
            TurnResult finished = conversations.finish(account.login(), started, reply);
            return new CompletedTurn(finished.turn().id(), finished.turn().replyId());
        } finally {
            RequestContext.clear();
        }
    }

    private List<String> apiKeyIds(Account account) throws Exception {
        MvcResult result = http.perform(get("/v1/auth/api-keys").header(AUTH, account.webAuthorization()))
            .andExpect(status().isOk())
            .andReturn();
        List<String> ids = new ArrayList<>();
        JsonUtils.parseJson(result.getResponse().getContentAsString())
            .forEach(node -> ids.add(node.path("id").asText()));
        return ids;
    }

    private List<String> sessionIds(Account account) throws Exception {
        MvcResult result = http.perform(get("/v1/assistant/sessions").param("mode", "chat")
                .header(AUTH, account.webAuthorization()))
            .andExpect(status().isOk())
            .andReturn();
        List<String> ids = new ArrayList<>();
        JsonUtils.parseJson(result.getResponse().getContentAsString())
            .forEach(node -> ids.add(node.path("id").asText()));
        return ids;
    }

    private String sessionTitle(Account account, String sessionId) throws Exception {
        MvcResult result = http.perform(get("/v1/assistant/sessions/" + sessionId)
                .header(AUTH, account.webAuthorization()))
            .andExpect(status().isOk())
            .andReturn();
        return JsonUtils.parseJson(result.getResponse().getContentAsString())
            .path("conversation").path("title").asText();
    }

    private long messageCount(String sessionId) {
        Long count = jdbc.queryForObject("select count(*) from assistant_message where session_id = ?",
            Long.class, sessionId);
        return count == null ? 0 : count;
    }

    private Account account(String prefix, UserRole role, boolean mustChange, boolean withApiKey) throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String login = prefix + "-" + suffix;
        User user = new User();
        user.setName(login);
        user.setDisplayName(login);
        user.setRole(role);
        user.setPasswordChangeRequired(mustChange);
        UserPO saved = users.save(UserMapper.toUserPO(user, passwordEncoder.encode(USER_PASSWORD)));
        user.setId(saved.getId());
        String token = login(login, USER_PASSWORD);
        String apiKey = withApiKey ? apiKeys.create(saved.getId(), "endpoint access contract", null).plaintext() : null;
        return new Account(user, login, token, apiKey);
    }

    private String login(String name, String password) throws Exception {
        MvcResult result = http.perform(post("/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"local\",\"name\":\"%s\",\"password\":\"%s\"}".formatted(name, password)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.token").isNotEmpty())
            .andReturn();
        return JsonUtils.parseJson(result.getResponse().getContentAsString()).path("token").asText();
    }

    private List<Route> v1Routes() {
        List<Route> routes = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
            RequestMappingInfo info = entry.getKey();
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String pattern : info.getPatternValues()) {
                if (!pattern.startsWith("/v1/") && !pattern.equals("/v1")) {
                    continue;
                }
                if (methods.isEmpty()) {
                    throw new IllegalStateException("No HTTP method declared for " + pattern);
                }
                for (RequestMethod method : methods) {
                    String key = routeKey(method.name(), pattern);
                    if (!keys.add(key)) {
                        throw new IllegalStateException("Duplicate endpoint mapping: " + key);
                    }
                    routes.add(new Route(method, pattern, key, entry.getValue()));
                }
            }
        }
        routes.sort(Comparator.comparing(Route::key));
        return routes;
    }

    private static String routeKey(String method, String pattern) {
        return method + " " + canonical(pattern);
    }

    private static String canonical(String pattern) {
        return pattern.replaceAll("\\{[^/}]+}", "{}");
    }

    private static String concretePath(String pattern) {
        return pattern.replaceAll("\\{[^/}]+}", "contract-probe");
    }

    private static String abbreviate(String body) {
        String compact = body == null ? "" : body.replaceAll("\\s+", " ");
        return compact.length() <= 240 ? compact : compact.substring(0, 240) + "...";
    }

    private enum RequestShape { JSON, YAML, MULTIPART }

    private record Route(RequestMethod method, String pattern, String key, HandlerMethod handler) {
        OpenToUsers openToUsers() {
            return handler.getMethodAnnotation(OpenToUsers.class);
        }

        boolean open() {
            return openToUsers() != null;
        }
    }

    private record Account(User user, String login, String token, String apiKey) {
        String webAuthorization() {
            return "Bearer " + token;
        }

        String apiKeyAuthorization() {
            return "Bearer " + apiKey;
        }
    }

    private record CompletedTurn(String turnId, String replyId) {
    }
}
