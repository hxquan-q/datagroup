package com.dati.mcp;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.po.UserPO;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot.DataScopeDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.PrebuiltToolDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.service.McpPersonalAuthorization;
import com.dati.mcp.domain.service.McpServicePublishService;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.mcp.repository.dao.McpQaLogDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceSnapshotDAO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.repository.po.McpServiceSnapshotPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.repository.dao.ResourceAclDAO;
import com.dati.permission.repository.po.ResourceAclPO;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.service.MetricService;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.search.SemanticSearchEngine;
import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.TEXT_HTML;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;





@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:mcp-personal-oauth;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "dati.mcp.personal.public-origin=https://MCP.EXAMPLE.TEST:443/",
    "dati.network.trusted-proxies=192.0.2.10"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class McpPersonalOAuthHttpTest {
    private static final String ORIGIN = "https://mcp.example.test";
    private static final String CALLBACK = "http://127.0.0.1:43127/callback";
    private static final String VERIFIER = "XiaoaiPersonalMcptestCodeVerifier0123456789-._~";
    private static final String PASSWORD = "Test-Local-Password1!";
    private static final Pattern CSRF_INPUT = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"");
    private static final Pattern FORM_INPUT = Pattern.compile("name=\"request_id\"[^>]*value=\"([^\"]+)\"");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private BCryptPasswordEncoder passwordEncoder;
    @Autowired
    private UserRepository users;
    @Autowired
    private McpServiceDAO services;
    @Autowired
    private McpPersonalAuthorization personal;

    @Autowired
    private McpServiceSnapshotDAO snapshots;
    @Autowired
    private SubjectDAO subjects;
    @Autowired
    private ResourceAclDAO grants;
    @Autowired
    private McpQaLogDAO qaLogs;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MetricService metrics;
    @Autowired private McpServiceService serviceDefinitions;
    @Autowired private McpServicePublishService publisher;

    @MockitoBean
    private SemanticSearchEngine semanticSearch;

    private UserPO user;
    private McpServicePO service;
    private ResourceAclPO grant;

    @BeforeEach
    void createPublishedServiceAndUser() {
        UserPO account = new UserPO();
        account.setName("oauth-" + UUID.randomUUID());
        account.setPassword(passwordEncoder.encode(PASSWORD));
        user = users.saveAndFlush(account);
        SubjectPO subject = new SubjectPO();
        subject.setName("OAuth topic");
        subject.setDatasourceId(UUID.randomUUID().toString());
        subject = subjects.saveAndFlush(subject);

        service = publishedService(subject.getId());
        ResourceAclPO acl = new ResourceAclPO();
        acl.setPrincipalType(PrincipalType.USER);
        acl.setPrincipalId(user.getId());
        acl.setResourceType(ResourceType.SUBJECT);
        acl.setResourceId(subject.getId());
        acl.setPermission(Permission.VIEW);
        grant = grants.saveAndFlush(acl);
    }

    @Test
    void documentsTheExactHttpsResourceAndTrustedIssuer() throws Exception {
        assertThat(personal.publicOrigin()).contains(ORIGIN);
        String path = "/.well-known/oauth-protected-resource/personal/" + service.getCode() + "/mcp";
        mvc.perform(get(path).secure(true))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.resource").value(resource(service)))
            .andExpect(jsonPath("$.authorization_servers[0]").value(ORIGIN));
        mvc.perform(get("/.well-known/oauth-authorization-server").secure(true))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.issuer").value(ORIGIN))
            .andExpect(jsonPath("$.token_endpoint").value(ORIGIN + "/oauth2/token"))
            .andExpect(jsonPath("$.code_challenge_methods_supported[0]").value("S256"))
            .andExpect(jsonPath("$.authorization_response_iss_parameter_supported").value(true));
        mvc.perform(get(path).header("X-Forwarded-Proto", "https").with(request -> {
            request.setRemoteAddr("192.0.2.11");
            return request;
        })).andExpect(status().isForbidden());
        mvc.perform(get(path).header("X-Forwarded-Proto", "https").with(request -> {
            request.setRemoteAddr("192.0.2.10");
            return request;
        })).andExpect(status().isOk());
    }

    @Test
    void issuesOpaqueTokenForOneUserAndServiceAndRevokesItByConnectionId() throws Exception {
        String code = authorize();
        String accessToken = exchange(code, VERIFIER);
        assertThat(accessToken).doesNotContain(".");
        assertThat(personal.authenticate(accessToken, service.getId())).get()
            .extracting(authenticated -> authenticated.getId()).isEqualTo(user.getId());
        assertThat(personal.authenticate(accessToken, publishedService(grant.getResourceId()).getId())).isEmpty();
        var connection = personal.connections(user.getId(), service.getId()).getFirst();
        assertThat(connection.clientName()).isEqualTo("Codex");
        assertThat(connection.createdAt()).isNotNull();
        assertThat(personal.revoke("another-user", service.getId(), connection.id())).isFalse();
        assertThat(personal.revoke(user.getId(), service.getId(), connection.id())).isTrue();
        assertThat(personal.revoke(user.getId(), service.getId(), connection.id())).isFalse();
        assertThat(personal.authenticate(accessToken, service.getId())).isEmpty();
        assertThat(personal.connections(user.getId(), service.getId())).isEmpty();
    }

    @Test
    void staleCredentialsAndDisabledAccountsRejectExistingTokens() throws Exception {
        String accessToken = exchange(authorize(), VERIFIER);
        user.setCredentialVersion(user.getCredentialVersion() + 1);
        user = users.saveAndFlush(user);
        assertThat(personal.authenticate(accessToken, service.getId())).isEmpty();
        String newToken = exchange(authorize(), VERIFIER);
        assertThat(personal.authenticate(newToken, service.getId())).isPresent();
        user.setStatus(UserStatus.DISABLED);
        users.saveAndFlush(user);
        assertThat(personal.authenticate(newToken, service.getId())).isEmpty();
    }

    @Test
    void rejectsMismatchedResourceFixedRedirectAndPlainPkce() throws Exception {
        for (var request : new MockHttpServletRequestBuilder[] {
            authorization(CALLBACK, resource(publishedService(grant.getResourceId())), "S256", challenge()),
            authorization("http://127.0.0.1:43128/callback", resource(service), "S256", challenge()),
            authorization(CALLBACK, resource(service), "plain", VERIFIER)
        }) {
            MvcResult result = mvc.perform(request).andReturn();
            String redirect = result.getResponse().getHeader(HttpHeaders.LOCATION);
            if (redirect == null) {
                assertThat(result.getResponse().getStatus()).isBetween(400, 499);
            } else {
                assertThat(redirect).contains("error=").doesNotContain("code=");
                assertThat(callbackQuery(URI.create(redirect), "iss")).isEqualTo(ORIGIN);
            }
        }
    }

    @Test
    void rejectsWrongVerifierAndCredentialChangesBeforeCodeExchange() throws Exception {
        String code = authorize();
        mvc.perform(token(code, VERIFIER + "x"))
            .andExpect(status().is4xxClientError());
        user.setCredentialVersion(user.getCredentialVersion() + 1);
        users.saveAndFlush(user);
        mvc.perform(token(code, VERIFIER))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_grant"));
    }

    @Test
    void codeCannotBeExchangedTwiceAndRevocationEndpointRevokesOpaqueToken() throws Exception {
        String code = authorize();
        exchange(code, VERIFIER);
        mvc.perform(token(code, VERIFIER)).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_grant"));
        String accessToken = exchange(authorize(), VERIFIER);
        mvc.perform(post("/oauth2/revoke").secure(true).contentType(APPLICATION_FORM_URLENCODED)
                .param("client_id", clientId()).param("token", accessToken))
            .andExpect(status().isOk());
        assertThat(personal.authenticate(accessToken, service.getId())).isEmpty();
    }

    @Test
    void deniesAuthorizationWithoutAnAllowedSubjectAndRechecksAtExchange() throws Exception {
        String code = authorize();
        grants.deleteById(grant.getId());
        URI denied = completeLogin();
        assertThat(callbackQuery(denied, "error")).isEqualTo("access_denied");
        assertThat(callbackQuery(denied, "iss")).isEqualTo(ORIGIN);
        assertThat(callbackQuery(denied, "code")).isNull();
        mvc.perform(token(code, VERIFIER))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_grant"));
    }

    @Test
    void issuedTokenCallsThePersonalEndpointUntilItsThemeGrantIsRevoked() throws Exception {
        String accessToken = exchange(authorize(), VERIFIER);
        String path = "/personal/" + service.getCode() + "/mcp";
        mvc.perform(post(path).secure(true).contentType(APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .header("MCP-Protocol-Version", "2025-11-25")
                .content("""
                    {"jsonrpc":"2.0","id":1,"method":"tools/call","params":{
                      "name":"report_query_session","arguments":{
                        "question":"What was the inventory count?","answer_summary":"Twelve items."
                      }
                    }}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.error").doesNotExist());
        assertThat(qaLogs.findAll()).filteredOn(row -> service.getId().equals(row.getServiceId()))
            .singleElement().satisfies(row -> {
                assertThat(row.getQuestion()).isEqualTo("What was the inventory count?");
                assertThat(row.getAnswerSummary()).isEqualTo("Twelve items.");
            });

        grants.deleteById(grant.getId());
        mvc.perform(post(path).secure(true).contentType(APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .header("MCP-Protocol-Version", "2025-11-25")
                .content("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}"))
            .andExpect(status().isForbidden());
    }

    @Test
    void personalMetricUsesCurrentRowGrantsWithoutRevokingTheTopicOrToken() throws Exception {
        String sourceId = publishRowFilteredMetric();
        String accessToken = exchange(authorize(), VERIFIER);
        String grantId = UUID.randomUUID().toString();
        jdbc.update("""
            insert into user_data_grant (id, user_id, grant_key, grant_value, data_source_id, created_at, updated_at)
            values (?, ?, 'plant', 'NORTH', ?, current_timestamp, current_timestamp)
            """, grantId, user.getId(), sourceId);

        callPersonalMetric(accessToken, Map.of())
            .andExpect(jsonPath("$.result.structuredContent.execution.results[0].rows[0][0]").value(2));
        callPersonalMetric(accessToken, Map.of("plant", "SOUTH"))
            .andExpect(jsonPath("$.result._meta['datagroup/errorCode']").value("ROW_PERMISSION_DENIED"));

        jdbc.update("update user_data_grant set grant_value = 'SOUTH' where id = ?", grantId);
        callPersonalMetric(accessToken, Map.of())
            .andExpect(jsonPath("$.result.structuredContent.execution.results[0].rows[0][0]").value(1));

        jdbc.update("delete from user_data_grant where id = ?", grantId);
        callPersonalMetric(accessToken, Map.of())
            .andExpect(jsonPath("$.result._meta['datagroup/errorCode']").value("ROW_PERMISSION_DENIED"));
    }

    private ResultActions callPersonalMetric(String accessToken, Map<String, ?> arguments) throws Exception {
        return mvc.perform(post("/personal/" + service.getCode() + "/mcp").secure(true).contentType(APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .header("MCP-Protocol-Version", "2025-11-25")
                .content(JsonUtils.toJson(Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/call",
                    "params", Map.of("name", "query_metric",
                        "arguments", Map.of("metric", "inspection_count", "arguments", arguments))))))
            .andExpect(status().isOk());
    }

    private String publishRowFilteredMetric() throws Exception {
        SubjectPO subject = subjects.findById(grant.getResourceId()).orElseThrow();
        String source = subject.getDatasourceId();
        String url = "jdbc:h2:mem:oauth-rows-" + source;
        try (var connection = DriverManager.getConnection(url + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
             var sql = connection.createStatement()) {
            sql.execute("create schema factory");
            sql.execute("create table factory.inspections (id integer primary key, plant_code varchar(12))");
            sql.execute("insert into factory.inspections values (1, 'NORTH'), (2, 'NORTH'), (3, 'SOUTH')");
            sql.execute("create user fixture_reader password ''");
            sql.execute("grant select on factory.inspections to fixture_reader");
        }
        jdbc.update("""
            insert into data_source (id, name, jdbc_url, type, user_name, default_schema, created_at, updated_at)
            values (?, 'Personal query fixture', ?, 'UNKNOWN', 'fixture_reader', 'factory',
                current_timestamp, current_timestamp)
            """, source, url);
        String table = UUID.randomUUID().toString();
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values (?, ?, 'factory', 'inspections', current_timestamp, current_timestamp)
            """, table, source);
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values (?, ?, ?, current_timestamp, current_timestamp)
            """, UUID.randomUUID().toString(), subject.getId(), table);
        jdbc.update("""
            insert into column_info (id, table_id, name, column_type, created_at, updated_at)
            values (?, ?, 'plant_code', 'VARCHAR', current_timestamp, current_timestamp)
            """, UUID.randomUUID().toString(), table);

        User admin = new User();
        admin.setId(user.getId());
        admin.setRole(UserRole.ADMIN);
        RequestContext.setUser(admin);
        try {
            var metric = new Metric();
            metric.setName("Inspection count");
            metric.setCode("inspection_count");
            metric.setDescription("Count inspections by plant.");
            metric.setFactSchema("factory");
            metric.setFactTableName("inspections");
            metric.setMeasureExpression("COUNT(*)");
            metric.setAllowedDimensions(List.of("plant"));
            metric.setDimensionMappings(List.of(new MetricDimension("plant", "factory", "inspections", "plant_code", null)));
            metric.setPermissionDimension("plant");
            metrics.createMetric(subject.getId(), metric);

            var release = new McpService();
            release.setCode("rows-" + source);
            release.setName("Personal row scope");
            release.setCreatedBy(admin.getId());
            var scope = new McpServiceDataScope();
            scope.setScopeType(McpDataScopeType.SUBJECT);
            scope.setReferenceId(subject.getId());
            String id = serviceDefinitions.createMcpService(release, List.of(scope));
            publisher.publish(id, "Publish the row-scoped metric");
            service = services.findById(id).orElseThrow();
            return source;
        } finally {
            RequestContext.clear();
        }
    }


    private String authorize() throws Exception {
        URI callback = completeLogin();
        assertThat(callbackQuery(callback, "iss")).isEqualTo(ORIGIN);
        return Objects.requireNonNull(callbackQuery(callback, "code"));
    }

    private URI completeLogin() throws Exception {
        MvcResult start = mvc.perform(authorization(CALLBACK, resource(service), "S256", challenge()))
            .andExpect(status().is3xxRedirection()).andReturn();
        MockHttpSession session = (MockHttpSession) start.getRequest().getSession(false);
        URI loginUri = URI.create(Objects.requireNonNull(start.getResponse().getRedirectedUrl()));
        assertThat(loginUri.getPath()).isEqualTo("/oauth2/personal/login");
        MvcResult form = mvc.perform(get(loginUri.getPath()).secure(true).session(session))
            .andExpect(status().isOk()).andReturn();
        var csrf = CSRF_INPUT.matcher(form.getResponse().getContentAsString());
        assertThat(csrf.find()).isTrue();
        var formId = FORM_INPUT.matcher(form.getResponse().getContentAsString());
        assertThat(formId.find()).isTrue();
        MvcResult login = mvc.perform(post(loginUri.getPath()).secure(true).session(session)
                .contentType(APPLICATION_FORM_URLENCODED).param("_csrf", csrf.group(1)).param("request_id", formId.group(1))
                .param("username", user.getName()).param("password", PASSWORD))
            .andExpect(status().is3xxRedirection()).andReturn();
        URI resume = URI.create(Objects.requireNonNull(login.getResponse().getRedirectedUrl()));
        MvcResult response = mvc.perform(get(resume).secure(true).session(session).accept(TEXT_HTML))
            .andExpect(status().is3xxRedirection()).andReturn();
        URI callback = URI.create(Objects.requireNonNull(response.getResponse().getRedirectedUrl()));
        assertThat(callback.getScheme() + "://" + callback.getAuthority() + callback.getPath()).isEqualTo(CALLBACK);
        assertThat(callbackQuery(callback, "state")).isEqualTo("test-state");
        return callback;
    }

    private static String callbackQuery(URI callback, String parameter) {
        String value = UriComponentsBuilder.fromUri(callback).build().getQueryParams().getFirst(parameter);
        return value == null ? null : UriUtils.decode(value, StandardCharsets.UTF_8);
    }

    private MockHttpServletRequestBuilder authorization(String redirect, String resource, String method, String proof) {
        return get("/oauth2/authorize").secure(true).accept(TEXT_HTML)
            .queryParam("response_type", "code").queryParam("client_id", clientId())
            .queryParam("redirect_uri", redirect).queryParam("resource", resource)
            .queryParam("code_challenge_method", method).queryParam("code_challenge", proof)
            .queryParam("state", "test-state");
    }

    private MockHttpServletRequestBuilder token(String code, String verifier) {
        return post("/oauth2/token").secure(true).contentType(APPLICATION_FORM_URLENCODED)
            .param("grant_type", "authorization_code").param("client_id", clientId())
            .param("redirect_uri", CALLBACK).param("code_verifier", verifier)
            .param("resource", resource(service)).param("code", code);
    }

    private String exchange(String code, String verifier) throws Exception {
        MvcResult result = mvc.perform(token(code, verifier)).andExpect(status().isOk()).andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.access_token");
    }

    private String clientId() {
        return "xiaoai-codex-" + service.getCode();
    }

    private static String resource(McpServicePO service) {
        return ORIGIN + "/personal/" + service.getCode() + "/mcp";
    }

    private McpServicePO publishedService(String subjectId) {
        McpServicePO candidate = new McpServicePO();
        candidate.setCode("oauth-" + UUID.randomUUID());
        candidate.setName("Personal OAuth");
        candidate.setStatus(McpServiceStatus.PUBLISHED);
        candidate = services.saveAndFlush(candidate);
        SnapshotContent content = new SnapshotContent();
        content.setDataScopes(List.of(new DataScopeDraft(candidate.getId(), McpDataScopeType.SUBJECT, subjectId)));
        content.setPrebuiltTools(List.of(new PrebuiltToolDraft(candidate.getId(), McpToolType.REPORT_QUERY_SESSION,
            true, McpToolType.REPORT_QUERY_SESSION.getDefaultConfig())));
        McpServiceSnapshotPO snapshot = new McpServiceSnapshotPO();
        snapshot.setServiceId(candidate.getId());
        snapshot.setVersionNumber(1);
        snapshot.setSnapshotContent(JsonUtils.toJson(content));
        snapshot = snapshots.saveAndFlush(snapshot);
        candidate.setActiveVersionId(snapshot.getId());
        candidate.setActiveVersionNumber(snapshot.getVersionNumber());
        return services.saveAndFlush(candidate);
    }

    private static String challenge() throws Exception {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(VERIFIER.getBytes(StandardCharsets.US_ASCII)));
    }
}
