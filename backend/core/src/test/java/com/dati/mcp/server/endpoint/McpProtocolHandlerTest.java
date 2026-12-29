package com.dati.mcp.server.endpoint;

import com.dati.TestFixtures;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.service.McpParameterSchemaGenerator;
import com.dati.mcp.domain.service.McpServiceInstructions;
import com.dati.mcp.domain.service.PublishedToolDispatcher;
import com.dati.mcp.domain.service.ToolExecutor;
import com.dati.mcp.domain.service.ToolResultCache;
import com.dati.mcp.domain.service.SearchSemanticsExecutor;
import com.dati.mcp.domain.service.ToolExecutionContext;
import com.dati.mcp.domain.model.param.SearchSemanticsArgs;
import com.dati.mcp.server.pojo.SemanticCatalog;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.semantic.domain.model.OntologyGraph;
import com.dati.mcp.domain.service.ToolExecuteException;
import com.dati.mcp.domain.service.ToolParameterBinder;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.server.converter.ToolDefinitionConverter;
import com.dati.mcp.server.converter.PromptDefinitionConverter;
import com.dati.mcp.server.converter.ToolResultConverter;
import com.dati.mcp.server.resolver.SnapshotToolResolver;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.common.template.HandlebarsStyleParser;
import com.dati.common.template.TextRenderer;
import com.dati.mcp.domain.service.SystemVariableResolver;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("McpProtocolHandler tests")
class McpProtocolHandlerTest {

    @Mock
    private ToolExecutor executor;
    @Mock
    private DataSourceService dataSources;
    @Mock
    private PermissionService permissions;

    private final ToolResultCache cache = new ToolResultCache();
    private final SearchSemanticsExecutor semantics = new SearchSemanticsExecutor(null, null, null);
    private final ToolDefinitionConverter toolDefinitions = new ToolDefinitionConverter(
        new McpParameterSchemaGenerator(),
        new QueryExecutionPipeline(500, 2 * 1024 * 1024, 15, 500_000, null, null));
    private McpProtocolHandler handler;
    private McpServicePO service;
    private McpServiceSnapshot.SnapshotContent content;

    @BeforeEach
    void setUp() {
        when(executor.getToolType()).thenReturn(com.dati.mcp.domain.model.McpToolType.SEARCH_METADATA);
        handler = new McpProtocolHandler(
            toolDefinitions,
            new PublishedToolDispatcher(new SnapshotToolResolver(), new ToolParameterBinder(),
                List.of(executor, semantics), permissions),
            new ToolResultConverter(),
            new PromptDefinitionConverter(new HandlebarsStyleParser(), new TextRenderer(), new SystemVariableResolver()),
            cache,
            org.mockito.Mockito.mock(com.dati.permission.repository.dao.UserDataGrantDAO.class),
            new com.dati.mcp.audit.McpAuditTrail(null, new com.dati.mcp.audit.LogSpool("target/test-spool"), 30), new McpServiceInstructions(dataSources));
        service = TestFixtures.createTestMcpServicePO();
        service.setStatus(com.dati.mcp.domain.model.McpServiceStatus.PUBLISHED);
        service.setActiveVersionId("snapshot-001");
        service.setActiveVersionNumber(1);
        content = TestFixtures.createTestSnapshotContent();
    }

    @AfterEach
    void clearContext() {
        RequestContext.clear();
    }

    private McpSchema.JSONRPCResponse callAsServiceKey(McpSchema.JSONRPCRequest request) {
        RequestContext.markServiceKeyCall();
        try {
            return handler.handle(service, content, request);
        } finally {
            RequestContext.clear();
        }
    }

    private static User caller(String id, UserRole role) {
        User user = new User();
        user.setId(id);
        user.setName(id);
        user.setRole(role);
        return user;
    }

    private static SqlExecution okExecution() {
        return new SqlExecution("SELECT 1", List.of(StatementResult.select(List.of("a"), List.of(List.of(1)), false)), null);
    }

    private McpServiceSnapshot.SnapshotContent contentWithSubjectScopes() {
        var scoped = TestFixtures.createTestSnapshotContent();
        scoped.setDataScopes(List.of(
            new McpServiceSnapshot.DataScopeDraft(service.getId(), McpDataScopeType.DATA_SOURCE, TestFixtures.TEST_DATASOURCE_ID),
            new McpServiceSnapshot.DataScopeDraft(service.getId(), McpDataScopeType.SUBJECT, "subject-1"),
            new McpServiceSnapshot.DataScopeDraft(service.getId(), McpDataScopeType.SUBJECT, "subject-2")));
        return scoped;
    }

