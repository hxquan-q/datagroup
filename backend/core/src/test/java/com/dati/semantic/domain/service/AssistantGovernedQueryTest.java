package com.dati.semantic.domain.service;

import com.dati.TestFixtures;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot.DataScopeDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.QueryMetricArgs;
import com.dati.mcp.domain.service.InAppSqlGuard;
import com.dati.mcp.domain.service.McpActiveSnapshotCache;
import com.dati.mcp.domain.service.PublishedMetricResolver;
import com.dati.mcp.domain.service.PublishedToolDispatcher;
import com.dati.mcp.domain.service.PublishedToolDispatcher.VisibleScopes;
import com.dati.mcp.domain.service.ToolExecuteException;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.server.pojo.MetricExecution;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.mcp.server.pojo.JoinCheck;
import com.dati.mcp.server.pojo.SearchHit;
import com.dati.mcp.server.pojo.TableMetadata;
import com.dati.datasource.domain.model.ColumnDef;
import com.dati.datasource.domain.model.DataSourceDef;
import com.dati.datasource.domain.model.TableDef;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryKind;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryReference;
import com.dati.mcp.server.resolver.SnapshotToolResolver.ResolvedTool;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.common.JsonUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AssistantGovernedQueryTest {
    private final McpServiceDAO services = mock(McpServiceDAO.class);
    private final McpActiveSnapshotCache snapshots = mock(McpActiveSnapshotCache.class);
    private final PublishedToolDispatcher tools = mock(PublishedToolDispatcher.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final InAppSqlGuard guard = mock(InAppSqlGuard.class);
    private final AssistantGovernedQuery query = new AssistantGovernedQuery(services, snapshots, tools, permissions,
        new com.dati.mcp.audit.McpAuditTrail(null, new com.dati.mcp.audit.LogSpool("target/test-spool"), 30), guard);

    @Test
    void anUnpublishedServiceReportsTheMissingSnapshot() {
        when(services.findById("draft")).thenReturn(Optional.of(TestFixtures.createTestMcpServicePO()));
        assertThatThrownBy(() -> query.search("draft", "", null))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.MS_SERVICE_NOT_PUBLISHED));
        assertThatThrownBy(() -> query.query("draft", Map.of("metric", "m1")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.MS_SERVICE_NOT_PUBLISHED));
    }

    @Test
    void queriesOnlyThroughTheExistingMetricPathAndReturnsRowsWithoutSql() {
        var content = stubActiveSnapshot();
        Map<String, Object> args = Map.of("metric", "m1");
        var select = StatementResult.select(List.of("line", "count"), List.of(List.of("L1", 17)), false);
        var metric = new MetricExecution.MetricInfo("m1", "subject", "aov", "Average order value", null,
            null, "day", "sold_on", "UTC", List.of("category"), 3);
        var data = new MetricExecution(metric, Map.of("grant", "internal"), List.of("category"),
            new SqlExecution("SELECT private", List.of(select), null));
        long deadline = 123L;
        var type = McpToolType.QUERY_METRIC;
        var tool = new ResolvedTool(type, type.getDefaultConfig(), type.getToolName());
        when(tools.resolve(content, type.getToolName())).thenReturn(Optional.of(tool));
        when(tools.execute(eq("service"), eq(content), eq(tool), eq(args), eq(deadline))).thenReturn(data);
        var result = query.query("service", args, deadline).getFirst();
        verify(permissions).requireMcpService("service", Permission.VIEW);
        assertThat(result.columns()).containsExactly("line", "count");
        assertThat(result.rows()).containsExactly(List.of("L1", 17));
        assertThat(result.evidence().name()).isEqualTo("Average order value");
        assertThat(result.evidence().code()).isEqualTo("aov");
        assertThat(result.evidence().serviceVersion()).isEqualTo(12);
        assertThat(result.evidence().timeGrain()).isNull();
        assertThat(result.evidence().dimensions()).containsExactly("category");
        assertThat(result.evidence().filters()).isEmpty();
    }

    @Test
    void trendEvidenceUsesTheExecutedGroupingAndKeepsTheOriginalTimeWindowOnReplay() {
        var content = stubActiveSnapshot();
        var tool = stubTool(content, McpToolType.QUERY_METRIC);
        var window = Map.<String, Object>of("start_time", "2026-12-07", "end_time", "2026-12-21");
        var args = new QueryMetricArgs("yield", window, List.of(), "week", null, null);
        var metric = new MetricExecution.MetricInfo("yield", "s1", "fpy", "Yield", null, null,
            "day", "checked_at", "Asia/Shanghai", List.of(), 2);
        var row = StatementResult.select(List.of("bucket_start", "metric_value"), List.of(List.of("2026-12-07", 25)), false);
        var value = com.dati.common.template.PreparedSql.ParameterUse.VALUE;
        var executed = new MetricExecution(metric, window, List.of(),
            new SqlExecution("SELECT", List.of(row), null, Map.of("start_time", value, "end_time", value)),
            "week", Map.of(), args);
        var arguments = Map.<String, Object>of("metric", "yield", "time_grain", "week", "arguments", window);
        when(tools.execute(eq("service"), eq(content), eq(tool), eq(arguments), any())).thenReturn(executed);
        var live = query.run(query.active("service"), arguments, null);
        var evidence = live.results().getFirst().evidence();
        assertThat(JsonUtils.parseJson(JsonUtils.toJson(evidence)).path("time_grain").asText()).isEqualTo("week");
        assertThat(evidence.filters()).isEqualTo(window);
        assertThat(evidence.timeZone()).isEqualTo("Asia/Shanghai");
        var ref = new QueryReference("q", "service", "s1", live.replayArguments());
        assertThat(query.rerun(new AssistantGovernedQuery.SavedQuery(ref, null), null).getFirst().evidence())
            .isEqualTo(evidence);
        verify(tools, times(2)).execute(eq("service"), eq(content), eq(tool), eq(arguments), any());
    }

    @Test
    void replayUsesOnlyTheValidatedInputsAndCanonicalMetricReturnedByTheExecutor() {
        var content = stubActiveSnapshot();
        Map<String, Object> submitted = Map.of("metric", "yield", "arguments",
            Map.of("line", List.of("denied", "allowed"), "unused", Map.of("private", "not needed")));
        var replay = new QueryMetricArgs("m1", Map.of("line", List.of("allowed")), List.of());
        var select = StatementResult.select(List.of("count"), List.of(List.of(17)), false);
        var metric = new MetricExecution.MetricInfo("m1", "subject", "yield", "Yield", null,
            null, "day", "sold_on", "UTC", List.of(), 1);
        var data = new MetricExecution(metric, Map.of("line", List.of("allowed"), "grant", "internal"), List.of(),
            new SqlExecution("SELECT private", List.of(select), null,
                Map.of("line", com.dati.common.template.PreparedSql.ParameterUse.VALUE)), replay);
        var type = McpToolType.QUERY_METRIC;
        var tool = new ResolvedTool(type, type.getDefaultConfig(), type.getToolName());
        when(tools.resolve(content, type.getToolName())).thenReturn(Optional.of(tool));
        when(tools.execute(eq("service"), eq(content), eq(tool), eq(submitted), eq(123L))).thenReturn(data);

        var result = query.run(query.active("service"), submitted, 123L);
        assertThat(result.results().getFirst().evidence().filters()).containsExactlyEntriesOf(Map.of("line", List.of("allowed")));
        assertThat(result.replayArguments())
            .containsExactlyInAnyOrderEntriesOf(Map.of("metric", "m1", "arguments", Map.of("line", List.of("allowed"))));
    }

    @Test
    void aModelCannotSupplyAnArbitraryServiceOrSql() {
        assertThatThrownBy(() -> query.query(null, Map.of("metric", "m1"))).isInstanceOf(DatiException.class);
        assertThatThrownBy(() -> query.query("service", Map.of("sql", "SELECT 1"))).isInstanceOf(DatiException.class);
        verifyNoInteractions(tools);
    }

    @Test
    void queryAndRerunRequireViewEvenWithAnActiveSnapshot() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
            .when(permissions).requireMcpService("service", Permission.VIEW);
        assertThatThrownBy(() -> query.query("service", Map.of("metric", "m1")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        verifyNoInteractions(services, snapshots, tools);
    }

    @Test
    void aToolDisabledInTheActiveSnapshotCannotRun() {
        stubActiveSnapshot();
        assertThatThrownBy(() -> query.query("service", Map.of("metric", "m1")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.MS_TOOL_DISABLED));
    }

    @Test
    void aToolErrorKeepsItsSpecificReason() {
        var content = stubActiveSnapshot();
        var type = McpToolType.QUERY_METRIC;
        var tool = new ResolvedTool(type, type.getDefaultConfig(), type.getToolName());
        when(tools.resolve(content, type.getToolName())).thenReturn(Optional.of(tool));
        when(tools.execute(eq("service"), eq(content), eq(tool), any(), any()))
            .thenThrow(new ToolExecuteException(ToolError.PARAM_INVALID, "unknown dimension workshop"));
        assertThatThrownBy(() -> query.query("service", Map.of("metric", "m1")))
            .isInstanceOfSatisfying(DatiException.class, error -> {
                assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
                assertThat(error.getMessage()).contains("Invalid parameter: unknown dimension workshop");
            });
    }

    @Test
    void aResultNarrowedByDataPermissionsSaysSo() {
        var content = stubActiveSnapshot();
        var type = McpToolType.QUERY_METRIC;
        var tool = new ResolvedTool(type, type.getDefaultConfig(), type.getToolName());
        when(tools.resolve(content, type.getToolName())).thenReturn(Optional.of(tool));
        var filtered = StatementResult.select(List.of("count"), List.of(), false).withRowFiltered(true);
        when(tools.execute(eq("service"), eq(content), eq(tool), any(), any()))
            .thenReturn(new MetricExecution(null, Map.of(), List.of(), new SqlExecution("SELECT", List.of(filtered), null)));

        var result = query.query("service", Map.of("metric", "m1")).getFirst();
        assertThat(result.rowFiltered()).isTrue();
        assertThat(JsonUtils.toJson(result)).contains("\"row_filtered\":true");
    }

    @Test
    void aMetricSqlRejectedByPolicyIsNotReportedAsADataPermission() {
        var content = stubActiveSnapshot();
        var type = McpToolType.QUERY_METRIC;
        var tool = new ResolvedTool(type, type.getDefaultConfig(), type.getToolName());
        when(tools.resolve(content, type.getToolName())).thenReturn(Optional.of(tool));
        when(tools.execute(eq("service"), eq(content), eq(tool), any(), any()))
            .thenThrow(new ToolExecuteException(ToolError.SQL_POLICY_VIOLATION, "multi-statement not allowed"));
        assertThatThrownBy(() -> query.query("service", Map.of("metric", "m1")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER));
    }

    @ParameterizedTest
    @EnumSource(value = ToolError.class, names = {"ROW_PERMISSION_DENIED", "USER_IDENTITY_REQUIRED",
        "ROW_POLICY_ENFORCEMENT_FAILED"})
    void aQueryRefusedByDataPermissionsReportsAPermissionError(ToolError refusal) {
        var content = stubActiveSnapshot();
        var type = McpToolType.QUERY_METRIC;
        var tool = new ResolvedTool(type, type.getDefaultConfig(), type.getToolName());
        when(tools.resolve(content, type.getToolName())).thenReturn(Optional.of(tool));
        when(tools.execute(eq("service"), eq(content), eq(tool), any(), any()))
            .thenThrow(new ToolExecuteException(refusal, "line"));
        assertThatThrownBy(() -> query.query("service", Map.of("metric", "m1")))
            .isInstanceOfSatisfying(DatiException.class, error -> {
                assertThat(error.getCode()).isEqualTo(ErrorCode.MS_QUERY_PERMISSION_DENIED);
                assertThat(error.getStatus()).isEqualTo(403);
            });
    }

    @Test
    void publishedCatalogRequiresBothBindingAndCurrentAccess() {
        var content = stubActiveSnapshot();
        content.setDataScopes(List.of(new com.dati.mcp.domain.model.McpServiceSnapshot.DataScopeDraft(
            "service", com.dati.mcp.domain.model.McpDataScopeType.SUBJECT, "s1")));
        content.setMetrics(List.of(metric("s1"), metric("s2")));
        when(permissions.canSubject("s1", Permission.VIEW)).thenReturn(true, false);
        when(permissions.canSubject("s2", Permission.VIEW)).thenReturn(true);
        assertThat(query.search("service", "", null)).extracting(item -> item.subjectId()).containsExactly("s1");
        assertThat(query.search("service", "", null)).isEmpty();
        assertThatThrownBy(() -> query.detail("service", "s2")).isInstanceOf(DatiException.class);
    }

    private static com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft metric(String id) {
        return new com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft(id, id, "ds", id, "Yield", null,
            List.of(), null, null, null, "UTC", List.of(), List.of(), null, null, null, "SELECT 1", List.of(), 10, 10, 1);
    }

    private ResolvedTool stubTool(SnapshotContent content, McpToolType type) {
        var tool = new ResolvedTool(type, type.getDefaultConfig(), type.getToolName());
        when(tools.resolve(content, type.getToolName())).thenReturn(Optional.of(tool));
        return tool;
    }

    private static List<McpServiceDataScope> scopeItems(SnapshotContent content) {
        return content.getDataScopes().stream().map(draft -> {
            var scope = new McpServiceDataScope();
            scope.setScopeType(draft.scopeType());
            scope.setReferenceId(draft.referenceId());
            return scope;
        }).toList();
    }

    @Test
    void metricRerunResolvesOnlyMetricsInTheOriginalSubject() {
        var content = stubActiveSnapshot();
        content.setDataScopes(List.of(new DataScopeDraft("service", McpDataScopeType.SUBJECT, "s1"),
            new DataScopeDraft("service", McpDataScopeType.SUBJECT, "s2")));
        content.setMetrics(List.of(metric("s1"), metric("s2")));
        when(permissions.canSubject(any(), eq(Permission.VIEW))).thenReturn(true);
        var scopes = scopeItems(content);
        when(tools.visibleScopes("service", content)).thenReturn(new VisibleScopes(false, scopes, List.of("s1", "s2")));
        var tool = stubTool(content, McpToolType.QUERY_METRIC);
        when(tools.execute(eq("service"), eq(content), eq(tool), any(), any(), any())).thenAnswer(call -> {
            Map<String, Object> args = call.getArgument(3);
            VisibleScopes visible = call.getArgument(5);
            var metric = PublishedMetricResolver.resolve(visible.metrics(content), (String) args.get("metric"));
            var row = StatementResult.select(List.of("metric"), List.of(List.of(metric.metricId())), false);
            return new MetricExecution(null, Map.of(), List.of(), new SqlExecution("SELECT", List.of(row), null));
        });

        var selected = new QueryReference("q", QueryKind.metric, "service", "s1", Map.of("metric", "s1"));
        assertThat(query.rerun(new AssistantGovernedQuery.SavedQuery(selected, "s1"), null).getFirst().rows())
            .containsExactly(List.of("s1"));
        var other = new QueryReference("q", QueryKind.metric, "service", "s2", Map.of("metric", "s2"));
        assertThatThrownBy(() -> query.rerun(new AssistantGovernedQuery.SavedQuery(other, "s1"), null))
            .isInstanceOf(AssistantGovernedQuery.ToolRefused.class).hasMessageContaining("Metric not found: s2");
    }

    @Test
    void aSelectedSubjectLimitsToolInputsAndRerunsEvenForAnAdministrator() {
        var content = stubActiveSnapshot();
        content.setDataScopes(List.of(new DataScopeDraft("service", McpDataScopeType.SUBJECT, "s1"),
            new DataScopeDraft("service", McpDataScopeType.SUBJECT, "s2"),
            new DataScopeDraft("service", McpDataScopeType.DATA_SOURCE, "ds")));
        content.setMetrics(List.of(metric("s1"), metric("s2")));
        when(permissions.canSubject(any(), eq(Permission.VIEW))).thenReturn(true);
        var all = scopeItems(content);
        when(tools.visibleScopes("service", content)).thenReturn(new VisibleScopes(true, all, List.of("s1", "s2")));
        var selected = new VisibleScopes(false, List.of(all.getFirst()), List.of("s1"));
        var active = query.active("service").inSubject("s1");
        assertThat(active.metrics()).extracting(item -> item.subjectId()).containsExactly("s1");
        assertThatThrownBy(() -> query.detail(active, "s2")).isInstanceOf(DatiException.class);

        var search = stubTool(content, McpToolType.SEARCH_METADATA);
        when(tools.execute(eq("service"), eq(content), eq(search), any(), any(), eq(selected)))
            .thenReturn(new SearchHit(List.of("orders"), List.of(), List.of()));
        query.searchTables(active, List.of("orders"), null);
        verify(tools).execute(eq("service"), eq(content), eq(search), any(), any(), eq(selected));

        var sql = stubTool(content, McpToolType.EXECUTE_SQL);
        when(guard.inspect(eq("service"), eq(content), eq(selected), eq("ds"), eq("SELECT 1"), eq(null)))
            .thenReturn(new InAppSqlGuard.Inspection("Shop", List.of("shop.orders"), Set.of("s1"), true,
                Map.of(), Map.of(), false));
        when(tools.execute(eq("service"), eq(content), eq(sql), any(), eq(9L), eq(selected)))
            .thenReturn(new SqlExecution("SELECT 1", List.of(StatementResult.select(
                List.of("n"), List.of(List.of(1)), false)), null, Map.of(), JoinCheck.not_needed));
        var ref = new QueryReference("q", QueryKind.sql, "service", "s1",
            Map.of("data_source_id", "ds", "sql", "SELECT 1"));
        var saved = new AssistantGovernedQuery.SavedQuery(ref, "s1");
        assertThat(query.rerun(saved, 9L)).hasSize(1);
        verify(guard).inspect(eq("service"), eq(content), eq(selected), any(), any(), eq(null));
        verify(tools).execute(eq("service"), eq(content), eq(sql), any(), eq(9L), eq(selected));
        when(permissions.canSubject("s1", Permission.VIEW)).thenReturn(false);
        assertThatThrownBy(() -> query.rerun(saved, 9L)).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        assertThat(content.getDataScopes()).hasSize(3);
    }

    @Test
    void publishingExecuteSqlOpensTheMetadataToolsItNeeds() {
        var content = stubActiveSnapshot();
        var active = query.active("service");
        assertThat(query.sqlAvailable(active)).isFalse();
        assertThatThrownBy(() -> query.searchTables(active, List.of("orders"), null))
            .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.MS_TOOL_DISABLED));
        stubTool(content, McpToolType.EXECUTE_SQL);
        assertThat(query.sqlAvailable(active)).isTrue();
        when(tools.execute(eq("service"), eq(content), any(), any(), any()))
            .thenReturn(new SearchHit(List.of("orders"), List.of(), List.of()));
        assertThat(query.searchTables(active, List.of("orders"), null).view()).containsKey("tables");
    }

    @Test
    void aStoredSqlQueryRerunsThroughTheGuardWithoutTheSchemaStep() {
        var content = stubActiveSnapshot();
        var tool = stubTool(content, McpToolType.EXECUTE_SQL);
        when(guard.inspect(eq("service"), eq(content), any(), eq("ds"), eq("SELECT 1"), eq(null))).thenReturn(
            new InAppSqlGuard.Inspection("Shop", List.of("shop.orders"), Set.of("s2", "s1"), true, Map.of(), Map.of(), false));
        when(guard.rowLimit(1000)).thenReturn(500);
        when(tools.execute(eq("service"), eq(content), eq(tool), any(), eq(9L), any())).thenReturn(new SqlExecution("SELECT 1",
            List.of(StatementResult.select(List.of("n"), List.of(List.of(1)), false)), null, Map.of(), JoinCheck.verified));
        var reference = new QueryReference("q", QueryKind.sql, "service", "s1", Map.of("data_source_id", "ds", "sql", "SELECT 1"));

        var result = query.rerun(new AssistantGovernedQuery.SavedQuery(reference, null), 9L).getFirst();

        assertThat(result.kind()).isEqualTo(QueryKind.sql);
        assertThat(result.evidence()).isNull();
        assertThat(result.sqlEvidence().sql()).isEqualTo("SELECT 1");
        assertThat(result.sqlEvidence().rowLimit()).isEqualTo(50);
        assertThat(result.sqlEvidence().serviceVersion()).isEqualTo(12);
        assertThat(result.sqlEvidence().joinCheck()).isEqualTo(JoinCheck.verified);
        var run = query.runSql(query.active("service"), "ds", "SELECT 1", null, 9L);
        assertThat(run.subjects()).containsExactlyInAnyOrder("s1", "s2");
        assertThat(run.subjectId()).isEqualTo("s1");
    }

    @Test
    void sqlRefusedByTheGuardNeverReachesTheTool() {
        var content = stubActiveSnapshot();
        stubTool(content, McpToolType.EXECUTE_SQL);
        when(guard.inspect(any(), any(), any(), any(), any(), any()))
            .thenThrow(new ToolExecuteException(ToolError.USER_RESTRICTED_DATA));
        var reference = new QueryReference("q", QueryKind.sql, "service", "s1", Map.of("data_source_id", "ds", "sql", "SELECT 1"));
        assertThatThrownBy(() -> query.rerun(new AssistantGovernedQuery.SavedQuery(reference, null), 9L))
            .isInstanceOfSatisfying(AssistantGovernedQuery.ToolRefused.class, e -> {
            assertThat(e.toolError()).isEqualTo(ToolError.USER_RESTRICTED_DATA);
            assertThat(e.getStatus()).isEqualTo(403);
        });
        verify(tools, never()).execute(any(), any(), any(), any(), any(), any());
    }

    @Test
    void metadataToolsNeverReturnSensitiveSampleValues() {
        var content = stubActiveSnapshot();
        var columns = List.of(new ColumnDef("phone", "VARCHAR", null, List.of(), List.of("13800000000")),
            new ColumnDef("region", "VARCHAR", null, List.of(), List.of("North")));
        var table = new TableDef("customers", "shop", null, List.of(), columns);
        var search = stubTool(content, McpToolType.SEARCH_METADATA);
        var schema = stubTool(content, McpToolType.GET_TABLE_INFO);
        when(tools.execute(eq("service"), eq(content), eq(search), any(), any()))
            .thenReturn(new SearchHit(List.of("c"), List.of(new DataSourceDef("ds", "Shop", "H2", "shop", null, List.of(table))), List.of()));
        when(tools.execute(eq("service"), eq(content), eq(schema), any(), any()))
            .thenReturn(new TableMetadata(List.of(table)));
        when(guard.restrictedTables("service", content)).thenReturn(item -> false);
        when(guard.withoutProtectedSamples(eq("customers"), any(), eq(false))).thenReturn(List.of(
            new ColumnDef("phone", "VARCHAR", null, List.of(), List.of()), columns.get(1)));

        var found = query.searchTables(query.active("service"), List.of("c"), null);
        var described = query.describeTables(query.active("service"), "ds", List.of(Map.of("table", "customers")), null);

        assertThat(JsonUtils.toJson(found.view())).contains("customers").doesNotContain("13800000000");
        assertThat(found.described()).isEmpty();
        assertThat(JsonUtils.toJson(described.view())).contains("North", "\"sensitive\":true").doesNotContain("13800000000");
        assertThat(described.described()).containsExactly(new InAppSqlGuard.SourceTable("ds", "shop", "customers"));
    }

    @Test
    void theSensitiveFlagOfANameFollowsItsTable() {
        var content = stubActiveSnapshot();
        var columns = List.of(new ColumnDef("name", "VARCHAR", null, List.of(), List.of()),
            new ColumnDef("org_name", "VARCHAR", null, List.of(), List.of()));
        var tables = List.of(new TableDef("product", "shop", null, List.of(), columns),
            new TableDef("customers", "shop", null, List.of(), columns));
        stubTool(content, McpToolType.SEARCH_METADATA);
        when(tools.execute(eq("service"), eq(content), any(), any(), any())).thenReturn(
            new SearchHit(List.of("c"), List.of(new DataSourceDef("ds", "Shop", "H2", "shop", null, tables)), List.of()));

        var view = JsonUtils.parseJson(JsonUtils.toJson(
            query.searchTables(query.active("service"), List.of("c"), null).view())).path("tables");

        assertThat(view.get(0).path("columns").toString()).doesNotContain("sensitive");
        assertThat(view.get(1).path("columns").get(0).path("sensitive").asBoolean()).isTrue();
        assertThat(view.get(1).path("columns").get(1).has("sensitive")).isFalse();
    }

    @Test
    void databaseErrorsKeepTheirNameWithoutConnectionDetails() {
        var content = stubActiveSnapshot();
        var tool = stubTool(content, McpToolType.QUERY_METRIC);
        when(tools.execute(eq("service"), eq(content), eq(tool), any(), any())).thenThrow(new ToolExecuteException(
            ToolError.SQL_EXECUTION_ERROR, "SELECT command denied to user 'reader'@'10.0.0.8' at jdbc:mysql://db.internal/shop"));
        assertThatThrownBy(() -> query.query("service", Map.of("metric", "m1")))
            .isInstanceOfSatisfying(AssistantGovernedQuery.ToolRefused.class, e -> {
                assertThat(e.toolError()).isEqualTo(ToolError.SQL_EXECUTION_ERROR);
                assertThat(e.toolMessage()).contains("command denied").doesNotContain("reader", "10.0.0.8", "db.internal");
            });
    }

    @Test
    void disabledServiceCannotUseAStoredSnapshot() {
        stubActiveSnapshot();
        services.findById("service").orElseThrow().setStatus(McpServiceStatus.DISABLED);
        assertThatThrownBy(() -> query.search("service", "", null)).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.MS_SERVICE_STATUS_INVALID));
        verifyNoInteractions(tools);
    }

    @Test
    void conceptSearchRequiresVisibleTagsInTheRequestedSubject() {
        var content = stubActiveSnapshot();
        content.setDataScopes(List.of(new com.dati.mcp.domain.model.McpServiceSnapshot.DataScopeDraft(
            "service", com.dati.mcp.domain.model.McpDataScopeType.SUBJECT, "s1")));
        content.setMetrics(List.of(metric("s1"), metric("s2")));
        content.setOntology(new com.dati.semantic.domain.model.OntologyGraph(
            List.of(new com.dati.semantic.domain.model.OntologyGraph.Node("s1", "c", "station", "Station", null,
                List.of("workshop"), null, null, null)), List.of(),
            List.of(new com.dati.semantic.domain.model.OntologyGraph.MetricTag("s1", "s1", "c"))));
        when(permissions.canSubject("s1", Permission.VIEW)).thenReturn(true);
        assertThat(query.search("service", "workshop", null)).extracting(item -> item.subjectId()).containsExactly("s1");
        assertThat(query.search("service", "workshop", "s2")).isEmpty();
        when(permissions.canSubject("s1", Permission.VIEW)).thenReturn(false);
        assertThat(query.search("service", "workshop", null)).isEmpty();
    }

    private SnapshotContent stubActiveSnapshot() {
        McpServicePO service = TestFixtures.createTestMcpServicePO();
        service.setStatus(McpServiceStatus.PUBLISHED);
        service.setActiveVersionId("v1");
        service.setActiveVersionNumber(12);
        var content = new SnapshotContent();
        when(services.findById("service")).thenReturn(Optional.of(service));
        when(snapshots.get("service", "v1")).thenReturn(content);
        return content;
    }
}
