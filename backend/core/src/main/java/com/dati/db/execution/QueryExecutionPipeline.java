package com.dati.db.execution;

import com.dati.mcp.audit.McpAuditTrail;
import com.dati.datasource.domain.model.DataSource;
import com.dati.db.DbType;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.db.JdbcFailures;
import com.dati.db.analysis.SqlAnalysisResult;
import com.dati.db.analysis.SqlAnalyzer;
import com.dati.db.rewrite.SqlPlaceholderCounter;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.service.ExplainGuardrail;
import com.dati.mcp.domain.service.RowPolicyEnforcer;
import com.dati.mcp.domain.service.ToolExecuteException;
import com.dati.mcp.server.pojo.StatementResult;
import net.sf.jsqlparser.statement.select.Select;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

@Component
public class QueryExecutionPipeline {
    private final int maxRows;
    private final int maxBytes;
    private final int timeoutSeconds;
    private final long maxScanRows;
    private final QueryTableRules tableRules;
    private final RowPolicyEnforcer rowPolicies;

    public QueryExecutionPipeline(
        @Value("${dati.query-guardrails.max-rows:500}") int maxRows,
        @Value("${dati.query-guardrails.max-result-bytes:2097152}") int maxBytes,
        @Value("${dati.query-guardrails.timeout-seconds:15}") int timeoutSeconds,
        @Value("${dati.query-guardrails.max-scan-rows:500000}") long maxScanRows,
        QueryTableRules tableRules,
        RowPolicyEnforcer rowPolicies
    ) {
        if (maxRows < 1 || maxRows == Integer.MAX_VALUE || maxBytes < 1 || timeoutSeconds < 1 || maxScanRows < 1) {
            throw new IllegalArgumentException("Invalid query guardrail configuration");
        }
        this.maxRows = maxRows;
        this.maxBytes = maxBytes;
        this.timeoutSeconds = timeoutSeconds;
        this.maxScanRows = maxScanRows;
        this.tableRules = tableRules;
        this.rowPolicies = rowPolicies;
    }

    public static SqlAnalysisResult validateReadOnlySql(String sql) {
        return QueryAst.parse(sql).analysis();
    }

    /** Rows a query returns at most: the requested limit capped by the platform guardrail (the guardrail when unset). */
    public int rowLimit(int requested) {
        return requested > 0 ? Math.min(requested, maxRows) : maxRows;
    }

    public List<StatementResult.SelectResult> execute(DataSource source, String sql, List<?> params,
                                                     int rowLimit, int timeout, long scanLimit,
                                                     Consumer<SqlAnalysisResult> scope) {
        return execute(() -> source, sql, params, rowLimit, timeout, scanLimit,
            ignored -> {}, (dataSource, parsed) -> scope.accept(parsed.analysis()), false);
    }

    /**
     * Executes a bounded single-table sample preview without time-window or EXPLAIN scan-row checks,
     * while enforcing read-only AST validation, scope checks, row policies, query timeouts, and row/byte caps.
     */
    public StatementResult.SelectResult executeSample(DataSource source, String sql, int rowLimit, int timeout,
                                                      Consumer<SqlAnalysisResult> scope) {
        return run(() -> source, sql, List.of(), rowLimit, timeout, 0,
            ignored -> {}, (dataSource, parsed) -> scope.accept(parsed.analysis()), false, false).getFirst();
    }

    public List<StatementResult.SelectResult> execute(Supplier<DataSource> sourceLookup, String sql, List<?> params,
                                                     int rowLimit, int timeout, long scanLimit,
                                                     Consumer<SqlAnalysisResult> policy,
                                                     BiConsumer<DataSource, SqlAnalyzer.ParsedSql> scope,
                                                     boolean freeSql) {
        return run(sourceLookup, sql, params, rowLimit, timeout, scanLimit, policy, scope, freeSql, true);
    }

