package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.server.resolver.SnapshotToolResolver;
import com.dati.mcp.audit.LogSpool;
import com.dati.mcp.audit.McpAuditTrail;
import com.dati.mcp.domain.model.ToolConfig.ExecuteSqlConfig;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.repository.dao.McpServiceDataScopeDAO;
import com.dati.mcp.repository.dao.McpCustomToolDAO;
import com.dati.mcp.repository.dao.McpPrebuiltToolConfigDAO;
import com.dati.mcp.repository.po.McpPrebuiltToolConfigPO;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.mcp.server.pojo.ToolTestRequest;
import com.dati.mcp.server.pojo.ToolTestResponse;
import com.dati.mcp.server.pojo.MetricInspection;
import com.dati.semantic.domain.model.OntologyGraph;
import com.dati.semantic.domain.service.OntologyGraphService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("McpToolTestService unit tests")
class McpToolTestServiceTest {

    @Mock
    private ToolResolver toolResolver;

    @Mock
    private McpServiceDataScopeDAO scopeDAO;

    @Mock
    private ToolExecutor toolExecutor;

    @Mock
    private com.dati.permission.domain.service.PermissionService permissionService;

    @Mock
    private McpScopeResolver scopeResolver;

    @Mock
    private com.dati.semantic.domain.service.MetricService metricService;

    @Mock
    private McpTableRelationSnapshotService relationSnapshotService;

    @Mock
    private OntologyGraphService ontology;

    private McpToolTestService service;
    private LogSpool spool;

    @TempDir
    Path spoolDir;

    @BeforeEach
    void setUp() {
        spool = new LogSpool(spoolDir.toString());
        when(toolExecutor.getToolType()).thenReturn(McpToolType.EXECUTE_SQL);
        when(scopeResolver.resolve(any())).thenAnswer(inv -> inv.getArgument(0));
        service = new McpToolTestService(toolResolver, scopeDAO, List.of(toolExecutor),
            new ToolParameterBinder(), permissionService, scopeResolver, metricService, relationSnapshotService, ontology, new McpAuditTrail(null, spool, 30));
    }

    @Test
    @DisplayName("Successful execution → returns success=true with data")
    void shouldReturnSuccessResponse() {
        ToolResolver.ResolvedTool resolved = new ToolResolver.ResolvedTool(
            McpToolType.EXECUTE_SQL, true, new ExecuteSqlConfig(), true);
        when(toolResolver.resolve("svc", "EXECUTE_SQL")).thenReturn(resolved);
        when(scopeDAO.findAllByServiceId("svc")).thenReturn(List.of());
        ToolTestData data = new SqlExecution("SELECT 1", List.of(), null);
        when(toolExecutor.execute(any())).thenReturn(data);

        ToolTestResponse resp = service.test("svc", "EXECUTE_SQL",
            new ToolTestRequest(Map.of("data_source_id", "ds-1", "sql", "SELECT 1")));

        assertThat(resp.success()).isTrue();
        assertThat(resp.data()).isEqualTo(data);
        assertThat(resp.error()).isNull();
        assertThat(resp.executionTimeMs()).isNotNegative();
    }

    @Test
    @DisplayName("executor throws RuntimeException → propagated, not caught")
    void shouldNotCatchRuntimeException() {
        ToolResolver.ResolvedTool resolved = new ToolResolver.ResolvedTool(
            McpToolType.EXECUTE_SQL, true, new ExecuteSqlConfig(), true);
        when(toolResolver.resolve("svc", "EXECUTE_SQL")).thenReturn(resolved);
        when(scopeDAO.findAllByServiceId("svc")).thenReturn(List.of());
        when(toolExecutor.execute(any())).thenThrow(new NullPointerException("boom"));

        assertThatThrownBy(() ->
            service.test("svc", "EXECUTE_SQL",
                new ToolTestRequest(Map.of("data_source_id", "ds-1", "sql", "SELECT 1"))))
            .isInstanceOf(NullPointerException.class)
            .hasMessageContaining("boom");
    }

    @Test
    @DisplayName("invalid arguments → ToolTestError with PARAM_ERROR category")
    void invalidArgumentsMapToParamError() {
        ToolResolver.ResolvedTool resolved = new ToolResolver.ResolvedTool(
            McpToolType.EXECUTE_SQL, true, new ExecuteSqlConfig(), true);
        when(toolResolver.resolve("svc", "EXECUTE_SQL")).thenReturn(resolved);
        when(scopeDAO.findAllByServiceId("svc")).thenReturn(List.of());

        ToolTestResponse resp = service.test("svc", "EXECUTE_SQL",
            new ToolTestRequest(Map.of("data_source_id", "ds-1")));

        assertThat(resp.success()).isFalse();
        assertThat(resp.error()).isNotNull();
        assertThat(resp.error().errorCategory()).isEqualTo("PARAM_ERROR");
    }

