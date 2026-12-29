package com.dati.mcp.server.endpoint;

import com.dati.TestFixtures;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.AuthenticationService;
import com.dati.base.EncryptionUtils;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.service.McpActiveSnapshotCache;
import com.dati.mcp.domain.service.McpPersonalAuthorization;
import com.dati.mcp.domain.service.McpUsageCollector;
import com.dati.mcp.domain.service.PublishedToolDispatcher;
import com.dati.mcp.domain.service.ToolParameterBinder;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceSnapshotDAO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.server.resolver.SnapshotToolResolver;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(McpEndpointController.class)
@Import({McpEndpointService.class, McpActiveSnapshotCache.class, McpClientRegistry.class,
    PublishedToolDispatcher.class, SnapshotToolResolver.class, ToolParameterBinder.class})
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
@TestPropertySource(properties = {
    "dati.mcp.allowed-origins=https://trusted.example.com",
    "dati.network.trusted-proxies=192.0.2.10"
})
@DisplayName("McpEndpointController integration tests")
class McpEndpointControllerTest {

    private static final String TOOLS_LIST = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";
    private static final String SERVICE_AUTH = "Bearer " + TestFixtures.TEST_MCP_SERVICE_KEY;
    private static final String PERSONAL_PATH = "/personal/test-mcp-service/mcp";
    private static final String PERSONAL_AUTH = "Bearer test-personal-token";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private McpActiveSnapshotCache activeSnapshotCache;

    @MockitoBean
    private McpServiceDAO mcpServiceDAO;

    @MockitoBean
    private McpServiceSnapshotDAO snapshotDAO;

    @MockitoBean
    private AuthenticationService authenticationService;

    @MockitoBean
    private McpProtocolHandler protocolHandler;

    @MockitoBean
    private McpUsageCollector usageCollector;

    @MockitoBean
    private McpPersonalAuthorization personalAuthorization;

    @MockitoBean
    private PermissionService permissions;

    private McpServicePO service;

    @BeforeEach
    void setUp() {
        service = TestFixtures.createTestMcpServicePO();
        service.setStatus(McpServiceStatus.PUBLISHED);
        service.setActiveVersionId("snapshot-001");
        service.setActiveVersionNumber(1);
        activeSnapshotCache.onSnapshotPublished(new com.dati.mcp.domain.service.SnapshotPublishedEvent(
            service.getId(), service.getActiveVersionId(), 1, java.util.Set.of()));
        when(mcpServiceDAO.findByCode("test-mcp-service")).thenReturn(Optional.of(service));
        when(snapshotDAO.findById("snapshot-001"))
            .thenReturn(Optional.of(TestFixtures.createTestSnapshotPO()));
        when(protocolHandler.handle(any(), any(), any())).thenReturn(
            McpSchema.JSONRPCResponse.result(1, java.util.Map.of("tools", java.util.List.of())));
    }

    private static MockHttpServletRequestBuilder toolsList(String code) {
        return post("/" + code + "/mcp")
            .header("MCP-Protocol-Version", "2025-11-25")
            .contentType(MediaType.APPLICATION_JSON)
            .content(TOOLS_LIST);
    }

    private static MockHttpServletRequestBuilder personalToolsList() {
        return post(PERSONAL_PATH)
            .header("MCP-Protocol-Version", "2025-11-25")
            .contentType(MediaType.APPLICATION_JSON)
            .content(TOOLS_LIST);
    }

    private User allowPersonalUser() {
        var user = new User();
        user.setId("user-1");
        when(personalAuthorization.authenticate("test-personal-token", service.getId()))
            .thenReturn(Optional.of(user));
        return user;
    }

