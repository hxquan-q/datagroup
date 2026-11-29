package com.dati.mcp.domain.service;

import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.HikariPoolManager;
import com.dati.db.analysis.SqlOperationType;
import com.dati.db.JdbcConnector;
import com.dati.db.analysis.SqlAnalysisResult;
import com.dati.db.analysis.SqlAnalyzer;
import com.dati.db.analysis.TableRef;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.SqlPolicy;
import com.dati.mcp.domain.model.ToolConfig.ExecuteSqlConfig;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.ExecuteSqlArgs;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.mcp.server.pojo.ToolTestData;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Component
public class ExecuteSqlExecutor implements ToolExecutor {

    private final ScopeValidator scopeValidator;
    private final DataSourceService dataSourceService;
    private final TableAutoRegistrationService tableAutoRegistrationService;
    private final TableInfoDAO tableInfoDAO;

    public ExecuteSqlExecutor(ScopeValidator scopeValidator,
                              DataSourceService dataSourceService,
                              TableAutoRegistrationService tableAutoRegistrationService,
                              TableInfoDAO tableInfoDAO) {
        this.scopeValidator = scopeValidator;
        this.dataSourceService = dataSourceService;
        this.tableAutoRegistrationService = tableAutoRegistrationService;
        this.tableInfoDAO = tableInfoDAO;
    }

    @Override
    public McpToolType getToolType() {
        return McpToolType.EXECUTE_SQL;
    }

    @Override
    public ToolTestData execute(ToolExecutionContext ctx) {
        ExecuteSqlArgs args = ctx.args(ExecuteSqlArgs.class);
        String dsId = args.dataSourceId();
        String sql = args.sql();

        ExecuteSqlConfig config = (ExecuteSqlConfig) ctx.config();

        SqlPolicy policy = config.getSqlPolicy();

        SqlAnalyzer.ParsedSql parsed = SqlAnalyzer.parse(sql);
        SqlAnalysisResult analysis = parsed.analysis();

        policy.validate(analysis);

        DataSource dataSource = dataSourceService.getDataSourceInternal(dsId)
            .orElseThrow(() -> new ToolExecuteException(ToolError.DATA_SOURCE_NOT_FOUND, dsId));

        var referencedTables = analysis.referencedTables();
        scopeValidator.validate(ctx.scopeItems(), dsId,
            referencedTables, analysis.createdTables(),
            dataSource.getDefaultSchema());

        TableRules rules = loadTableRules(referencedTables, dsId);
        if (!rules.blocked().isEmpty()) {
            throw new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR,
                "Free SQL is not allowed on large tables: " + String.join(", ", rules.blocked())
                    + ". Use the service's parameterized tools or query a narrower aggregation instead.");
        }