    @ParameterizedTest
    @CsvSource({
        "TOOL_NOT_FOUND, PARAM_ERROR",
        "TOOL_DISABLED, PARAM_ERROR",
        "PARAM_MISSING, PARAM_ERROR",
        "DATA_SOURCE_NOT_FOUND, PARAM_ERROR",
        "SCOPE_VIOLATION, SCOPE_ERROR",
        "SQL_POLICY_VIOLATION, PERMISSION_DENIED",
        "SQL_EXECUTION_ERROR, SQL_ERROR",
    })
    @DisplayName("ToolExecuteException → errorCategory mapped correctly")
    void shouldMapToolExecuteExceptionToCorrectCategory(ToolError toolError, String expectedCategory) {
        ToolResolver.ResolvedTool resolved = new ToolResolver.ResolvedTool(
            McpToolType.EXECUTE_SQL, true, new ExecuteSqlConfig(), true);
        when(toolResolver.resolve("svc", "EXECUTE_SQL")).thenReturn(resolved);
        when(scopeDAO.findAllByServiceId("svc")).thenReturn(List.of());
        when(toolExecutor.execute(any())).thenThrow(new ToolExecuteException(toolError, "test"));

        ToolTestResponse resp = service.test("svc", "EXECUTE_SQL",
            new ToolTestRequest(Map.of("data_source_id", "ds-1", "sql", "SELECT 1")));

        assertThat(resp.success()).isFalse();
        assertThat(resp.error()).isNotNull();
        assertThat(resp.error().errorCategory()).isEqualTo(expectedCategory);
    }
    @Test
    @DisplayName("metadata tests hide subject semantics the editor cannot read")
    void metadataTestsFilterUnreadableSubjects() {
        ToolExecutor searchExecutor = mock(ToolExecutor.class);
        when(searchExecutor.getToolType()).thenReturn(McpToolType.SEARCH_METADATA);
        McpToolTestService searchService = new McpToolTestService(toolResolver, scopeDAO, List.of(searchExecutor),
            new ToolParameterBinder(), permissionService, scopeResolver, metricService, relationSnapshotService, ontology, new McpAuditTrail(null, spool, 30));
        ToolResolver.ResolvedTool resolved = new ToolResolver.ResolvedTool(
            McpToolType.SEARCH_METADATA, true, new com.dati.mcp.domain.model.ToolConfig.SearchMetadataConfig(), true);
        when(toolResolver.resolve("svc", "SEARCH_METADATA")).thenReturn(resolved);
        com.dati.mcp.repository.po.McpServiceDataScopePO scope = new com.dati.mcp.repository.po.McpServiceDataScopePO();
        scope.setServiceId("svc");
        scope.setScopeType(com.dati.mcp.domain.model.McpDataScopeType.SUBJECT);
        scope.setReferenceId("subject-1");
        when(scopeDAO.findAllByServiceId("svc")).thenReturn(List.of(scope));
        when(permissionService.canSubject("subject-1", com.dati.permission.domain.model.Permission.VIEW)).thenReturn(false);
        when(metricService.getMetricsBySubjectIds(List.of())).thenReturn(List.of());
        when(relationSnapshotService.buildRelationDrafts(eq(List.of()), any())).thenReturn(List.of());
        ToolTestData data = new SqlExecution("SELECT 1", List.of(), null);
        when(searchExecutor.execute(any())).thenReturn(data);

        ToolTestResponse resp = searchService.test("svc", "SEARCH_METADATA",
            new ToolTestRequest(Map.of("keywords", List.of("quality"))));

        assertThat(resp.success()).isTrue();
        verify(metricService).getMetricsBySubjectIds(List.of());
        verify(relationSnapshotService).buildRelationDrafts(eq(List.of()), any());
    }