    private McpServiceSnapshot.SnapshotContent contentWithTwoSubjectMetrics() {
        var scoped = contentWithSubjectScopes();
        scoped.setMetrics(List.of(
            new McpServiceSnapshot.MetricDraft("m-subject-1", "subject-1", TestFixtures.TEST_DATASOURCE_ID,
                "m1", "M1", "d", List.of(), null, "day", "ts", "UTC", List.of(), List.of(), "count(*)",
                null, "t1", null, List.of(), 30, 1000, 1),
            new McpServiceSnapshot.MetricDraft("m-subject-2", "subject-2", TestFixtures.TEST_DATASOURCE_ID,
                "m2", "M2", "d", List.of(), null, "day", "ts", "UTC", List.of(), List.of(), "count(*)",
                null, "t2", null, List.of(), 30, 1000, 1)));
        return scoped;
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "qa.benchmark", matches = "true")
    void benchmarkCatalog() {
        RequestContext.markServiceKeyCall();
        var type = McpToolType.SEARCH_SEMANTICS;
        content.setPrebuiltTools(List.of(new McpServiceSnapshot.PrebuiltToolDraft(service.getId(), type, true, type.getDefaultConfig())));
        var words = List.of("workshop");
        var request = new McpSchema.JSONRPCRequest("tools/call", 1,
            Map.of("name", type.getToolName(), "arguments", Map.of("keywords", words)));
        int version = 0;
        for (int size : List.of(100, 1000, 10000)) {
            var metrics = java.util.stream.IntStream.range(0, size).mapToObj(i ->
                new McpServiceSnapshot.MetricDraft("m" + i, "s", "ds", "code_" + i, "Workshop count " + i,
                    "Daily aggregate", List.of("Area " + i), null, null, null, null, List.of(), null, List.of(), 10, 20, 1)).toList();
            var graph = new OntologyGraph(List.of(new OntologyGraph.Node("s", "n", "area", "Area", null,
                List.of("workshop"), null, null, null)), List.of(),
                metrics.stream().map(m -> new OntologyGraph.MetricTag("s", m.metricId(), "n")).toList());
            content.setMetrics(metrics);
            content.setOntology(graph);
            var context = new ToolExecutionContext(service.getId(), type, type.getDefaultConfig(), new SearchSemanticsArgs(words),
                List.of(), metrics, List.of(), null, graph, false);
            var samples = new long[3][100];
            var before = cache.stats().get("metadata");
            for (int i = -20; i < 100; i++) {
                service.setActiveVersionNumber(++version);
                long start = System.nanoTime();
                var direct = (SemanticCatalog) semantics.execute(context);
                long cold = System.nanoTime();
                var first = (McpSchema.CallToolResult) handler.handle(service, content, request).result();
                long warm = System.nanoTime();
                var second = (McpSchema.CallToolResult) handler.handle(service, content, request).result();
                long end = System.nanoTime();
                assertEquals(SearchSemanticsExecutor.DEFAULT_LIMIT, direct.metrics().size());
                assertFalse(first.isError());
                assertEquals(first.structuredContent(), second.structuredContent());
                if (i >= 0) {
                    samples[0][i] = cold - start;
                    samples[1][i] = warm - cold;
                    samples[2][i] = end - warm;
                }
            }
            var delta = cache.stats().get("metadata").minus(before);
            assertEquals(120, delta.hitCount());
            assertEquals(120, delta.missCount());
            for (int i = 0; i < samples.length; i++) {
                var times = samples[i];
                java.util.Arrays.sort(times);
                System.out.printf(java.util.Locale.ROOT, "QA_PERF n=%d path=%s candidates=20 median_ms=%.3f p95_ms=%.3f%n",
                    size, List.of("direct", "cold", "warm").get(i), (times[49] + times[50]) / 2e6, times[94] / 1e6);
            }
        }
    }

    @Test
    @DisplayName("Handshake and tool catalog identify the same published service and revision")
    void discoveryCarriesPublishedIdentity() {
        content.getServiceInfo().setCode("factory-quality");
        service.setActiveVersionNumber(12);
        var snapshot = Map.of("code", "factory-quality", "version", 12);
        var empty = new McpServiceSnapshot.SnapshotContent();
        empty.setServiceInfo(content.getServiceInfo());
        var init = handler.handle(service, empty, new McpSchema.JSONRPCRequest("initialize", 1, Map.of()));
        var list = handler.handle(service, empty, new McpSchema.JSONRPCRequest("tools/list", 2, Map.of()));
        var initResult = (McpSchema.InitializeResult) init.result();
        var listResult = (McpSchema.ListToolsResult) list.result();
        assertEquals(snapshot, initResult.meta().get("datagroup/publishedService"));
        assertEquals(snapshot, listResult.meta().get("datagroup/publishedService"));
    }

