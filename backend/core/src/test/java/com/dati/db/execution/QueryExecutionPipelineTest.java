package com.dati.db.execution;

import com.dati.TestFixtures;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.db.DbType;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.service.ToolExecuteException;
import com.dati.mcp.server.pojo.StatementResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class QueryExecutionPipelineTest {
    private final TableInfoDAO tables = mock(TableInfoDAO.class);
    private final QueryExecutionPipeline pipeline =
        new QueryExecutionPipeline(500, 2 * 1024 * 1024, 15, 500_000, new QueryTableRules(tables), TestFixtures.noRowPolicies());
    private final DataSource source = new DataSource();

    @BeforeEach
    void createData() throws Exception {
        source.setId(UUID.randomUUID().toString());
        source.setJdbcUrl("jdbc:h2:mem:" + source.getId() + ";DB_CLOSE_DELAY=-1");
        source.setUsername("sa");
        source.setPassword("");
        source.setType(DbType.UNKNOWN);
        try (var connection = DriverManager.getConnection(source.getJdbcUrl(), "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE observations (id INT, payload VARCHAR)");
            statement.execute("INSERT INTO observations VALUES (1, 'small'), (2, 'small'), (3, 'small')");
        }
    }

    @AfterEach
    void closePool() {
        HikariPoolManager.close(new JdbcConnector(source));
    }

    @Test
    void rejectsWritesEvenWhenCallerPolicyWouldAllowThem() {
        assertThatThrownBy(() -> execute("DELETE FROM observations", List.of(), 1))
            .isInstanceOfSatisfying(ToolExecuteException.class,
                e -> assertThat(e.getToolError()).isEqualTo(ToolError.SQL_POLICY_VIOLATION));
        assertThat(execute("SELECT COUNT(*) FROM observations", List.of(), 1).rows().getFirst().getFirst())
            .isEqualTo(3L);
    }

    @Test
    void rejectsSystemSchemasBeforeCallerScopeOrDatabaseExecution() {
        assertThatThrownBy(() -> pipeline.execute(source, "SELECT * FROM information_schema.tables",
            List.of(), 1, 10, 0, ignored -> { throw new AssertionError("scope ran before AST checks"); }))
            .isInstanceOfSatisfying(ToolExecuteException.class,
                e -> assertThat(e.getToolError()).isEqualTo(ToolError.SQL_POLICY_VIOLATION));
    }

    @Test
    void preservesBindingsAndProbesOneRowBeyondTheRowCap() {
        var capped = execute("SELECT id FROM observations WHERE id > ? ORDER BY id", List.of(1), 1);
        assertThat(capped.rows()).containsExactly(List.of(2));
        assertThat(capped.truncated()).isTrue();

        var limited = execute("SELECT id FROM observations WHERE id > ? ORDER BY id LIMIT ?", List.of(1, 1), 1);
        assertThat(limited.rows()).containsExactly(List.of(2));
        assertThat(limited.truncated()).isFalse();
    }

    @Test
    void returnsDateAndTimestampColumnsAsZoneFreeLocalValues() {
        var result = execute("SELECT DATE '2026-11-25' AS d, TIMESTAMP '2026-11-25 08:30:00' AS ts", List.of(), 1);

        assertThat(result.rows()).containsExactly(
            List.of(LocalDate.of(2026, 11, 25), LocalDateTime.of(2026, 11, 25, 8, 30)));
        assertThat(JsonUtils.toJson(result.rows())).isEqualTo("[[\"2026-11-25\",\"2026-11-25T08:30:00\"]]");
    }

    @Test
    void dropsARowThatWouldExceedTheByteCap() {
        var result = execute("SELECT REPEAT('é', 1100000) AS payload", List.of(), 5);
        assertThat(result.rows()).isEmpty();
        assertThat(result.truncated()).isTrue();
    }

    @Test
    void omittedHeaderDoesNotClaimAnEmptyQueryMatchedRows() {
        var tinyBudget = new QueryExecutionPipeline(5, 8, 15, 500_000, new QueryTableRules(tables), TestFixtures.noRowPolicies());
        var result = tinyBudget.execute(source, "SELECT id AS long_column_label FROM observations WHERE id = 0",
            List.of(), 5, 15, 500_000, analysis -> {}).getFirst();
        assertThat(result.truncated()).isTrue();
        assertThat(result.rows()).isEmpty();
        assertThat(result.notice()).contains("byte limit").doesNotContain("More rows match");
    }

    @Test
    void requiresTimeWindowBeforeOpeningAQueryConnection() {
        var rule = new TableInfoPO();
        rule.setName("observations");
        rule.setTimeWindowRequired(true);
        rule.setTimeColumn("observed_at");
        rule.setMaxRangeDays(7);
        when(tables.findQueryGuardrailTables(source.getId(), false)).thenReturn(List.of(rule));
        try (var pools = mockStatic(HikariPoolManager.class)) {
            assertThatThrownBy(() -> execute("SELECT * FROM observations", List.of(), 1))
                .hasMessageContaining("observed_at").hasMessageContaining("7 days");
            pools.verifyNoInteractions();
        }
    }

    @Test
    void rejectsExpensivePostgresScanBeforeCreatingQueryStatement() throws Exception {
        source.setType(DbType.POSTGRESQL);
        var connection = mock(Connection.class);
        var explain = mock(PreparedStatement.class);
        var plan = mock(ResultSet.class);
        when(connection.prepareStatement("EXPLAIN (FORMAT JSON) SELECT id FROM observations")).thenReturn(explain);
        when(explain.executeQuery()).thenReturn(plan);
        when(plan.next()).thenReturn(true);
        when(plan.getString(1)).thenReturn("""
            [{"Plan":{"Node Type":"Gather","Plans":[{"Node Type":"Seq Scan",
            "Relation Name":"observations","Plan Rows":600000}]}}]
            """);
        try (var pools = mockStatic(HikariPoolManager.class)) {
            pools.when(() -> HikariPoolManager.getQueryConnection(source.getId(), new JdbcConnector(source)))
                .thenReturn(connection);
            assertThatThrownBy(() -> execute("SELECT id FROM observations", List.of(), 1))
                .isInstanceOfSatisfying(ToolExecuteException.class, e -> {
                    assertThat(e.getToolError()).isEqualTo(ToolError.SCAN_LIMIT_EXCEEDED);
                    assertThat(e).hasMessageContaining("observations");
                });
            var order = inOrder(connection, explain);
            order.verify(connection).prepareStatement("EXPLAIN (FORMAT JSON) SELECT id FROM observations");
            order.verify(explain).setQueryTimeout(10);
            order.verify(explain).executeQuery();
            order.verify(connection).close();
            order.verifyNoMoreInteractions();
        }
    }

    @Test
    void setsLocalPostgresTimeoutAfterExplainAndBeforeLimitedQuery() throws Exception {
        source.setType(DbType.POSTGRESQL);
        var connection = mock(Connection.class);
        var explain = mock(PreparedStatement.class);
        var plan = mock(ResultSet.class);
        var settings = mock(Statement.class);
        var query = mock(PreparedStatement.class);
        var result = mock(ResultSet.class);
        var sql = "SELECT id FROM observations";
        when(connection.prepareStatement("EXPLAIN (FORMAT JSON) " + sql)).thenReturn(explain);
        when(explain.executeQuery()).thenReturn(plan);
        when(plan.next()).thenReturn(true);
        when(plan.getString(1)).thenReturn("[{\"Plan\":{\"Node Type\":\"Index Scan\"}}]");
        when(connection.createStatement()).thenReturn(settings);
        when(connection.prepareStatement(sql + " LIMIT 2")).thenReturn(query);
        when(query.executeQuery()).thenReturn(result);
        when(result.getMetaData()).thenReturn(mock(ResultSetMetaData.class));

        try (var pools = mockStatic(HikariPoolManager.class)) {
            pools.when(() -> HikariPoolManager.getQueryConnection(source.getId(), new JdbcConnector(source)))
                .thenReturn(connection);
            assertThat(execute(sql, List.of(), 1).truncated()).isFalse();
        }
        var order = inOrder(connection, explain, settings, query);
        order.verify(connection).setAutoCommit(false);
        order.verify(explain).executeQuery();
        order.verify(settings).execute("SET LOCAL statement_timeout = 10000");
        order.verify(connection).prepareStatement(sql + " LIMIT 2");
        order.verify(query).setQueryTimeout(10);
        order.verify(query).setMaxRows(2);
        order.verify(query).executeQuery();
    }

    @Test
    void timeBoundsInOneUnionArmDoNotCoverTheOtherArm() {
        var rule = new TableInfoPO();
        rule.setName("observations");
        rule.setTimeWindowRequired(true);
        rule.setTimeColumn("observed_at");
        rule.setMaxRangeDays(7);
        when(tables.findQueryGuardrailTables(source.getId(), false)).thenReturn(List.of(rule));
        assertThatThrownBy(() -> execute("""
            SELECT * FROM observations WHERE observed_at BETWEEN '2026-01-01' AND '2026-01-03'
            UNION ALL SELECT * FROM observations
            """, List.of(), 1))
            .hasMessageContaining("observed_at");
    }

    @Test
    void executeSampleSkipsTimeWindowAndExplainWhileKeepingTimeoutAndRowCap() throws Exception {
        source.setType(DbType.POSTGRESQL);
        var rule = new TableInfoPO();
        rule.setName("observations");
        rule.setTimeWindowRequired(true);
        rule.setTimeColumn("observed_at");
        rule.setMaxRangeDays(7);
        when(tables.findQueryGuardrailTables(source.getId(), false)).thenReturn(List.of(rule));

        var connection = mock(Connection.class);
        var settings = mock(Statement.class);
        var query = mock(PreparedStatement.class);
        var result = mock(ResultSet.class);
        var sql = "SELECT id FROM observations LIMIT 5";
        when(connection.createStatement()).thenReturn(settings);
        when(connection.prepareStatement(sql)).thenReturn(query);
        when(query.executeQuery()).thenReturn(result);
        when(result.getMetaData()).thenReturn(mock(ResultSetMetaData.class));

        try (var pools = mockStatic(HikariPoolManager.class)) {
            pools.when(() -> HikariPoolManager.getQueryConnection(source.getId(), new JdbcConnector(source)))
                .thenReturn(connection);
            assertThat(pipeline.executeSample(source, sql, 5, 10, ignored -> {}).truncated()).isFalse();
        }
        var order = inOrder(connection, settings, query);
        order.verify(connection).setAutoCommit(false);
        order.verify(settings).execute("SET LOCAL statement_timeout = 10000");
        order.verify(connection).prepareStatement(sql);
        order.verify(query).setQueryTimeout(10);
        order.verify(query).setMaxRows(6);
        order.verify(query).executeQuery();
        order.verify(connection).close();
        order.verifyNoMoreInteractions();
    }

    @Test
    void executeSampleStillRejectsSystemSchemasAndWrites() {
        assertThatThrownBy(() -> pipeline.executeSample(source, "SELECT * FROM information_schema.tables LIMIT 5",
            5, 10, ignored -> {}))
            .isInstanceOfSatisfying(ToolExecuteException.class,
                e -> assertThat(e.getToolError()).isEqualTo(ToolError.SQL_POLICY_VIOLATION));
        assertThatThrownBy(() -> pipeline.executeSample(source, "DELETE FROM observations",
            5, 10, ignored -> {}))
            .isInstanceOfSatisfying(ToolExecuteException.class,
                e -> assertThat(e.getToolError()).isEqualTo(ToolError.SQL_POLICY_VIOLATION));
    }

    @Test
    void evictsPooledConnectionWhenMysqlStreamingQueryTimesOut() throws Exception {
        source.setType(DbType.MYSQL);
        var connection = mock(Connection.class);
        var explain = mock(PreparedStatement.class);
        var plan = mock(ResultSet.class);
        var query = mock(PreparedStatement.class);
        when(connection.prepareStatement("EXPLAIN FORMAT=JSON SELECT id FROM observations")).thenReturn(explain);
        when(explain.executeQuery()).thenReturn(plan);
        when(plan.next()).thenReturn(true);
        when(plan.getString(1)).thenReturn("{\"query_block\":{\"table\":{\"table_name\":\"observations\",\"access_type\":\"ref\",\"rows_examined_per_scan\":1}}}");
        when(connection.prepareStatement("SELECT /*+ MAX_EXECUTION_TIME(10000) */ id FROM observations LIMIT 2"))
            .thenReturn(query);
        when(query.executeQuery()).thenThrow(new SQLTimeoutException("Statement cancelled due to timeout"));

        var connector = new JdbcConnector(source);
        try (var pools = mockStatic(HikariPoolManager.class)) {
            pools.when(() -> HikariPoolManager.getQueryConnection(source.getId(), connector))
                .thenReturn(connection);
            assertThatThrownBy(() -> execute("SELECT id FROM observations", List.of(), 1))
                .isInstanceOfSatisfying(ToolExecuteException.class,
                    e -> assertThat(e.getMessage()).contains("timeout"));
            pools.verify(() -> HikariPoolManager.evictQueryConnection(source.getId(), connector, connection));
        }
    }

    private StatementResult.SelectResult execute(String sql, List<?> parameters, int rows) {
        return pipeline.execute(source, sql, parameters, rows, 10, 0, ignored -> {}).getFirst();
    }
}
