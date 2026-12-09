package com.dati.mcp.domain.service;

import com.dati.TestFixtures;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.db.execution.QueryTableRules;
import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.common.template.HandlebarsStyleParser;
import com.dati.common.template.SqlRenderer;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.DbType;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.QueryMetricArgs;
import com.dati.mcp.server.pojo.MetricExecution;
import com.dati.mcp.server.pojo.StatementResult.SelectResult;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.repository.dao.UserDataGrantDAO;
import com.dati.permission.repository.po.UserDataGrantPO;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.FirstPassDedup;
import com.dati.semantic.repository.dao.SubjectDAO;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Runs against a disposable schema supplied by the caller or CI. */
@EnabledIfEnvironmentVariable(named = "DATI_TEST_MYSQL_URL", matches = "jdbc:mysql:.*")
class QueryMetricMysqlTest {

    private static final Map<String, Object> WINDOW = Map.of(
        "start_time", "2025-12-31T16:00:00Z", "end_time", "2026-01-03");

    @ParameterizedTest
    @ValueSource(strings = {"DATETIME", "TIMESTAMP"})
    void executesFpyThroughJdbcWithTheSameWindowAndGrants(String columnType) throws SQLException {
        var source = new DataSource();
        source.setType(DbType.MYSQL);
        source.setJdbcUrl(System.getenv("DATI_TEST_MYSQL_URL"));
        source.setUsername(System.getenv().getOrDefault("DATI_TEST_MYSQL_USERNAME", "root"));
        source.setPassword(System.getenv().getOrDefault("DATI_TEST_MYSQL_PASSWORD", ""));
        String table = "dati_fpy_" + UUID.randomUUID().toString().replace("-", "");

        try (var setup = DriverManager.getConnection(source.getJdbcUrl(), source.getUsername(), source.getPassword());
             var sql = setup.createStatement()) {
            source.setDefaultSchema(setup.getCatalog());
            assertThat(source.getDefaultSchema()).as("test database in DATI_TEST_MYSQL_URL").isNotBlank();
            sql.execute("SET SESSION time_zone = '+08:00'");
            sql.execute("CREATE TABLE " + table + " (id INT AUTO_INCREMENT PRIMARY KEY, inspect_time " + columnType
                + "(6) NOT NULL, line_code VARCHAR(8) NOT NULL, passed BOOLEAN NOT NULL)");
            try {
                sql.executeUpdate("INSERT INTO " + table + " (inspect_time, line_code, passed) VALUES " + """
                    ('2025-12-31 23:59:59.999999', 'L1', 0),
                    ('2026-01-01 00:00:00', 'L1', 1),
                    ('2026-01-02 00:00:00', 'L2', 1),
                    ('2026-01-02 01:00:00', 'L2', 0),
                    ('2026-01-02 02:00:00', 'L2', 0),
                    ('2026-01-02 03:00:00', 'L2', 0),
                    ('2026-01-02 04:00:00', 'L2', 0),
                    ('2026-01-02 05:00:00', 'L2', 0),
                    ('2026-01-02 06:00:00', 'L2', 0),
                    ('2026-01-02 07:00:00', 'L2', 0),
                    ('2026-01-02 23:59:59.999999', 'L2', 0),
                    ('2026-01-03 00:00:00', 'L2', 1)
                    """);
                verifyMetrics(source, table);
            } finally {
                RequestContext.clear();
                HikariPoolManager.close(new JdbcConnector(source));
                sql.execute("DROP TABLE " + table);
            }
        }
    }