    @Test
    void externalEndpointRejectsAnEnabledGovernanceTool() {
        content.setPrebuiltTools(List.of(TestFixtures.createTestPrebuiltToolDraft(McpToolType.UPDATE_TABLE_INFO,
            true, new ToolConfig.UpdateMetadataConfig())));

        var response = callAsServiceKey(new McpSchema.JSONRPCRequest("tools/call", 9,
            Map.of("name", "update_table_metadata", "arguments", Map.of())));

        assertNotNull(response.error());
        assertEquals(-32602, response.error().code());
    }

    @Test
    @DisplayName("initialize returns 2025-11-25 with capabilities matching snapshot and the published service instructions")
    void initializeReturnsCapabilities() {
        when(dataSources.getDataSourceBriefs(java.util.Set.of(TestFixtures.TEST_DATASOURCE_ID))).thenReturn(Map.of(
            TestFixtures.TEST_DATASOURCE_ID, new DataSourceService.DsBrief("ERP", com.dati.db.DbType.MYSQL, "erp", null)));
        // Unpublished draft edits on the service row stay out of the published name, description, and instructions
        service.setName("Draft name");
        service.setDescription("Draft description");
        var caller = new User();
        caller.setId("u-1");
        caller.setName("alice");
        RequestContext.setUser(caller);
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("initialize", 1, Map.of(
            "protocolVersion", "2025-11-25", "capabilities", Map.of(), "clientInfo", Map.of()));
        McpSchema.JSONRPCResponse resp;
        try {
            resp = handler.handle(service, content, req);
        } finally {
            RequestContext.clear();
        }
        assertNull(resp.error());
        McpSchema.InitializeResult result = (McpSchema.InitializeResult) resp.result();
        assertEquals("2025-11-25", result.protocolVersion());
        assertNotNull(result.capabilities().tools());
        assertNotNull(result.capabilities().prompts());
        assertEquals("Test MCP Service", result.serverInfo().name());
        assertEquals("v1", result.serverInfo().version());
        assertEquals("Test MCP service for unit tests", result.serverInfo().description());
        assertTrue(result.instructions().startsWith(String.join("\n",
            "Read-only data service \"Test MCP Service\": Test MCP service for unit tests.",
            "Data sources in scope:",
            "- ERP (data_source_id ds-001, MYSQL)",
            "Call order:",
            "1. Find metrics, tables, and confirmed join keys with search_tables_and_terms.",
            "Service-specific tools (list_tasks) answer the questions their descriptions name; prefer one when it fits.",
            "Today is ")), result.instructions());
        assertTrue(result.instructions().endsWith(
            "\nCurrent caller: user name alice, user id u-1; use them when a question refers to me or my records."),
            result.instructions());
    }

    @Test
    @DisplayName("initialize omits capabilities when no enabled tools/prompts")
    void initializeOmitsEmptyCapabilities() {
        var empty = new McpServiceSnapshot.SnapshotContent();
        empty.setServiceInfo(content.getServiceInfo());
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("initialize", 1, Map.of());
        McpSchema.JSONRPCResponse resp = handler.handle(service, empty, req);
        McpSchema.InitializeResult result = (McpSchema.InitializeResult) resp.result();
        assertNull(result.capabilities().tools());
        assertNull(result.capabilities().prompts());
    }

    @Test
    @DisplayName("ping returns empty result")
    void pingReturnsEmptyResult() {
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("ping", 2, null);
        McpSchema.JSONRPCResponse resp = handler.handle(service, content, req);
        assertNull(resp.error());
        assertNotNull(resp.result());
    }

    @Test
    @DisplayName("tools/list returns enabled tools from snapshot")
    void toolsListReturnsTools() {
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("tools/list", 3, Map.of());
        McpSchema.JSONRPCResponse resp = handler.handle(service, content, req);
        assertNull(resp.error());
        McpSchema.ListToolsResult result = (McpSchema.ListToolsResult) resp.result();
        assertEquals(2, result.tools().size());
    }

    @Test
    @DisplayName("tools/call executes via executor and converts result")
    void toolsCallExecutes() {
        content.getServiceInfo().setCode("factory-quality");
        when(executor.execute(any())).thenReturn(
            new com.dati.mcp.server.pojo.SqlExecution("SELECT 1",
                List.of(com.dati.mcp.server.pojo.StatementResult.select(List.of("a"), List.of(List.of(1)), false)), null));
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("tools/call", 4,
            Map.of("name", "search_tables_and_terms", "arguments", Map.of("keywords", List.of("orders"))));
        McpSchema.JSONRPCResponse resp = callAsServiceKey(req);
        assertNull(resp.error());
        McpSchema.CallToolResult result = (McpSchema.CallToolResult) resp.result();
        assertFalse(result.isError());
        var cached = (McpSchema.CallToolResult) callAsServiceKey(req).result();
        org.mockito.Mockito.verify(executor).execute(any());
        for (var reply : List.of(result, cached)) {
            assertEquals(Map.of("datagroup/publishedService", Map.of("code", "factory-quality", "version", 1)), reply.meta());
        }
    }

