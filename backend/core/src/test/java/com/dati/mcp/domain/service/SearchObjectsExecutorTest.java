package com.dati.mcp.domain.service;

import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.DbType;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.SearchObjectsArgs;
import com.dati.semantic.repository.dao.SubjectDAO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

@DisplayName("SearchObjectsExecutor validation tests")
class SearchObjectsExecutorTest {

    private final DataSourceService dataSources = mock(DataSourceService.class);
    private final SearchObjectsExecutor executor =
        new SearchObjectsExecutor(new ScopeValidator(mock(SubjectDAO.class)), dataSources);

    @Test
    @DisplayName("is the search_objects tool, disabled until a service enables it")
    void toolDefinition() {
        assertThat(executor.getToolType()).isEqualTo(McpToolType.SEARCH_OBJECTS);
        assertThat(McpToolType.SEARCH_OBJECTS.getToolName()).isEqualTo("search_objects");
        assertThat(McpToolType.SEARCH_OBJECTS.isPrebuilt()).isTrue();
        assertThat(McpToolType.SEARCH_OBJECTS.isDefaultEnabled()).isFalse();
        assertThat(McpToolType.SEARCH_OBJECTS.getAnnotationsJson()).isEqualTo("{\"readOnlyHint\":true}");
    }

    @Test
    @DisplayName("rejects a data source outside the service scope")
    void rejectsDataSourceOutsideScope() {
        assertThatThrownBy(() -> executor.execute(ctx(args("ds-other", "routine", null), "ds-1")))
            .isInstanceOfSatisfying(ToolExecuteException.class,
                e -> assertThat(e.getToolError()).isEqualTo(ToolError.SCOPE_VIOLATION))
            .hasMessageContaining("ds-other");
    }

    @Test
    @DisplayName("names the supported database when the data source is not MySQL")
    void rejectsNonMysqlDataSource() {
        when(dataSources.getDataSourceInternal("ds-1")).thenReturn(Optional.of(source(DbType.POSTGRESQL)));

        assertThatThrownBy(() -> executor.execute(ctx(args("ds-1", "routine", null), "ds-1")))
            .isInstanceOfSatisfying(ToolExecuteException.class,
                e -> assertThat(e.getToolError()).isEqualTo(ToolError.PARAM_INVALID))
            .hasMessageContaining("MySQL data sources only")
            .hasMessageContaining("POSTGRESQL");
    }

    @Test
    @DisplayName("refuses system schemas before connecting")
    void rejectsSystemSchema() {
        when(dataSources.getDataSourceInternal("ds-1")).thenReturn(Optional.of(source(DbType.MYSQL)));

        assertThatThrownBy(() -> executor.execute(ctx(args("ds-1", "routine", "MySQL"), "ds-1")))
            .isInstanceOfSatisfying(ToolExecuteException.class,
                e -> assertThat(e.getToolError()).isEqualTo(ToolError.SCOPE_VIOLATION))
            .hasMessageContaining("System schema MySQL");
    }

    @Test
    @DisplayName("defaults to summary detail with 50 objects per page and 5 for full DDL")
    void argumentDefaults() {
        var summary = new SearchObjectsArgs("ds-1", "table", null, null, null, null, null);
        assertThat(summary.detailLevel()).isEqualTo("summary");
        assertThat(summary.limit()).isEqualTo(50);
        assertThat(summary.offset()).isZero();
        assertThat(new SearchObjectsArgs("ds-1", "routine", null, null, "full_ddl", null, null).limit()).isEqualTo(5);
    }

    @Test
    @DisplayName("rejects a schema outside the service data scope")
    void rejectsSchemaOutsideScope() {
        when(dataSources.getDataSourceInternal("ds-1")).thenReturn(Optional.of(source(DbType.MYSQL)));
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("ds-1");
        scope.setResolvedTables(List.of(new McpResolvedTable("ds-1", "erp", "orders")));

        assertThatThrownBy(() -> executor.execute(ctx(args("ds-1", "routine", "other"), List.of(scope))))
            .isInstanceOfSatisfying(ToolExecuteException.class, e -> {
                assertThat(e.getToolError()).isEqualTo(ToolError.SCOPE_VIOLATION);
                assertThat(e.getMessage()).contains("other").contains("data scope");
            });
    }