    private void verifyMetrics(DataSource source, String table) {
        var sources = mock(DataSourceService.class);
        when(sources.getDataSourceInternal("source")).thenReturn(Optional.of(source));
        var grants = mock(UserDataGrantDAO.class);
        var columnTime = new MetricTrendTime(sources);
        var sqlExecutor = new ParameterizedSqlExecutor(new ScopeValidator(mock(SubjectDAO.class)), sources,
            new HandlebarsStyleParser(), new SqlRenderer(), new SystemVariableResolver(),
                    new QueryExecutionPipeline(500, 2 * 1024 * 1024, 15, 500_000, new QueryTableRules(mock(TableInfoDAO.class)), TestFixtures.noRowPolicies()));
        var executor = new QueryMetricExecutor(sqlExecutor, grants, mock(PermissionService.class), columnTime);
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("source");
        scope.setResolvedTables(List.of(new McpResolvedTable("source", source.getDefaultSchema(), table)));
        var metric = metric(table, "inspect_time");

        assertThat(columnTime.supports(metric)).isTrue();
        var total = query(executor, scope, metric, WINDOW, List.of(), null, null);
        assertThat(total.rows()).hasSize(1);
        assertRatio(total.rows().getFirst(), 0, "0.2");

        var grouped = query(executor, scope, metric, WINDOW, List.of("line"), null, null);
        assertThat(grouped.rows()).extracting(List::getFirst).containsExactlyInAnyOrder("L1", "L2");
        for (var row : grouped.rows()) {
            assertRatio(row, 1, "L1".equals(row.getFirst()) ? "1" : "0.11111");
        }

        var daily = query(executor, scope, metric, WINDOW, List.of(), "day", null);
        assertThat(daily.rows()).hasSize(2);
        assertThat(daily.rows().get(0).getFirst().toString()).isEqualTo("2026-01-01");
        assertThat(daily.rows().get(1).getFirst().toString()).isEqualTo("2026-01-02");
        assertRatio(daily.rows().get(0), 1, "1");
        assertRatio(daily.rows().get(1), 1, "0.11111");
        var monthly = query(executor, scope, metric, WINDOW, List.of(), "month", null);
        assertThat(monthly.rows()).hasSize(1);
        assertThat(monthly.rows().getFirst().getFirst().toString()).isEqualTo("2026-01-01");
        assertRatio(monthly.rows().getFirst(), 1, "0.2");

        var topWeeklyLine = query(executor, scope, metric, WINDOW, List.of("line"), "week", 1);
        assertThat(topWeeklyLine.truncated()).isTrue();
        assertThat(topWeeklyLine.rows()).hasSize(1);
        assertThat(topWeeklyLine.rows().getFirst().get(0).toString()).isEqualTo("2025-12-29");
        assertThat(topWeeklyLine.rows().getFirst().get(1)).isEqualTo("L1");
        assertRatio(topWeeklyLine.rows().getFirst(), 2, "1");

        var firstPass = new MetricDraft("metric", "subject", "source", "fpy", "First pass yield", null,
            List.of(), null, "day", "inspect_time", "Asia/Shanghai", List.of("line"),
            metric.dimensionMappings(), "COUNT(*)", null, null, null,
            null, table, null, List.of(), 10, 100, 1,
            new FirstPassDedup(List.of("line_code"), List.of("inspect_time", "id"), null));
        var firstPassRows = query(executor, scope, firstPass, WINDOW, List.of("line"), null, null);
        assertThat(firstPassRows.rows()).hasSize(1);
        assertThat(firstPassRows.rows().getFirst().getFirst()).isEqualTo("L2");
        assertRatio(firstPassRows.rows().getFirst(), 1, "1");

        var user = new User();
        user.setId("user");
        user.setName("operator");
        RequestContext.setUser(user);
        var grant = new UserDataGrantPO();
        grant.setGrantValue("L1");
        when(grants.findByUserIdAndGrantKeyAndDataSourceId("user", "line", "source")).thenReturn(List.of(grant));
        var granted = query(executor, scope, metric, Map.of("start_time", WINDOW.get("start_time"),
            "end_time", WINDOW.get("end_time"), "line", List.of("L1", "L2")), List.of("line"), "day", null);
        assertThat(granted.rows()).hasSize(1);
        assertThat(granted.rows().getFirst().get(1)).isEqualTo("L1");
        assertRatio(granted.rows().getFirst(), 2, "1");

        for (String field : List.of("missing_time", "line_code")) {
            var invalidMetric = metric(table, field);
            assertThatThrownBy(() -> query(executor, scope, invalidMetric, WINDOW, List.of(), null, null))
                .isInstanceOfSatisfying(ToolExecuteException.class,
                    error -> assertThat(error.getToolError()).isEqualTo(ToolError.PARAM_INVALID));
        }
    }

    private static MetricDraft metric(String table, String timeField) {
        return new MetricDraft("metric", "subject", "source", "fpy", "First pass yield", null,
            List.of(), null, "day", timeField, "Asia/Shanghai", List.of("line"),
            List.of(new MetricDimension("line", null, table, "line_code", null)),
            null, "SUM(CASE WHEN passed THEN 1 ELSE 0 END)", "COUNT(*)", "line",
            null, table, null, List.of(), 10, 100, 1);
    }

    private static SelectResult query(QueryMetricExecutor executor, McpServiceDataScope scope, MetricDraft metric,
                                      Map<String, Object> arguments, List<String> dimensions, String grain, Integer limit) {
        var args = new QueryMetricArgs("fpy", arguments, dimensions, grain, null, limit);
        var context = new ToolExecutionContext("svc", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            args, List.of(scope), List.of(metric));
        var result = (MetricExecution) executor.execute(context);
        var select = (SelectResult) result.execution().results().getFirst();
        assertThat(select.success()).as("query result (%s)", select.errorMessage()).isTrue();
        return select;
    }

    private static void assertRatio(List<Object> row, int column, String expected) {
        assertThat(new BigDecimal(row.get(column).toString())).isCloseTo(new BigDecimal(expected), within(new BigDecimal("0.0001")));
    }
}