    @Test
    @DisplayName("tools/call gives the executor a deadline of the service call timeout from execution start")
    void toolsCallPassesDeadlineToExecutor() {
        var context = org.mockito.ArgumentCaptor.forClass(com.dati.mcp.domain.service.ToolExecutionContext.class);
        when(executor.execute(context.capture())).thenReturn(
            new com.dati.mcp.server.pojo.SqlExecution("SELECT 1",
                List.of(com.dati.mcp.server.pojo.StatementResult.select(List.of("a"), List.of(List.of(1)), false)), null));
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("tools/call", 4,
            Map.of("name", "search_tables_and_terms", "arguments", Map.of("keywords", List.of("orders"))));
        service.setCallTimeoutSeconds(5);
        long before = System.nanoTime();

        McpSchema.JSONRPCResponse resp = callAsServiceKey(req);
        long after = System.nanoTime();

        assertNull(resp.error());
        long budget = java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        long deadline = context.getValue().deadlineNanos();
        assertTrue(deadline >= before + budget && deadline <= after + budget);
    }

    @Test
    @DisplayName("tools/call sets no deadline when the service has no call timeout")
    void toolsCallWithoutTimeoutHasNoDeadline() {
        var context = org.mockito.ArgumentCaptor.forClass(com.dati.mcp.domain.service.ToolExecutionContext.class);
        when(executor.execute(context.capture())).thenReturn(
            new com.dati.mcp.server.pojo.SqlExecution("SELECT 1",
                List.of(com.dati.mcp.server.pojo.StatementResult.select(List.of("a"), List.of(List.of(1)), false)), null));
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("tools/call", 5,
            Map.of("name", "search_tables_and_terms", "arguments", Map.of("keywords", List.of("orders"))));

        McpSchema.JSONRPCResponse resp = callAsServiceKey(req);

        assertNull(resp.error());
        assertNull(context.getValue().deadlineNanos());
    }

    @Test
    @DisplayName("a service-key call refuses a custom tool whose template reads the caller, before running it")
    void serviceKeyCallRefusesCallerBoundToolTemplate() {
        content.getServiceInfo().setCode("factory-quality");
        var config = TestFixtures.createTestParamSqlConfig();
        config.setSqlTemplate("SELECT * FROM tasks WHERE owner = {{_user.name}} AND status = {{status}}");
        content.setCustomTools(List.of(
            TestFixtures.createTestCustomToolDraft("my_tasks", McpToolType.PARAMETERIZED_SQL, true, config)));
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("tools/call", 13,
            Map.of("name", "my_tasks", "arguments", Map.of("status", "open")));

        RequestContext.markServiceKeyCall();
        McpSchema.JSONRPCResponse resp;
        try {
            resp = handler.handle(service, content, req);
        } finally {
            RequestContext.clear();
        }

        assertNull(resp.error());
        McpSchema.CallToolResult result = (McpSchema.CallToolResult) resp.result();
        assertTrue(result.isError());
        assertEquals("USER_IDENTITY_REQUIRED", result.meta().get("datagroup/errorCode"));
        assertEquals(Map.of("code", "factory-quality", "version", 1), result.meta().get("datagroup/publishedService"));
        String text = ((McpSchema.TextContent) result.content().getFirst()).text();
        assertTrue(text.contains("Tool my_tasks") && text.contains("_user.name"), text);
    }

    @Test
    @DisplayName("a service-key call gets a JSON-RPC error for a prompt whose template reads the caller")
    void serviceKeyCallRefusesCallerBoundPrompt() {
        content.setPrompts(List.of(TestFixtures.createTestPromptDraft("my_week", true,
            "Summarize the week of {{_user.display_name}} as of {{_date}}", List.of())));
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("prompts/get", 14,
            Map.of("name", "my_week", "arguments", Map.of()));

        RequestContext.markServiceKeyCall();
        McpSchema.JSONRPCResponse resp;
        try {
            resp = handler.handle(service, content, req);
        } finally {
            RequestContext.clear();
        }

        assertNull(resp.result());
        assertEquals(McpSchema.ErrorCodes.INVALID_REQUEST, resp.error().code());
        assertTrue(resp.error().message().contains("Prompt my_week"), resp.error().message());
        assertEquals(Map.of("datagroup/errorCode", "USER_IDENTITY_REQUIRED"), resp.error().data());
    }

    @Test
    @DisplayName("tools/call with unknown tool returns JSON-RPC error -32602")
    void toolsCallUnknownTool() {
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("tools/call", 5,
            Map.of("name", "ghost", "arguments", Map.of()));
        McpSchema.JSONRPCResponse resp = callAsServiceKey(req);
        assertNotNull(resp.error());
        assertEquals(-32602, resp.error().code());
    }

