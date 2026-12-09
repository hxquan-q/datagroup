package com.dati.semantic.domain.service;

import com.dati.TestFixtures;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.QueryMetricArgs;
import com.dati.mcp.domain.service.McpActiveSnapshotCache;
import com.dati.mcp.domain.service.PublishedToolDispatcher;
import com.dati.mcp.domain.service.ToolExecuteException;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.server.pojo.MetricExecution;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.mcp.server.resolver.SnapshotToolResolver.ResolvedTool;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AssistantGovernedQueryTest {
    private final McpServiceDAO services = mock(McpServiceDAO.class);
    private final McpActiveSnapshotCache snapshots = mock(McpActiveSnapshotCache.class);
    private final PublishedToolDispatcher tools = mock(PublishedToolDispatcher.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final AssistantGovernedQuery query = new AssistantGovernedQuery(services, snapshots, tools, permissions,
        new com.dati.mcp.audit.McpAuditTrail(null, 30));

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
        when(tools.execute(eq("service"), eq(content), eq(tool), eq(args), eq(deadline), any())).thenReturn(data);
        var result = query.query("service", args, deadline).getFirst();
        verify(permissions).requireMcpService("service", Permission.VIEW);
        assertThat(result.columns()).containsExactly("line", "count");
        assertThat(result.rows()).containsExactly(List.of("L1", 17));
        assertThat(result.evidence().name()).isEqualTo("Average order value");
        assertThat(result.evidence().code()).isEqualTo("aov");
        assertThat(result.evidence().serviceVersion()).isEqualTo(12);
        assertThat(result.evidence().dimensions()).containsExactly("category");
        assertThat(result.evidence().filters()).isEmpty();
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
        when(tools.execute(eq("service"), eq(content), eq(tool), eq(submitted), eq(123L), any())).thenReturn(data);

        var result = query.run("service", submitted, 123L);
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
        when(tools.execute(eq("service"), eq(content), eq(tool), any(), any(), any()))
            .thenThrow(new ToolExecuteException(ToolError.PARAM_INVALID, "unknown dimension workshop"));
        assertThatThrownBy(() -> query.query("service", Map.of("metric", "m1")))
            .isInstanceOfSatisfying(DatiException.class, error -> {
                assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
                assertThat(error.getMessage()).contains("Invalid parameter: unknown dimension workshop");
            });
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