    private List<StatementResult.SelectResult> run(Supplier<DataSource> sourceLookup, String sql, List<?> params,
                                                   int rowLimit, int timeout, long scanLimit,
                                                   Consumer<SqlAnalysisResult> policy,
                                                   BiConsumer<DataSource, SqlAnalyzer.ParsedSql> scope,
                                                   boolean freeSql, boolean enforceScanGuardrails) {
        var parsed = QueryAst.parse(sql);
        policy.accept(parsed.analysis());
        var source = sourceLookup.get();
        QueryAst.validateDefaultSchema(parsed, source.getDefaultSchema());
        scope.accept(source, parsed);
        if (parsed.statements().size() > 1 && !params.isEmpty()) {
            throw new ToolExecuteException(ToolError.SQL_POLICY_VIOLATION, "bind parameters require one statement");
        }
        if (enforceScanGuardrails) {
            try {
                tableRules.validate(source, parsed, params, freeSql);
            } catch (ToolExecuteException e) {
                McpAuditTrail.sql(sql);
                McpAuditTrail.blocked("BLOCKED_TIME_WINDOW", e.getMessage());
                throw e;
            }
        }
        String filteredSql = rowPolicies.enforce(sql, parsed.analysis(), source.getId(),
            source.getDefaultSchema(), source.getType(), SqlPlaceholderCounter.count(sql));
        boolean rowFiltered = !filteredSql.equals(sql);
        if (rowFiltered) {
            parsed = QueryAst.parse(filteredSql);
        }
        int rows = rowLimit(rowLimit);
        int seconds = timeout > 0 ? Math.min(timeout, timeoutSeconds) : timeoutSeconds;
        long scans = scanLimit <= 0 ? maxScanRows : Math.min(scanLimit, maxScanRows);
        var budget = new QueryResultBudget(maxBytes);
        var selects = parsed.statements().stream().map(Select.class::cast).toList();
        var connector = new JdbcConnector(source);
        try (var connection = openReadOnlyConnection(source.getId(), connector)) {
            try {
                boolean postgres = source.getType() == DbType.POSTGRESQL;
                if (postgres) connection.setAutoCommit(false);
                if (enforceScanGuardrails) {
                    for (Select select : selects) {
                        explain(connection, source.getType(), select.toString(), params, seconds, scans);
                    }
                }
                McpAuditTrail.passed();
                if (postgres) {
                    try (var settings = connection.createStatement()) {
                        settings.setQueryTimeout(seconds);
                        settings.execute("SET LOCAL statement_timeout = " + seconds * 1000L);
                    }
                }
                List<StatementResult.SelectResult> results = new ArrayList<>();
                for (Select select : selects) {
                    if (source.getType() == DbType.MYSQL) QueryAst.applyMysqlTimeout(select, seconds);
                    QueryAst.capRows(select, rows + 1);
                    String executionSql = select.toString();
                    if (source.getType() == DbType.CLICKHOUSE) executionSql += " SETTINGS max_execution_time = " + seconds;
                    McpAuditTrail.sql(executionSql);
                    try (var statement = prepare(connection, executionSql, params, seconds)) {
                        statement.setMaxRows(rows + 1);
                        if (source.getType() == DbType.MYSQL) statement.setFetchSize(Integer.MIN_VALUE);
                        if (source.getType() == DbType.POSTGRESQL || source.getType() == DbType.MARIADB) {
                            statement.setFetchSize(1);
                        }
                        try (var result = statement.executeQuery()) {
                            results.add(budget.collect(result, rows).withRowFiltered(rowFiltered));
                        }
                    }
                }
                return results;
            } catch (SQLException e) {
                if (JdbcFailures.isQuerySessionPoisoned(e)) {
                    HikariPoolManager.evictQueryConnection(source.getId(), connector, connection);
                }
                throw e;
            }
        } catch (SQLException e) {
            if (e instanceof SQLTimeoutException || "57014".equals(e.getSQLState()) || e.getErrorCode() == 3024) {
                McpAuditTrail.blocked("TIMEOUT", "Query exceeded its execution timeout");
                throw new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR, "Query exceeded its execution timeout");
            }
            if (JdbcFailures.isConnectionFailure(e)) {
                throw new ToolExecuteException(ToolError.DATA_SOURCE_UNAVAILABLE);
            }
            throw new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR, e.getMessage());
        }
    }

    /** Opens a read-only session; acquisition failures are reported without exposing driver connection details. */
    public static Connection openReadOnlyConnection(String sourceId, JdbcConnector connector) {
        try {
            return HikariPoolManager.getQueryConnection(sourceId, connector);
        } catch (SQLException e) {
            throw new ToolExecuteException(ToolError.DATA_SOURCE_UNAVAILABLE);
        }
    }

    private static PreparedStatement prepare(Connection connection, String sql, List<?> params, int seconds)
        throws SQLException {
        var statement = connection.prepareStatement(sql);
        try {
            statement.setQueryTimeout(seconds);
            for (int i = 0; i < params.size(); i++) statement.setObject(i + 1, params.get(i));
            return statement;
        } catch (SQLException failure) {
            try {
                statement.close();
            } catch (SQLException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    private static void explain(Connection connection, DbType type, String sql, List<?> params, int seconds,
                                long maxRows) throws SQLException {
        if (maxRows <= 0 || !ExplainGuardrail.supports(type)) return;
        boolean postgres = type == DbType.POSTGRESQL;
        String prefix = postgres ? "EXPLAIN (FORMAT JSON) " : "EXPLAIN FORMAT=JSON ";
        try (var statement = prepare(connection, prefix + sql, params, seconds);
             var result = statement.executeQuery()) {
            if (!result.next()) throw new SQLException("EXPLAIN did not return a plan");
            String plan = result.getString(1);
            var offenders = postgres ? ExplainGuardrail.inspectPostgresPlan(plan, maxRows)
                : ExplainGuardrail.inspectMySqlPlan(plan, maxRows);
            if (!offenders.isEmpty()) {
                McpAuditTrail.sql(sql);
                McpAuditTrail.blocked("BLOCKED_EXPLAIN", ExplainGuardrail.rejectionMessage(offenders, maxRows));
                throw new ToolExecuteException(ToolError.SCAN_LIMIT_EXCEEDED,
                    ExplainGuardrail.rejectionMessage(offenders, maxRows));
            }
        }
    }
}