    @Test
    @DisplayName("tools/call with tool execution exception returns isError result")
    void toolsCallExecutionError() {
        when(executor.execute(any())).thenThrow(new ToolExecuteException(ToolError.SCOPE_VIOLATION, "not in scope"));
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("tools/call", 6,
            Map.of("name", "search_tables_and_terms", "arguments", Map.of("keywords", List.of("x"))));
        McpSchema.JSONRPCResponse resp = callAsServiceKey(req);
        assertNull(resp.error());
        McpSchema.CallToolResult result = (McpSchema.CallToolResult) resp.result();
        assertTrue(result.isError());
    }

    @Test
    @DisplayName("tools/call with type-error argument returns isError, not INTERNAL_ERROR")
    void toolsCallTypeErrorIsNotInternalError() {
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("tools/call", 11,
            Map.of("name", "search_tables_and_terms", "arguments", Map.of("keywords", 123)));
        McpSchema.JSONRPCResponse resp = callAsServiceKey(req);
        assertNull(resp.error());
        McpSchema.CallToolResult result = (McpSchema.CallToolResult) resp.result();
        assertTrue(result.isError());
        String text = ((McpSchema.TextContent) result.content().getFirst()).text();
        assertTrue(text.contains("keywords: expected array"), text);
    }

    @Test
    @DisplayName("tools/call with missing required argument returns isError with violation message")
    void toolsCallMissingRequiredIsError() {
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("tools/call", 12,
            Map.of("name", "search_tables_and_terms", "arguments", Map.of()));
        McpSchema.JSONRPCResponse resp = callAsServiceKey(req);
        assertNull(resp.error());
        McpSchema.CallToolResult result = (McpSchema.CallToolResult) resp.result();
        assertTrue(result.isError());
        String text = ((McpSchema.TextContent) result.content().getFirst()).text();
        assertTrue(text.contains("keywords: is required"));
    }

    @Test
    @DisplayName("tools/call without a service key or user is rejected before execution")
    void toolsCallWithoutCallerIdentityIsRejected() {
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("tools/call", 15,
            Map.of("name", "search_tables_and_terms", "arguments", Map.of("keywords", List.of("orders"))));

        McpSchema.JSONRPCResponse resp = handler.handle(service, content, req);

        assertNull(resp.error());
        McpSchema.CallToolResult result = (McpSchema.CallToolResult) resp.result();
        assertTrue(result.isError());
        assertEquals("PERMISSION_DENIED", result.meta().get("datagroup/errorCode"));
        assertEquals("No permission to access this resource",
            ((McpSchema.TextContent) result.content().getFirst()).text());
        verify(executor, never()).execute(any());
        verifyNoInteractions(permissions);
    }

    @Test
    @DisplayName("permission denied on a request other than tools/call becomes a JSON-RPC error with the permission code")
    void permissionDeniedOutsideToolsCallIsMapped() {
        DatiException denial = new DatiException(ErrorCode.PERMISSION_DENIED) {
            @Override
            public String getMessage() {
                return "secret-detail";
            }
        };
        when(dataSources.getDataSourceBriefs(any())).thenThrow(denial);

        McpSchema.JSONRPCResponse resp = handler.handle(service, content,
            new McpSchema.JSONRPCRequest("initialize", 21, Map.of()));

        assertNull(resp.result());
        assertEquals(McpSchema.ErrorCodes.INVALID_REQUEST, resp.error().code());
        assertEquals("No permission to access this resource", resp.error().message());
        assertEquals(Map.of("datagroup/errorCode", "PERMISSION_DENIED"), resp.error().data());
        assertFalse(resp.error().message().contains("secret-detail"));
    }

    @Test
    @DisplayName("revoking a subject grant changes the cache key and executes the tool again")
    void revokingSubjectGrantDoesNotReuseCachedResult() {
        var scoped = contentWithSubjectScopes();
        RequestContext.setUser(caller("reader", UserRole.USER));
        when(permissions.canSubject("subject-1", Permission.VIEW)).thenReturn(true);
        when(permissions.canSubject("subject-2", Permission.VIEW)).thenReturn(true);
        when(executor.execute(any())).thenReturn(okExecution());
        var req = new McpSchema.JSONRPCRequest("tools/call", 16,
            Map.of("name", "search_tables_and_terms", "arguments", Map.of("keywords", List.of("orders"))));

        assertNull(handler.handle(service, scoped, req).error());
        assertNull(handler.handle(service, scoped, req).error());
        verify(executor, times(1)).execute(any());

        when(permissions.canSubject("subject-1", Permission.VIEW)).thenReturn(false);
        assertNull(handler.handle(service, scoped, req).error());

        var contexts = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(executor, times(2)).execute(contexts.capture());
        assertEquals(List.of("subject-1", "subject-2"), contexts.getAllValues().get(0).scopeItems().stream()
            .map(McpServiceDataScope::getReferenceId).toList());
        assertEquals(List.of("subject-2"), contexts.getAllValues().get(1).scopeItems().stream()
            .map(McpServiceDataScope::getReferenceId).toList());
    }