        JdbcConnector connector = new JdbcConnector(dataSource);
        List<StatementResult> results;
        try (Connection conn = HikariPoolManager.getConnection(connector)) {
            List<Object> params = args.params() != null ? args.params() : List.of();
            var violations = TimeWindowEnforcer.check(parsed.statements(), params, rules.windows());
            if (!violations.isEmpty()) {
                throw new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR, TimeWindowEnforcer.rejectionMessage(violations));
            }
            enforcePlanGuardrail(conn, sql, params, parsed, config, dataSource.getType());
            sql = applyServerSideTimeout(sql, analysis, dataSource.getType(), config.getTimeout());
            if (!params.isEmpty()) {
                if (analysis.type() == SqlOperationType.MULTI) {
                    throw new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR,
                        "Bind parameters are only supported for single-statement SQL");
                }
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setQueryTimeout(config.getTimeout());
                    ps.setMaxRows(SqlExecutorHelper.probeRowLimit(config.getMaxRows()));
                    for (int i = 0; i < params.size(); i++) {
                        ps.setObject(i + 1, params.get(i));
                    }
                    ps.execute();
                    results = SqlExecutorHelper.collect(ps, config.getMaxRows());
                }
            } else {
                try (Statement stmt = conn.createStatement()) {
                    stmt.setQueryTimeout(config.getTimeout());
                    stmt.setMaxRows(SqlExecutorHelper.probeRowLimit(config.getMaxRows()));
                    stmt.execute(sql);
                    results = SqlExecutorHelper.collect(stmt, config.getMaxRows());
                }
            }
        } catch (SQLException e) {
            throw new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR, e.getMessage());
        }

        registerCreatedTables(dsId, analysis, dataSource.getDefaultSchema(), ctx.serviceId());

        return new SqlExecution(sql, results, null);
    }

    private TableRules loadTableRules(Set<TableRef> references, String dsId) {
        if (references.isEmpty()) {
            return new TableRules(List.of(), Map.of());
        }
        var registered = tableInfoDAO.findByDataSourceId(dsId).stream()
            .filter(table -> table.isSqlBlocked() || table.isTimeWindowRequired())
            .collect(Collectors.groupingBy(table -> table.getName().toLowerCase(Locale.ROOT)));
        List<String> blocked = new ArrayList<>();
        Map<String, TimeWindowEnforcer.Rule> windows = new HashMap<>();
        for (TableRef ref : references) {
            if (ref.name() == null) {
                continue;
            }
            String key = ref.name().toLowerCase(Locale.ROOT);
            boolean blockedMatch = false;
            for (TableInfoPO table : registered.getOrDefault(key, List.of())) {
                if (ref.schema() != null && table.getSchema() != null
                        && !table.getSchema().equalsIgnoreCase(ref.schema())) {
                    continue;
                }
                blockedMatch |= table.isSqlBlocked();
                if (table.isTimeWindowRequired() && table.getTimeColumn() != null && !table.getTimeColumn().isBlank()) {
                    windows.putIfAbsent(key, new TimeWindowEnforcer.Rule(
                        table.getName(), table.getTimeColumn(), table.getMaxRangeDays()));
                }
            }
            if (blockedMatch) {
                blocked.add(ref.name());
            }
        }
        return new TableRules(blocked, windows);
    }

    private record TableRules(List<String> blocked, Map<String, TimeWindowEnforcer.Rule> windows) {}

    private void enforcePlanGuardrail(Connection conn, String sql, java.util.List<Object> params,
                                      SqlAnalyzer.ParsedSql parsed,
                                      ExecuteSqlConfig config, com.dati.db.DbType dbType) {
        if (config.getMaxExplainRows() <= 0 || !ExplainGuardrail.supports(dbType)) {
            return;
        }
        try {
            if (parsed.analysis().type() == SqlOperationType.SELECT) {
                runExplain(conn, sql, params, config);
            } else if (parsed.analysis().type() == SqlOperationType.MULTI) {
                for (var statement : parsed.statements()) {
                    if (statement instanceof net.sf.jsqlparser.statement.select.Select) {
                        runExplain(conn, statement.toString(), List.of(), config);
                    }
                }
            }
        } catch (ToolExecuteException e) {
            throw e;
        } catch (Exception e) {
            log.debug("EXPLAIN guardrail skipped: {}", e.getMessage());
        }
    }

    private void runExplain(Connection conn, String sql, java.util.List<Object> params, ExecuteSqlConfig config) throws SQLException {
        try (PreparedStatement explain = conn.prepareStatement("EXPLAIN FORMAT=JSON " + sql)) {
            explain.setQueryTimeout(Math.max(1, config.getTimeout()));
            for (int i = 0; i < params.size(); i++) {
                explain.setObject(i + 1, params.get(i));
            }
            try (java.sql.ResultSet rs = explain.executeQuery()) {
            if (rs == null || !rs.next()) {
                return;
            }
            String planJson = rs.getString(1);
            if (planJson == null) {
                return;
            }
            List<ExplainGuardrail.Offender> offenders =
                ExplainGuardrail.inspectMySqlPlan(planJson, config.getMaxExplainRows());
            if (!offenders.isEmpty()) {
                throw new ToolExecuteException(ToolError.SCAN_LIMIT_EXCEEDED,
                    ExplainGuardrail.rejectionMessage(offenders, config.getMaxExplainRows()));
            }
            }
        }
    }

    /** Server-side execution cap for MySQL: the optimizer hint aborts the query
     * inside the engine even when the client-side timeout cannot reach it. */
    static String applyServerSideTimeout(String sql, SqlAnalysisResult analysis, com.dati.db.DbType type, int timeoutSeconds) {
        if (type != com.dati.db.DbType.MYSQL || analysis.type() != SqlOperationType.SELECT || timeoutSeconds <= 0) {
            return sql;
        }
        int ms = timeoutSeconds * 1000;
        java.util.regex.Matcher leadingHint = java.util.regex.Pattern.compile("(?is)^\\s*/\\*\\+\\s*").matcher(sql);
        if (leadingHint.find()) {
            return leadingHint.replaceFirst(java.util.regex.Matcher.quoteReplacement(leadingHint.group() + "MAX_EXECUTION_TIME(" + ms + ") "));
        }
        return sql.replaceFirst("(?is)^(\\s*(?:/\\*.*?\\*/\\s*)*select)\\s", "$1 /*+ MAX_EXECUTION_TIME(" + ms + ") */ ");
    }

    private void registerCreatedTables(String dsId, SqlAnalysisResult analysis,
                                       String defaultSchema, String serviceId) {
        if (analysis.createdTables().isEmpty()) {
            return;
        }
        try {
            tableAutoRegistrationService.registerCreatedTables(
                dsId, analysis.createdTables(), defaultSchema, serviceId);
        } catch (Exception e) {
            log.warn("Failed to auto-register tables created by SQL on data source {}: {}",
                dsId, e.getMessage());
        }
    }
}