    private void publishSubjectSnapshot(User user) {
        var content = TestFixtures.createTestSnapshotContent();
        content.setDataScopes(List.of(new McpServiceSnapshot.DataScopeDraft(service.getId(),
            McpDataScopeType.SUBJECT, "subject-1")));
        var snapshot = TestFixtures.createTestSnapshotPO();
        snapshot.setSnapshotContent(JsonUtils.toJson(content));
        when(snapshotDAO.findById("snapshot-001")).thenReturn(Optional.of(snapshot));
        when(permissions.canSubject("subject-1", Permission.VIEW)).thenAnswer(invocation -> {
            assertThat(RequestContext.getUser()).isSameAs(user);
            assertThat(RequestContext.isPersonalMcpCall()).isTrue();
            assertThat(RequestContext.isServiceKeyCall()).isFalse();
            return true;
        });
    }

    @Test
    void personalRoutesChallengeBeforeRevealingServiceState() throws Exception {
        service.setStatus(McpServiceStatus.DISABLED);
        when(personalAuthorization.publicOrigin()).thenReturn(Optional.of("https://mcp.example.test"));
        String challenge = "Bearer resource_metadata=\"https://mcp.example.test"
            + "/.well-known/oauth-protected-resource/personal/test-mcp-service/mcp\"";

        mockMvc.perform(post(PERSONAL_PATH).content("malformed body"))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("WWW-Authenticate", challenge));
        mockMvc.perform(get(PERSONAL_PATH).header("Authorization", SERVICE_AUTH))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("WWW-Authenticate", challenge));
        mockMvc.perform(get("/personal/unknown/mcp").header("Authorization", PERSONAL_AUTH))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.message").value("Missing or invalid personal access token"));
        var other = TestFixtures.createTestMcpServicePO();
        other.setId("other-service");
        when(mcpServiceDAO.findByCode("other-service")).thenReturn(Optional.of(other));
        mockMvc.perform(get("/personal/other-service/mcp").header("Authorization", PERSONAL_AUTH))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.message").value("Missing or invalid personal access token"));
        verify(personalAuthorization).authenticate("test-personal-token", "other-service");
        mockMvc.perform(toolsList("test-mcp-service").header("Authorization", PERSONAL_AUTH))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("WWW-Authenticate", "Bearer"));
        verifyNoInteractions(snapshotDAO, permissions);
    }

    @Test
    void personalChallengeUsesBareBearerWithoutPublicOrigin() throws Exception {
        mockMvc.perform(get(PERSONAL_PATH))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("WWW-Authenticate", "Bearer"));
    }

    @Test
    void personalRoutesApplyPublishedServiceRestrictionsAndClearCaller() throws Exception {
        User user = allowPersonalUser();
        publishSubjectSnapshot(user);
        service.setStatus(McpServiceStatus.DISABLED);
        mockMvc.perform(get(PERSONAL_PATH).header("Authorization", PERSONAL_AUTH))
            .andExpect(status().isServiceUnavailable());
        service.setStatus(McpServiceStatus.PUBLISHED);
        service.setIpAllowlist("192.0.2.0/24");
        mockMvc.perform(from(personalToolsList(), "203.0.113.1").header("Authorization", PERSONAL_AUTH))
            .andExpect(status().isForbidden());
        mockMvc.perform(from(get(PERSONAL_PATH), "192.0.2.50").header("Authorization", PERSONAL_AUTH)
                .header("Origin", "https://untrusted.example.test"))
            .andExpect(status().isForbidden());
        mockMvc.perform(from(post(PERSONAL_PATH), "192.0.2.50").header("Authorization", PERSONAL_AUTH)
                .header("MCP-Protocol-Version", "2024-11-05").content(TOOLS_LIST))
            .andExpect(status().isBadRequest());
        mockMvc.perform(from(get(PERSONAL_PATH), "192.0.2.50").header("Authorization", PERSONAL_AUTH))
            .andExpect(status().isMethodNotAllowed())
            .andExpect(header().string("Allow", "POST"));
        when(protocolHandler.handle(any(), any(), any(), any())).thenAnswer(invocation -> {
            assertThat(RequestContext.getUser()).isSameAs(user);
            assertThat(RequestContext.isPersonalMcpCall()).isTrue();
            throw new IllegalStateException("dispatch failed");
        });
        mockMvc.perform(from(personalToolsList(), "192.0.2.50").header("Authorization", PERSONAL_AUTH))
            .andExpect(status().isBadRequest());
        assertThat(RequestContext.getUser()).isNull();
        assertThat(RequestContext.isPersonalMcpCall()).isFalse();
        verify(snapshotDAO).findById("snapshot-001");
    }

    @Test
    void personalAccessRechecksSubjectPermissionAgainstTheActiveSnapshot() throws Exception {
        publishSubjectSnapshot(allowPersonalUser());
        when(protocolHandler.handle(any(), any(), any(), any())).thenReturn(
            McpSchema.JSONRPCResponse.result(1, java.util.Map.of("tools", List.of())));
        mockMvc.perform(personalToolsList().header("Authorization", PERSONAL_AUTH))
            .andExpect(status().isOk());

        doReturn(false).when(permissions).canSubject("subject-1", Permission.VIEW);
        mockMvc.perform(personalToolsList().header("Authorization", PERSONAL_AUTH))
            .andExpect(status().isForbidden())
            .andExpect(header().doesNotExist("WWW-Authenticate"));
        verify(protocolHandler).handle(eq(service), any(), any(), any());
        assertThat(RequestContext.getUser()).isNull();
    }

    @Test
    void personalAdminCannotEnterADataSourceOnlyService() throws Exception {
        allowPersonalUser().setRole(UserRole.ADMIN);

        mockMvc.perform(personalToolsList().header("Authorization", PERSONAL_AUTH))
            .andExpect(status().isForbidden());

        verify(protocolHandler, never()).handle(any(), any(), any(), any());
    }

    private static MockHttpServletRequestBuilder from(MockHttpServletRequestBuilder request, String remoteAddress) {
        return request.with(servletRequest -> {
            servletRequest.setRemoteAddr(remoteAddress);
            return servletRequest;
        });
    }

    @Test
    @DisplayName("POST /{code}/mcp responds to tools/list with snapshot tools")
    void toolsList() throws Exception {
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("tools/list", 1, java.util.Map.of());
        mockMvc.perform(post("/test-mcp-service/mcp")
                .header("MCP-Protocol-Version", "2025-11-25")
                .header("Accept", "application/json, text/event-stream")
                .header("Authorization", SERVICE_AUTH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(McpJsonDefaults.getMapper().writeValueAsString(req)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.result.tools").isArray());
    }

    @Test
    @DisplayName("the dispatch runs as a service-key call and leaves no mark on the thread afterwards")
    void dispatchIsMarkedAsServiceKeyCallOnlyWhileItRuns() throws Exception {
        var marks = new java.util.ArrayList<Boolean>();
        when(protocolHandler.handle(any(), any(), any()))
            .thenAnswer(invocation -> {
                marks.add(RequestContext.isServiceKeyCall());
                return McpSchema.JSONRPCResponse.result(1, java.util.Map.of("tools", java.util.List.of()));
            })
            .thenAnswer(invocation -> {
                marks.add(RequestContext.isServiceKeyCall());
                throw new IllegalStateException("dispatch failed");
            });
        var request = toolsList("test-mcp-service").header("Authorization", SERVICE_AUTH);

        mockMvc.perform(request).andExpect(status().isOk());
        assertThat(RequestContext.isServiceKeyCall()).isFalse();
        mockMvc.perform(request).andExpect(status().isBadRequest());
        assertThat(RequestContext.isServiceKeyCall()).isFalse();

        assertThat(marks).containsExactly(true, true);
    }

    @Test
    @DisplayName("the Bearer scheme name is matched case-insensitively")
    void bearerSchemeIgnoresCase() throws Exception {
        mockMvc.perform(toolsList("test-mcp-service")
                .header("Authorization", "bearer " + TestFixtures.TEST_MCP_SERVICE_KEY))
            .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Reuses an active snapshot across requests")
    void reusesActiveSnapshot() throws Exception {
        var request = toolsList("test-mcp-service").header("Authorization", SERVICE_AUTH);

        mockMvc.perform(request).andExpect(status().isOk());
        mockMvc.perform(request).andExpect(status().isOk());
        verify(snapshotDAO).findById("snapshot-001");
        verify(protocolHandler, times(2)).handle(any(), any(), any());
    }

    @Test
    @DisplayName("missing Authorization returns 401 with a Bearer challenge and JSON-RPC error body")
    void missingKey() throws Exception {
        mockMvc.perform(toolsList("test-mcp-service"))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("WWW-Authenticate", "Bearer"))
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.id").value(1))
            .andExpect(jsonPath("$.error.message").isString());
        verify(protocolHandler, never()).handle(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bearer mcp_wrong", "Basic " + TestFixtures.TEST_MCP_SERVICE_KEY,
        TestFixtures.TEST_MCP_SERVICE_KEY, "Bearer "})
    @DisplayName("a wrong key or a non-Bearer header returns 401")
    void wrongKey(String authorization) throws Exception {
        mockMvc.perform(toolsList("test-mcp-service").header("Authorization", authorization))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("WWW-Authenticate", "Bearer"));
        verify(protocolHandler, never()).handle(any(), any(), any());
    }

    @Test
    @DisplayName("unknown code returns 401 like a wrong key, so codes cannot be probed")
    void unknownCode() throws Exception {
        when(mcpServiceDAO.findByCode("ghost")).thenReturn(Optional.empty());
        mockMvc.perform(toolsList("ghost").header("Authorization", SERVICE_AUTH))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("WWW-Authenticate", "Bearer"));
    }

    @Test
    @DisplayName("another service's key is rejected")
    void otherServiceKeyRejected() throws Exception {
        var other = TestFixtures.createTestMcpServicePO();
        other.setId("other-service");
        other.setCode("other-service");
        other.setAccessKey(EncryptionUtils.encrypt("mcp_otherServiceKey"));
        when(mcpServiceDAO.findByCode("other-service")).thenReturn(Optional.of(other));

        mockMvc.perform(toolsList("test-mcp-service").header("Authorization", "Bearer mcp_otherServiceKey"))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(toolsList("other-service").header("Authorization", SERVICE_AUTH))
            .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("user credentials are not consulted: a valid user token is rejected")
    void userCredentialRejected() throws Exception {
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(new User()));
        mockMvc.perform(toolsList("test-mcp-service").header("Authorization", "Bearer user.jwt.token"))
            .andExpect(status().isUnauthorized());
        verifyNoInteractions(authenticationService);
    }

    @Test
    @DisplayName("a user credential cannot reach MCP tool execution")
    void userCredentialCannotReachToolExecution() throws Exception {
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(new User()));
        mockMvc.perform(post("/test-mcp-service/mcp")
                .header("MCP-Protocol-Version", "2025-11-25")
                .header("Authorization", "Bearer user.jwt.token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"query_metric\",\"arguments\":{}}}"))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("WWW-Authenticate", "Bearer"));
        verifyNoInteractions(authenticationService, protocolHandler, usageCollector);
    }

    @Test
    @DisplayName("a service without a stored key accepts no request")
    void serviceWithoutKey() throws Exception {
        service.setAccessKey(null);
        mockMvc.perform(toolsList("test-mcp-service").header("Authorization", SERVICE_AUTH))
            .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("a request without a body and without a key returns 401")
    void emptyBodyWithoutKey() throws Exception {
        mockMvc.perform(post("/test-mcp-service/mcp"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("DRAFT service returns 404 to a valid key")
    void draftService() throws Exception {
        service.setStatus(McpServiceStatus.DRAFT);
        mockMvc.perform(toolsList("test-mcp-service").header("Authorization", SERVICE_AUTH))
            .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("DISABLED service returns 503 with JSON-RPC error body")
    void disabledService() throws Exception {
        service.setStatus(McpServiceStatus.DISABLED);
        mockMvc.perform(toolsList("test-mcp-service").header("Authorization", SERVICE_AUTH))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.error").exists());
    }

    @Test
    @DisplayName("IP allowlist admits peers inside a listed address or CIDR block")
    void allowlistAdmitsListedPeers() throws Exception {
        service.setIpAllowlist("10.0.0.0/8\n192.168.1.7\n2001:db8::/32");
        for (String peer : java.util.List.of("10.20.30.40", "192.168.1.7", "2001:db8:0:0:0:0:0:1")) {
            mockMvc.perform(from(toolsList("test-mcp-service").header("Authorization", SERVICE_AUTH), peer))
                .andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("IP allowlist rejects other peers with 403, ignoring X-Forwarded-For")
    void allowlistRejectsOtherPeers() throws Exception {
        service.setIpAllowlist("10.0.0.0/8\n192.168.1.7");
        mockMvc.perform(from(toolsList("test-mcp-service").header("Authorization", SERVICE_AUTH), "192.168.1.8"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.message").value("Client address is not allowed"));
        mockMvc.perform(from(toolsList("test-mcp-service").header("Authorization", SERVICE_AUTH)
                .header("X-Forwarded-For", "10.1.1.1"), "172.16.0.1"))
            .andExpect(status().isForbidden());
        verify(protocolHandler, never()).handle(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/json", "application/json, text/event-stream",
        "text/event-stream", "text/plain", "application/xml", "*/*"})
    @DisplayName("Any Accept is accepted and the response is always application/json")
    void acceptNotValidated(String accept) throws Exception {
        mockMvc.perform(toolsList("test-mcp-service")
                .header("Accept", accept)
                .header("Authorization", SERVICE_AUTH))
            .andExpect(status().isOk())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON));
    }

    @Test
    @DisplayName("no Accept header is accepted")
    void noAcceptHeader() throws Exception {
        mockMvc.perform(toolsList("test-mcp-service").header("Authorization", SERVICE_AUTH))
            .andExpect(status().isOk())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON));
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/event-stream", "application/xml"})
    @DisplayName("error responses also carry application/json regardless of Accept")
    void errorResponsesKeepJsonContentType(String accept) throws Exception {
        service.setStatus(McpServiceStatus.DRAFT);
        mockMvc.perform(toolsList("test-mcp-service")
                .header("Accept", accept)
                .header("Authorization", SERVICE_AUTH))
            .andExpect(status().isNotFound())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON));
    }

    @Test
    @DisplayName("non-initialize request without MCP-Protocol-Version returns 400 with descriptive JSON-RPC error")
    void missingProtocolVersion() throws Exception {
        mockMvc.perform(post("/test-mcp-service/mcp")
                .header("Accept", "application/json, text/event-stream")
                .header("Authorization", SERVICE_AUTH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(TOOLS_LIST))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.id").value(1))
            .andExpect(jsonPath("$.error.code").value(-32600))
            .andExpect(jsonPath("$.error.message").value(
                "Missing or unsupported MCP-Protocol-Version header; expected 2025-11-25"));
    }

    @Test
    @DisplayName("non-initialize request with wrong MCP-Protocol-Version returns 400 with descriptive JSON-RPC error")
    void wrongProtocolVersion() throws Exception {
        mockMvc.perform(post("/test-mcp-service/mcp")
                .header("MCP-Protocol-Version", "2024-11-05")
                .header("Authorization", SERVICE_AUTH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(TOOLS_LIST))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value(-32600))
            .andExpect(jsonPath("$.error.message").value(
                "Missing or unsupported MCP-Protocol-Version header; expected 2025-11-25"));
    }

    @Test
    @DisplayName("non-localhost Origin returns 403 with JSON-RPC error (not whitelisted)")
    void evilOriginRejected() throws Exception {
        mockMvc.perform(toolsList("test-mcp-service")
                .header("Authorization", SERVICE_AUTH)
                .header("Origin", "http://evil.example.com"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error.code").value(-32600))
            .andExpect(jsonPath("$.error.message").value("Origin is not allowed"));
    }

    @Test
    @DisplayName("whitelisted non-loopback Origin is accepted")
    void whitelistedOriginAccepted() throws Exception {
        mockMvc.perform(toolsList("test-mcp-service")
                .header("Authorization", SERVICE_AUTH)
                .header("Origin", "https://trusted.example.com"))
            .andExpect(status().isOk());
    }

    @Test
    @DisplayName("localhost Origin header is accepted (DNS rebinding protection)")
    void localhostOriginAccepted() throws Exception {
        mockMvc.perform(toolsList("test-mcp-service")
                .header("Authorization", SERVICE_AUTH)
                .header("Origin", "http://localhost:8085"))
            .andExpect(status().isOk());
    }

    @Test
    @DisplayName("unparseable body with protocol version returns 400 with JSON-RPC parse error")
    void parseErrorBody() throws Exception {
        mockMvc.perform(post("/test-mcp-service/mcp")
                .header("MCP-Protocol-Version", "2025-11-25")
                .header("Authorization", SERVICE_AUTH)
                .contentType(MediaType.APPLICATION_JSON)
                .content("not-a-json-{"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.code").value(-32700))
            .andExpect(jsonPath("$.error.message").isString());
    }

    @Test
    @DisplayName("GET returns 405")
    void getMethodNotAllowed() throws Exception {
        mockMvc.perform(get("/test-mcp-service/mcp"))
            .andExpect(status().isMethodNotAllowed());
    }

    @Test
    @DisplayName("protocol requests (tools/list) are not recorded as usage")
    void protocolRequestsNotRecorded() throws Exception {
        clearInvocations(usageCollector);
        mockMvc.perform(toolsList("test-mcp-service").header("Authorization", SERVICE_AUTH))
            .andExpect(status().isOk());

        verifyNoInteractions(usageCollector);
    }

    @Test
    @DisplayName("tools/call request should record usage with toolName, the client IP and the calling application")
    void toolsCallRecordsUsage() throws Exception {
        when(protocolHandler.handle(any(), any(), any())).thenReturn(
            McpSchema.JSONRPCResponse.result(1, java.util.Map.of("content", java.util.List.of())));

        mockMvc.perform(from(post("/test-mcp-service/mcp")
                .header("MCP-Protocol-Version", "2025-11-25")
                .header("Authorization", SERVICE_AUTH)
                .header("User-Agent", "claude-cli/1.4.2")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"execute_sql\",\"arguments\":{}}}"),
            "192.168.1.100"))
            .andExpect(status().isOk());

        verify(usageCollector).record(
            eq(service.getId()),
            eq("tools/call"),
            eq("execute_sql"),
            isNull(),
            isNull(),
            eq("192.168.1.100"),
            eq("192.168.1.100"),
            eq("claude-cli/1.4.2"),
            isNull(),
            eq(true),
            anyLong(),
            isNull(),
            isNull(),
            isNull(),
            isNull(),
            isNull()
        );
    }

    @Test
    @DisplayName("a tools/call without a User-Agent header records the client IP and no calling application")
    void toolsCallWithoutUserAgentRecordsNoApp() throws Exception {
        when(protocolHandler.handle(any(), any(), any())).thenReturn(
            McpSchema.JSONRPCResponse.result(1, java.util.Map.of("content", java.util.List.of())));

        mockMvc.perform(from(post("/test-mcp-service/mcp")
                .header("MCP-Protocol-Version", "2025-11-25")
                .header("Authorization", SERVICE_AUTH)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"execute_sql\",\"arguments\":{}}}"),
            "192.168.1.100"))
            .andExpect(status().isOk());

        verify(usageCollector).record(
            eq(service.getId()),
            eq("tools/call"),
            eq("execute_sql"),
            isNull(),
            isNull(),
            eq("192.168.1.100"),
            eq("192.168.1.100"),
            isNull(),
            isNull(),
            eq(true),
            anyLong(),
            isNull(),
            isNull(),
            isNull(),
            isNull(),
            isNull()
        );
    }

    @Test
    @DisplayName("the application name and version an initialize handshake reports identify the service's later calls")
    void initializeClientInfoIdentifiesLaterCalls() throws Exception {
        when(protocolHandler.handle(any(), any(), any())).thenReturn(
            McpSchema.JSONRPCResponse.result(1, java.util.Map.of("content", java.util.List.of())));

        mockMvc.perform(from(post("/test-mcp-service/mcp")
                .header("Authorization", SERVICE_AUTH)
                .header("User-Agent", "curl/8.5.0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"clientInfo":{"name":"Claude Code","version":"2.1.7"}}}
                    """),
            "192.168.1.100"))
            .andExpect(status().isOk());

        mockMvc.perform(from(post("/test-mcp-service/mcp")
                .header("MCP-Protocol-Version", "2025-11-25")
                .header("Authorization", SERVICE_AUTH)
                .header("User-Agent", "curl/8.5.0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"execute_sql\",\"arguments\":{}}}"),
            "192.168.1.100"))
            .andExpect(status().isOk());

        verify(usageCollector).record(
            eq(service.getId()),
            eq("tools/call"),
            eq("execute_sql"),
            isNull(),
            isNull(),
            eq("192.168.1.100"),
            eq("192.168.1.100"),
            eq("Claude Code"),
            eq("2.1.7"),
            eq(true),
            anyLong(),
            isNull(),
            isNull(),
            isNull(),
            isNull(),
            isNull()
        );
    }

    @Test
    @DisplayName("a registered proxy's forwarded client address is recorded next to the proxy address")
    void trustedProxyRecordsClientAndPeerAddresses() throws Exception {
        when(protocolHandler.handle(any(), any(), any())).thenReturn(
            McpSchema.JSONRPCResponse.result(1, java.util.Map.of("content", java.util.List.of())));

        mockMvc.perform(from(post("/test-mcp-service/mcp")
                .header("MCP-Protocol-Version", "2025-11-25")
                .header("Authorization", SERVICE_AUTH)
                .header("X-Forwarded-For", "198.51.100.7")
                .header("User-Agent", "claude-cli/1.4.2")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"execute_sql\",\"arguments\":{}}}"),
            "192.0.2.10"))
            .andExpect(status().isOk());

        verify(usageCollector).record(
            eq(service.getId()),
            eq("tools/call"),
            eq("execute_sql"),
            isNull(),
            isNull(),
            eq("198.51.100.7"),
            eq("192.0.2.10"),
            eq("claude-cli/1.4.2"),
            isNull(),
            eq(true),
            anyLong(),
            isNull(),
            isNull(),
            isNull(),
            isNull(),
            isNull()
        );
    }

    @Test
    @DisplayName("IP allowlist matches the client address resolved through a registered proxy")
    void allowlistUsesResolvedClientAddressBehindTrustedProxy() throws Exception {
        service.setIpAllowlist("198.51.100.0/24");

        mockMvc.perform(from(toolsList("test-mcp-service").header("Authorization", SERVICE_AUTH)
                .header("X-Forwarded-For", "198.51.100.7"), "192.0.2.10"))
            .andExpect(status().isOk());
        mockMvc.perform(from(toolsList("test-mcp-service").header("Authorization", SERVICE_AUTH)
                .header("X-Forwarded-For", "203.0.113.7"), "192.0.2.10"))
            .andExpect(status().isForbidden());
    }
}