    @Test
    @DisplayName("an administrator keeps the cache key and result when subject grants change")
    void administratorCacheKeyIgnoresGrantChanges() {
        var scoped = contentWithSubjectScopes();
        var admin = caller("admin", UserRole.ADMIN);
        RequestContext.setUser(admin);
        when(permissions.isAdmin(admin)).thenReturn(true);
        when(executor.execute(any())).thenReturn(okExecution());
        var req = new McpSchema.JSONRPCRequest("tools/call", 17,
            Map.of("name", "search_tables_and_terms", "arguments", Map.of("keywords", List.of("orders"))));

        assertNull(handler.handle(service, scoped, req).error());
        assertNull(handler.handle(service, scoped, req).error());

        verify(executor, times(1)).execute(any());
        verify(permissions, times(2)).isAdmin(admin);
        verify(permissions, never()).canSubject(any(), any());
    }

    @Test
    @DisplayName("regular users do not share cached results across callers or changed subject grants")
    void regularUsersWithDifferentGrantsDoNotShareCachedResults() {
        var scoped = contentWithTwoSubjectMetrics();
        var alice = caller("alice", UserRole.USER);
        var bob = caller("bob", UserRole.USER);
        var carol = caller("carol", UserRole.USER);
        for (User user : List.of(alice, bob, carol)) {
            user.setName("reader");
            user.setDisplayName("reader");
        }
        var grants = new HashMap<String, Set<String>>();
        grants.put("alice", Set.of("subject-1"));
        grants.put("bob", Set.of("subject-2"));
        grants.put("carol", Set.of("subject-1"));
        when(permissions.canSubject(anyString(), eq(Permission.VIEW))).thenAnswer(invocation ->
            grants.getOrDefault(RequestContext.currentUserId(), Set.of()).contains(invocation.getArgument(0)));
        when(executor.execute(any())).thenReturn(okExecution());
        var req = new McpSchema.JSONRPCRequest("tools/call", 20,
            Map.of("name", "search_tables_and_terms", "arguments", Map.of("keywords", List.of("orders"))));

        RequestContext.setUser(alice);
        assertNull(handler.handle(service, scoped, req).error());
        RequestContext.setUser(bob);
        assertNull(handler.handle(service, scoped, req).error());
        RequestContext.setUser(carol);
        assertNull(handler.handle(service, scoped, req).error());
        grants.put("alice", Set.of("subject-2"));
        RequestContext.setUser(alice);
        assertNull(handler.handle(service, scoped, req).error());

        var contexts = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(executor, times(4)).execute(contexts.capture());
        var captured = contexts.getAllValues();
        assertEquals(List.of("subject-1"), scopeSubjects(captured.get(0)));
        assertEquals(List.of("m-subject-1"), metricIds(captured.get(0)));
        assertEquals(List.of("subject-2"), scopeSubjects(captured.get(1)));
        assertEquals(List.of("m-subject-2"), metricIds(captured.get(1)));
        assertEquals(List.of("subject-1"), scopeSubjects(captured.get(2)));
        assertEquals(List.of("m-subject-1"), metricIds(captured.get(2)));
        assertEquals(List.of("subject-2"), scopeSubjects(captured.get(3)));
        assertEquals(List.of("m-subject-2"), metricIds(captured.get(3)));
    }

    private static List<String> scopeSubjects(ToolExecutionContext context) {
        return context.scopeItems().stream().map(McpServiceDataScope::getReferenceId).toList();
    }

    private static List<String> metricIds(ToolExecutionContext context) {
        return context.metrics().stream().map(McpServiceSnapshot.MetricDraft::metricId).toList();
    }

    @Test
    @DisplayName("a service-key call keeps the cache key and result when subject grants change")
    void serviceKeyCacheKeyIgnoresGrantChanges() {
        var scoped = contentWithSubjectScopes();
        RequestContext.markServiceKeyCall();
        when(executor.execute(any())).thenReturn(okExecution());
        var req = new McpSchema.JSONRPCRequest("tools/call", 18,
            Map.of("name", "search_tables_and_terms", "arguments", Map.of("keywords", List.of("orders"))));

        assertNull(handler.handle(service, scoped, req).error());
        assertNull(handler.handle(service, scoped, req).error());

        verify(executor, times(1)).execute(any());
        verify(permissions, never()).isAdmin(any());
        verify(permissions, never()).canSubject(any(), any());
    }