    @Test
    @DisplayName("rejects a frozen schema carrying surrounding whitespace instead of trimming it into scope")
    void rejectsFrozenSchemaWithSurroundingWhitespace() {
        when(dataSources.getDataSourceInternal("ds-1")).thenReturn(Optional.of(source(DbType.MYSQL)));
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("ds-1");
        scope.setResolvedTables(List.of(new McpResolvedTable("ds-1", " erp ", "orders")));

        assertThatThrownBy(() -> executor.execute(ctx(args("ds-1", "routine", "erp"), List.of(scope))))
            .isInstanceOfSatisfying(ToolExecuteException.class, e -> {
                assertThat(e.getToolError()).isEqualTo(ToolError.SCOPE_VIOLATION);
                assertThat(e.getMessage()).contains("erp").contains("data scope");
            });
    }

    @Test
    @DisplayName("matches a requested schema with surrounding whitespace against a frozen table schema")
    void allowsRequestSchemaWithSurroundingWhitespace() {
        when(dataSources.getDataSourceInternal("ds-1")).thenReturn(Optional.of(source(DbType.MYSQL)));
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("ds-1");
        scope.setResolvedTables(List.of(new McpResolvedTable("ds-1", "erp", "orders")));

        try (MockedStatic<HikariPoolManager> pool = mockStatic(HikariPoolManager.class)) {
            pool.when(() -> HikariPoolManager.getQueryConnection(anyString(), any(JdbcConnector.class)))
                .thenThrow(new SQLException("connection refused", "08001"));
            assertThatThrownBy(() -> executor.execute(ctx(args("ds-1", "routine", " erp "), List.of(scope))))
                .isInstanceOfSatisfying(ToolExecuteException.class,
                    e -> assertThat(e.getToolError()).isEqualTo(ToolError.DATA_SOURCE_UNAVAILABLE));
        }
    }

    @Test
    @DisplayName("rejects when both the requested and frozen schemas carry surrounding whitespace")
    void rejectsWhenRequestAndFrozenSchemaBothCarryWhitespace() {
        when(dataSources.getDataSourceInternal("ds-1")).thenReturn(Optional.of(source(DbType.MYSQL)));
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("ds-1");
        scope.setResolvedTables(List.of(new McpResolvedTable("ds-1", " erp ", "orders")));

        assertThatThrownBy(() -> executor.execute(ctx(args("ds-1", "routine", " erp "), List.of(scope))))
            .isInstanceOfSatisfying(ToolExecuteException.class, e -> {
                assertThat(e.getToolError()).isEqualTo(ToolError.SCOPE_VIOLATION);
                assertThat(e.getMessage()).contains("erp").contains("data scope");
            });
    }

    private SearchObjectsArgs args(String dataSourceId, String objectType, String schema) {
        return new SearchObjectsArgs(dataSourceId, objectType, null, schema, null, null, null);
    }

    private ToolExecutionContext ctx(SearchObjectsArgs args, String scopedDataSourceId) {
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId(scopedDataSourceId);
        return ctx(args, List.of(scope));
    }

    private ToolExecutionContext ctx(SearchObjectsArgs args, List<McpServiceDataScope> scopes) {
        return new ToolExecutionContext("svc-1", McpToolType.SEARCH_OBJECTS, new ToolConfig.QueryMetricConfig(),
            args, scopes);
    }

    private DataSource source(DbType type) {
        var source = new DataSource();
        source.setId("ds-1");
        source.setType(type);
        source.setJdbcUrl("jdbc:unreachable://nowhere");
        source.setDefaultSchema("erp");
        return source;
    }
}
