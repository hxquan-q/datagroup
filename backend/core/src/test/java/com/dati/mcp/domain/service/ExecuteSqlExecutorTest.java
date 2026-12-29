package com.dati.mcp.domain.service;

import com.dati.TestFixtures;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.db.execution.QueryTableRules;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig.ExecuteSqlConfig;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.ExecuteSqlArgs;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("ExecuteSqlExecutor tests")
class ExecuteSqlExecutorTest {

    @Mock
    private ScopeValidator scopeValidator;
    @Mock
    private com.dati.datasource.repository.dao.TableInfoDAO tableInfoDAO;

    @Mock
    private DataSourceService dataSourceService;

    private ExecuteSqlExecutor executor;

    @BeforeEach
    void setUp() {
        executor = new ExecuteSqlExecutor(scopeValidator, dataSourceService, new QueryExecutionPipeline(500, 2 * 1024 * 1024, 15, 500_000, new QueryTableRules(tableInfoDAO), TestFixtures.noRowPolicies()));
    }

    private PreparedStatement mockSuccessfulStatement() throws SQLException {
        var statement = mock(PreparedStatement.class);
        var result = mock(ResultSet.class);
        when(result.getMetaData()).thenReturn(mock(ResultSetMetaData.class));
        when(statement.executeQuery()).thenReturn(result);
        return statement;
    }

    private Connection mockConnectionWithPlan(PreparedStatement query) throws SQLException {
        var connection = mock(Connection.class);
        var explain = mock(PreparedStatement.class);
        var plan = mock(ResultSet.class);
        when(connection.prepareStatement(anyString())).thenReturn(query);
        when(connection.prepareStatement(startsWith("EXPLAIN FORMAT=JSON "))).thenReturn(explain);
        when(explain.executeQuery()).thenReturn(plan);
        when(plan.next()).thenReturn(true);
        when(plan.getString(1)).thenReturn("{\"query_block\":{}}");
        return connection;
    }

    private ToolExecutionContext ddlCtx(String sql) {
        ExecuteSqlConfig config = new ExecuteSqlConfig();
        config.getSqlPolicy().setAllowDdl(true);
        return new ToolExecutionContext("svc-1", McpToolType.EXECUTE_SQL, config,
            new ExecuteSqlArgs("ds-1", sql, null), List.of());
    }

    private ToolExecutionContext ctx(ExecuteSqlArgs args) {
        return new ToolExecutionContext("svc-1", McpToolType.EXECUTE_SQL,
            new ExecuteSqlConfig(), args, List.of());
    }

    @Test
    @DisplayName("Loads table rules once while rejecting a wide bound time window")
    void sharesTableRulesForBoundWindow() {
        when(dataSourceService.getDataSourceInternal("ds-1"))
            .thenReturn(Optional.of(TestFixtures.createTestDataSource()));
        var table = new com.dati.datasource.repository.po.TableInfoPO();
        table.setName("orders");
        table.setTimeWindowRequired(true);
        table.setTimeColumn("created_at");
        table.setMaxRangeDays(31);
        when(tableInfoDAO.findQueryGuardrailTables(TestFixtures.TEST_DATASOURCE_ID, true)).thenReturn(List.of(table));
        var ctx = ctx(new ExecuteSqlArgs("ds-1",
            "SELECT ? FROM orders WHERE created_at BETWEEN ? AND ?",
            List.of("?", "2025-01-01", "2025-12-01")));

        try (MockedStatic<HikariPoolManager> hpm = mockStatic(HikariPoolManager.class)) {
            assertThatThrownBy(() -> executor.execute(ctx)).hasMessageContaining("31 days");
            hpm.verifyNoInteractions();
        }
        verify(tableInfoDAO).findQueryGuardrailTables(TestFixtures.TEST_DATASOURCE_ID, true);
    }

    private ToolExecutionContext relatedCtx(McpToolType type, Object args) {
        var relation = new com.dati.mcp.domain.model.McpServiceSnapshot.TableRelationDraft("s", "items", "ds-1", "public",
            "items", "order_id", "orders", "ds-1", "public", "orders", "id", "MANY_TO_ONE", null, 1);
        return new ToolExecutionContext("svc-1", type, new ExecuteSqlConfig(), args, List.of(), List.of(), List.of(relation));
    }