    @Test
    @DisplayName("a service-key tools/list returns the snapshot's enabled tool names in converter order")
    void serviceKeyToolsListReturnsFullCatalog() {
        RequestContext.markServiceKeyCall();
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("tools/list", 19, Map.of());

        McpSchema.JSONRPCResponse resp = handler.handle(service, content, req);

        assertNull(resp.error());
        McpSchema.ListToolsResult result = (McpSchema.ListToolsResult) resp.result();
        assertEquals(List.of("search_tables_and_terms", "list_tasks"),
            result.tools().stream().map(McpSchema.Tool::name).toList());
    }

    @Test
    void personalDiscoveryAndCallsUseOnlyEnabledQueryAndReportTools() {
        content.setPrebuiltTools(List.of(
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.SEARCH_SEMANTICS, true,
                McpToolType.SEARCH_SEMANTICS.getDefaultConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.INSPECT_METRIC, true,
                McpToolType.INSPECT_METRIC.getDefaultConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.QUERY_METRIC, false,
                McpToolType.QUERY_METRIC.getDefaultConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.REPORT_QUERY_SESSION, true,
                McpToolType.REPORT_QUERY_SESSION.getDefaultConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.EXECUTE_SQL, true,
                McpToolType.EXECUTE_SQL.getDefaultConfig())));
        content.setCustomTools(List.of(TestFixtures.createTestCustomToolDraft(
            "query_metric", McpToolType.PARAMETERIZED_SQL, true, TestFixtures.createTestParamSqlConfig())));
        RequestContext.markPersonalMcpCall(caller("reader", UserRole.USER));

        var init = (McpSchema.InitializeResult) handler.handle(service, content,
            new McpSchema.JSONRPCRequest("initialize", 1, Map.of())).result();
        assertNotNull(init.capabilities().tools());
        assertNull(init.capabilities().prompts());
        assertTrue(init.instructions().contains("report_query_session"));
        assertNull(init.serverInfo().description());
        var tools = (McpSchema.ListToolsResult) handler.handle(service, content,
            new McpSchema.JSONRPCRequest("tools/list", 2, Map.of())).result();
        assertEquals(List.of("search_semantics", "inspect_metric", "report_query_session"), tools.tools().stream().map(McpSchema.Tool::name).toList());