    @ParameterizedTest
    @EnumSource(value = McpToolType.class, names = {"SEARCH_METADATA", "QUERY_METRIC"})
    void draftAndPublishedToolsReceiveOnlyVisibleConcepts(McpToolType type) {
        var visible = new OntologyGraph.Node("sub", "c", "c", "Product", null, List.of(), "t", "id", null);
        var hidden = new OntologyGraph.Node("hidden", "h", "h", "Private", null, List.of(), "t2", "id", null);
        var graph = new OntologyGraph(List.of(visible), List.of(), List.of());
        var scope = new com.dati.mcp.repository.po.McpServiceDataScopePO();
        scope.setScopeType(com.dati.mcp.domain.model.McpDataScopeType.SUBJECT);
        scope.setReferenceId("sub");
        when(scopeDAO.findAllByServiceId("svc")).thenReturn(List.of(scope));
        when(permissionService.canSubject("sub", com.dati.permission.domain.model.Permission.VIEW)).thenReturn(true);
        when(ontology.buildSnapshot(List.of("sub"))).thenReturn(graph);
        when(toolResolver.resolve("svc", type.name())).thenReturn(
            new ToolResolver.ResolvedTool(type, true, type.getDefaultConfig(), true));
        var executor = mock(ToolExecutor.class);
        when(executor.getToolType()).thenReturn(type);
        when(executor.execute(any())).thenReturn(new SqlExecution("SELECT 1", List.of(), null));
        var binder = new ToolParameterBinder();
        var preview = new McpToolTestService(toolResolver, scopeDAO, List.of(executor), binder,
            permissionService, scopeResolver, metricService, relationSnapshotService, ontology, new McpAuditTrail(null, spool, 30));
        Map<String, Object> args = type == McpToolType.QUERY_METRIC
            ? Map.of("metric", "m") : Map.of("keywords", List.of("product"));
        preview.test("svc", type.name(), new ToolTestRequest(args));
        var frozen = new SnapshotContent();
        frozen.setOntology(new OntologyGraph(List.of(visible, hidden), List.of(), List.of()));
        new PublishedToolDispatcher(new SnapshotToolResolver(), binder, List.of(executor)).execute("svc", frozen,
            new SnapshotToolResolver.ResolvedTool(type, type.getDefaultConfig(), type.name()), args, null, "sub"::equals);
        var contexts = org.mockito.ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(executor, org.mockito.Mockito.times(2)).execute(contexts.capture());
        assertThat(contexts.getAllValues()).extracting(ToolExecutionContext::ontology).containsExactly(graph, graph);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void consoleMetricTestsReadTheDraftDefinition(boolean queryEnabled) {
        var subject = new com.dati.mcp.repository.po.McpServiceDataScopePO();
        subject.setScopeType(com.dati.mcp.domain.model.McpDataScopeType.SUBJECT);
        subject.setReferenceId("subject-1");
        var hidden = new com.dati.mcp.repository.po.McpServiceDataScopePO();
        hidden.setScopeType(com.dati.mcp.domain.model.McpDataScopeType.SUBJECT);
        hidden.setReferenceId("hidden");
        when(scopeDAO.findAllByServiceId("svc")).thenReturn(List.of(subject, hidden));
        when(permissionService.canSubject("subject-1", com.dati.permission.domain.model.Permission.VIEW)).thenReturn(true);
        var draft = new com.dati.semantic.domain.model.Metric();
        draft.setId("m1");
        draft.setName("Edited draft metric");
        draft.setSubjectId("subject-1");
        var node = new OntologyGraph.Node("subject-1", "c1", "draft", "Draft concept",
            null, List.of(), "t", "id", null);
        when(ontology.buildSnapshot(List.of("subject-1"))).thenReturn(
            new OntologyGraph(List.of(node), List.of(), List.of()));
        when(metricService.getMetricsBySubjectIds(List.of("subject-1"))).thenReturn(List.of(draft));
        var configs = mock(McpPrebuiltToolConfigDAO.class);
        var query = new McpPrebuiltToolConfigPO();
        query.setToolType(McpToolType.QUERY_METRIC);
        query.setEnabled(queryEnabled);
        when(configs.findByServiceIdAndToolType(eq("svc"), any())).thenAnswer(call ->
            call.getArgument(1) == McpToolType.QUERY_METRIC ? Optional.of(query) : Optional.empty());
        var resolver = new ToolResolver(configs, mock(McpCustomToolDAO.class));
        var preview = new McpToolTestService(resolver, scopeDAO, List.of(new InspectMetricExecutor(mock(MetricTrendTime.class))),
            new ToolParameterBinder(), permissionService, scopeResolver, metricService, relationSnapshotService, ontology, new McpAuditTrail(null, spool, 30));

        var result = preview.test("svc", "INSPECT_METRIC", new ToolTestRequest(Map.of("metric", "m1")));

        assertThat(result.success()).isTrue();
        var inspection = (MetricInspection) result.data();
        assertThat(inspection.metric().name()).isEqualTo("Edited draft metric");
        assertThat(inspection.ontology().concepts()).containsExactly(node);
        assertThat(inspection.example() != null).isEqualTo(queryEnabled);
    }
}