    @Test
    @DisplayName("a join that repeats values is rejected before the database is reached, alone and in a batch")
    void repeatedValuesAreRejectedBeforeTheDatabase() {
        when(dataSourceService.getDataSourceInternal("ds-1"))
            .thenReturn(Optional.of(TestFixtures.createTestDataSource()));
        String sql = "SELECT SUM(o.amount) FROM orders o JOIN items i ON i.order_id = o.id";
        try (MockedStatic<HikariPoolManager> hpm = mockStatic(HikariPoolManager.class)) {
            assertThatThrownBy(() -> executor.execute(relatedCtx(McpToolType.EXECUTE_SQL, new ExecuteSqlArgs("ds-1", sql, null))))
                .isInstanceOfSatisfying(ToolExecuteException.class,
                    e -> assertThat(e.getToolError()).isEqualTo(ToolError.JOIN_REPEATS_VALUES));
            var batch = (com.dati.mcp.server.pojo.BatchExecution) new ExecuteQueryBatchExecutor(executor).execute(
                relatedCtx(McpToolType.EXECUTE_QUERY_BATCH,
                    new com.dati.mcp.domain.model.param.ExecuteQueryBatchArgs("ds-1", List.of(sql), null)));
            assertThat(batch.steps()).singleElement().satisfies(step -> {
                assertThat(step.success()).isFalse();
                assertThat(step.error()).contains("SUM(o.amount)", "more than once");
            });
            hpm.verifyNoInteractions();
        }
    }

    @Test
    @DisplayName("the result carries the join check")
    void resultCarriesTheJoinCheck() throws Exception {
        when(dataSourceService.getDataSourceInternal("ds-1"))
            .thenReturn(Optional.of(TestFixtures.createTestDataSource()));
        Connection conn = mockConnectionWithPlan(mockSuccessfulStatement());
        try (MockedStatic<HikariPoolManager> hpm = mockStatic(HikariPoolManager.class)) {
            hpm.when(() -> HikariPoolManager.getQueryConnection(any(), any(JdbcConnector.class))).thenReturn(conn);
            var execution = (SqlExecution) executor.execute(relatedCtx(McpToolType.EXECUTE_SQL, new ExecuteSqlArgs("ds-1",
                "SELECT SUM(i.qty) FROM orders o JOIN items i ON i.order_id = o.id", null)));
            assertThat(execution.joinCheck()).isEqualTo(com.dati.mcp.server.pojo.JoinCheck.verified);
        }
    }

    @Test
    @DisplayName("SQL policy still enforced before execution")
    void policyStillEnforced() {
        ExecuteSqlArgs args = new ExecuteSqlArgs("ds-1", "DELETE FROM orders", null);

        assertThatThrownBy(() -> executor.execute(ctx(args)))
            .isInstanceOf(ToolExecuteException.class)
            .satisfies(e -> assertThat(((ToolExecuteException) e).getErrorCategory())
                .isEqualTo("PERMISSION_DENIED"));
    }

    @Test
    @DisplayName("missing data source is reported as DATA_SOURCE_NOT_FOUND")
    void missingDataSource_shouldReportDataSourceNotFound() {
        when(dataSourceService.getDataSourceInternal("ghost")).thenReturn(Optional.empty());
        ExecuteSqlArgs args = new ExecuteSqlArgs("ghost", "SELECT * FROM orders", null);

        assertThatThrownBy(() -> executor.execute(ctx(args)))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessage("Data source not found: ghost")
            .satisfies(e -> assertThat(((ToolExecuteException) e).getErrorCategory())
                .isEqualTo("PARAM_ERROR"));

        verifyNoInteractions(scopeValidator);
    }

    @Test
    @DisplayName("scope violation still enforced")
    void scopeStillEnforced() {
        when(dataSourceService.getDataSourceInternal("ds-1"))
            .thenReturn(Optional.of(TestFixtures.createTestDataSource()));
        doThrow(new ToolExecuteException(ToolError.SCOPE_VIOLATION, "orders not in service scope"))
            .when(scopeValidator).validate(anyList(), eq("ds-1"), anySet(), anySet(), eq("public"));
        ExecuteSqlArgs args = new ExecuteSqlArgs("ds-1", "SELECT * FROM orders", null);

        assertThatThrownBy(() -> executor.execute(ctx(args)))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("not in service scope");

        verify(scopeValidator, times(1)).validate(anyList(), eq("ds-1"), anySet(), anySet(), eq("public"));
    }

    @Test
    @DisplayName("DDL is rejected even when tool policy allows it")
    void ddlIsRejectedEvenWhenPolicyAllowsIt() {
        assertThatThrownBy(() -> executor.execute(ddlCtx("CREATE TABLE tmp (id INT)")))
            .isInstanceOfSatisfying(ToolExecuteException.class,
                error -> assertThat(error.getToolError()).isEqualTo(ToolError.SQL_POLICY_VIOLATION));
        verifyNoInteractions(scopeValidator, dataSourceService, tableInfoDAO);
    }