        for (String name : List.of("execute_sql", "query_metric")) {
            var call = handler.handle(service, content, new McpSchema.JSONRPCRequest("tools/call", 3,
                Map.of("name", name, "arguments", Map.of())));
            assertEquals(McpSchema.ErrorCodes.INVALID_PARAMS, call.error().code());
        }
        for (String method : List.of("prompts/list", "prompts/get", "resources/list", "resources/read")) {
            var response = handler.handle(service, content, new McpSchema.JSONRPCRequest(method, 4, Map.of()));
            assertEquals(McpSchema.ErrorCodes.METHOD_NOT_FOUND, response.error().code());
        }
    }

    @Test
    void personalAdminUsesOnlyVisibleSubjectsWithASeparateCache() {
        var scoped = contentWithTwoSubjectMetrics();
        scoped.setPrebuiltTools(List.of(TestFixtures.createTestPrebuiltToolDraft(
            McpToolType.SEARCH_SEMANTICS, true, McpToolType.SEARCH_SEMANTICS.getDefaultConfig())));
        var request = new McpSchema.JSONRPCRequest("tools/call", 5,
            Map.of("name", "search_semantics", "arguments", Map.of("keywords", List.of("M1", "M2"))));

        RequestContext.markServiceKeyCall();
        var serviceKeyResult = (McpSchema.CallToolResult) handler.handle(service, scoped, request).result();
        assertTrue(serviceKeyResult.structuredContent().toString().contains("m-subject-2"));

        RequestContext.clear();
        var admin = caller("admin", UserRole.ADMIN);
        RequestContext.setUser(admin);
        when(permissions.isAdmin(admin)).thenReturn(true);
        var signedInResult = (McpSchema.CallToolResult) handler.handle(service, scoped, request).result();
        assertTrue(signedInResult.structuredContent().toString().contains("m-subject-2"));

        RequestContext.markPersonalMcpCall(admin);
        when(permissions.canSubject("subject-1", Permission.VIEW)).thenReturn(true);
        when(permissions.canSubject("subject-2", Permission.VIEW)).thenReturn(false);
        var personalResult = (McpSchema.CallToolResult) handler.handle(service, scoped, request).result();
        assertFalse(personalResult.isError());
        assertTrue(personalResult.structuredContent().toString().contains("m-subject-1"));
        assertFalse(personalResult.structuredContent().toString().contains("m-subject-2"));
    }

    @Test
    void personalMetricErrorsSuggestMetricsOnlyFromVisibleSubjects() {
        var scoped = contentWithTwoSubjectMetrics();
        scoped.setPrebuiltTools(List.of(TestFixtures.createTestPrebuiltToolDraft(
            McpToolType.QUERY_METRIC, true, McpToolType.QUERY_METRIC.getDefaultConfig())));
        RequestContext.markPersonalMcpCall(caller("reader", UserRole.USER));
        when(permissions.canSubject("subject-1", Permission.VIEW)).thenReturn(true);

        var tools = (McpSchema.ListToolsResult) handler.handle(service, scoped,
            new McpSchema.JSONRPCRequest("tools/list", 1, Map.of())).result();
        assertEquals(List.of("query_metric"), tools.tools().stream().map(McpSchema.Tool::name).toList());
        var call = (McpSchema.CallToolResult) handler.handle(service, scoped,
            new McpSchema.JSONRPCRequest("tools/call", 2,
                Map.of("name", "query_metric", "arguments", Map.of("metric", "unknown")))).result();
        assertTrue(call.isError());
        assertEquals("PARAM_INVALID", call.meta().get("datagroup/errorCode"));
        String message = ((McpSchema.TextContent) call.content().getFirst()).text();
        assertTrue(message.contains("m1 (M1)"), message);
        assertFalse(message.contains("m2 (M2)"), message);
    }

    @Test
    @DisplayName("prompts/list returns enabled prompts from snapshot")
    void promptsListReturnsPrompts() {
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("prompts/list", 8, Map.of());
        McpSchema.JSONRPCResponse resp = handler.handle(service, content, req);
        assertNull(resp.error());
        McpSchema.ListPromptsResult result = (McpSchema.ListPromptsResult) resp.result();
        assertEquals(1, result.prompts().size());
    }

    @Test
    @DisplayName("prompts/get renders the template with arguments")
    void promptsGetRenders() {
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("prompts/get", 9,
            Map.of("name", "analyze_table", "arguments", Map.of("table", "orders")));
        McpSchema.JSONRPCResponse resp = handler.handle(service, content, req);
        assertNull(resp.error());
        McpSchema.GetPromptResult result = (McpSchema.GetPromptResult) resp.result();
        assertEquals(1, result.messages().size());
    }

    @Test
    @DisplayName("prompts/get with unknown prompt returns -32602")
    void promptsGetUnknown() {
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("prompts/get", 10,
            Map.of("name", "ghost", "arguments", Map.of()));
        McpSchema.JSONRPCResponse resp = handler.handle(service, content, req);
        assertNotNull(resp.error());
        assertEquals(-32602, resp.error().code());
    }

    @Test
    @DisplayName("unknown method returns -32601")
    void unknownMethod() {
        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("nope/method", 7, null);
        McpSchema.JSONRPCResponse resp = handler.handle(service, content, req);
        assertNotNull(resp.error());
        assertEquals(-32601, resp.error().code());
    }

    @Test
    @DisplayName("tools/list only exposes read tools on an external service")
    void toolsListHidesMetadataUpdateTools() {
        var content = new com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent();
        content.setPrebuiltTools(List.of(
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.GET_TABLE_INFO, true,
                new ToolConfig.GetTableInfoConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.UPDATE_TABLE_INFO, true,
                new ToolConfig.UpdateMetadataConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.UPDATE_COLUMN_INFO, true,
                new ToolConfig.UpdateMetadataConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.UPSERT_TERM, true,
                new ToolConfig.UpdateMetadataConfig())));

        McpSchema.JSONRPCRequest req = new McpSchema.JSONRPCRequest("tools/list", 3, Map.of());
        McpSchema.JSONRPCResponse resp = handler.handle(service, content, req);

        assertNull(resp.error());
        McpSchema.ListToolsResult result = (McpSchema.ListToolsResult) resp.result();
        assertEquals(List.of("get_table_schema"),
            result.tools().stream().map(McpSchema.Tool::name).toList());

        McpSchema.Tool read = result.tools().getFirst();
        assertEquals("Get Table Schema", read.title());
        assertTrue(read.annotations().readOnlyHint());
        // GET_TABLE_INFO schema: data_source_id inside each tables[] item (decision 12)
        @SuppressWarnings("unchecked")
        var tablesProp = (Map<String, Object>) ((Map<String, Object>) read.inputSchema().get("properties")).get("tables");
        @SuppressWarnings("unchecked")
        var itemProps = (Map<String, Object>) ((Map<String, Object>) tablesProp.get("items")).get("properties");
        assertTrue(itemProps.containsKey("data_source_id"));
        assertEquals(List.of("data_source_id", "table"),
            ((Map<String, Object>) tablesProp.get("items")).get("required"));

    }
}