    @Test
    @DisplayName("DDL is rejected by SQL policy when allowDdl is false")
    void ddlRejectedByPolicyWhenAllowDdlFalse() {
        ToolExecutionContext ctx = new ToolExecutionContext("svc-1", McpToolType.EXECUTE_SQL,
            new ExecuteSqlConfig(), new ExecuteSqlArgs("ds-1", "CREATE TABLE tmp (id INT)", null), List.of());

        assertThatThrownBy(() -> executor.execute(ctx))
            .isInstanceOf(ToolExecuteException.class)
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError())
                .isEqualTo(ToolError.SQL_POLICY_VIOLATION));
    }

    @Test
    @DisplayName("unparseable SQL is rejected by SQL policy")
    void unparseableSqlRejectedByPolicy() {
        ToolExecutionContext ctx = new ToolExecutionContext("svc-1", McpToolType.EXECUTE_SQL,
            new ExecuteSqlConfig(), new ExecuteSqlArgs("ds-1", "NOT A SQL STATEMENT !!!", null), List.of());

        assertThatThrownBy(() -> executor.execute(ctx))
            .isInstanceOf(ToolExecuteException.class)
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError())
                .isEqualTo(ToolError.SQL_POLICY_VIOLATION));
    }

    @Test
    @DisplayName("SELECT executes and returns results")
    void executesSelect() throws Exception {
        when(dataSourceService.getDataSourceInternal("ds-1"))
            .thenReturn(Optional.of(TestFixtures.createTestDataSource()));
        PreparedStatement stmt = mockSuccessfulStatement();
        Connection conn = mockConnectionWithPlan(stmt);

        ExecuteSqlArgs args = new ExecuteSqlArgs("ds-1", "SELECT 1", null);
        try (MockedStatic<HikariPoolManager> hpm = mockStatic(HikariPoolManager.class)) {
            hpm.when(() -> HikariPoolManager.getQueryConnection(any(), any(JdbcConnector.class))).thenReturn(conn);

            SqlExecution exec = (SqlExecution) executor.execute(ctx(args));

            assertThat(exec.executedSql()).isEqualTo("SELECT 1");
            verify(conn).prepareStatement("SELECT /*+ MAX_EXECUTION_TIME(15000) */ 1 LIMIT 501");
            assertThat(exec.results()).hasSize(1);
        }
    }

    @Test
    @DisplayName("SELECT honours max rows and reports truncation through the probe row")
    void executesSelectAndReportsTruncation() throws Exception {
        when(dataSourceService.getDataSourceInternal("ds-1"))
            .thenReturn(Optional.of(TestFixtures.createTestDataSource()));

        ResultSetMetaData meta = mock(ResultSetMetaData.class);
        when(meta.getColumnCount()).thenReturn(1);
        when(meta.getColumnLabel(1)).thenReturn("id");
        ResultSet rs = mock(ResultSet.class);
        when(rs.getMetaData()).thenReturn(meta);
        // Two rows are kept, the third one is the probe that proves truncation.
        when(rs.next()).thenReturn(true, true, true, false);
        when(rs.getObject(1)).thenReturn(42);

        PreparedStatement stmt = mock(PreparedStatement.class);
        when(stmt.executeQuery()).thenReturn(rs);

        Connection conn = mockConnectionWithPlan(stmt);

        ExecuteSqlConfig config = new ExecuteSqlConfig();
        config.setMaxRows(2);
        ToolExecutionContext ctx = new ToolExecutionContext("svc-1", McpToolType.EXECUTE_SQL, config,
            new ExecuteSqlArgs("ds-1", "SELECT id FROM orders", null), List.of());

        try (MockedStatic<HikariPoolManager> hpm = mockStatic(HikariPoolManager.class)) {
            hpm.when(() -> HikariPoolManager.getQueryConnection(any(), any(JdbcConnector.class))).thenReturn(conn);

            SqlExecution exec = (SqlExecution) executor.execute(ctx);

            // One row beyond the limit is requested from the driver to detect truncation.
            verify(stmt).setMaxRows(3);
            StatementResult.SelectResult select = (StatementResult.SelectResult) exec.results().getFirst();
            assertThat(select.rows()).hasSize(2);
            assertThat(select.returnedRows()).isEqualTo(2);
            assertThat(select.truncated()).isTrue();
            assertThat(select.notice()).isNotBlank();
        }
    }

    @Test
    @DisplayName("unlimited tool settings retain the pipeline cap")
    void unlimitedToolRowsRetainPipelineCap() throws Exception {
        when(dataSourceService.getDataSourceInternal("ds-1"))
            .thenReturn(Optional.of(TestFixtures.createTestDataSource()));
        PreparedStatement stmt = mockSuccessfulStatement();
        Connection conn = mockConnectionWithPlan(stmt);

        ExecuteSqlConfig config = new ExecuteSqlConfig();
        config.setMaxRows(0);
        ToolExecutionContext ctx = new ToolExecutionContext("svc-1", McpToolType.EXECUTE_SQL, config,
            new ExecuteSqlArgs("ds-1", "SELECT 1", null), List.of());

        try (MockedStatic<HikariPoolManager> hpm = mockStatic(HikariPoolManager.class)) {
            hpm.when(() -> HikariPoolManager.getQueryConnection(any(), any(JdbcConnector.class))).thenReturn(conn);

            executor.execute(ctx);

            verify(stmt).setMaxRows(501);
        }
    }
}
