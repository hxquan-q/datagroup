package com.dati.db.execution;

import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.db.analysis.SqlAnalyzer;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.service.TimeWindowEnforcer;
import com.dati.mcp.domain.service.ToolExecuteException;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;

@Component
public class QueryTableRules {
    private final TableInfoDAO tables;

    public QueryTableRules(TableInfoDAO tables) {
        this.tables = tables;
    }

    void validate(DataSource source, SqlAnalyzer.ParsedSql query, List<?> parameters, boolean freeSql) {
        if (query.analysis().referencedTables().isEmpty()) return;
        var configured = tables.findQueryGuardrailTables(source.getId(), freeSql);
        if (configured.isEmpty()) return;
        for (int index = 0; index < query.statements().size(); index++) {
            var windows = new HashMap<String, TimeWindowEnforcer.Rule>();
            for (var ref : query.analysis().statements().get(index).referencedTables()) {
                String schema = ref.schema() != null ? ref.schema() : source.getDefaultSchema();
                for (var table : configured) {
                    if (!table.getName().equalsIgnoreCase(ref.name())
                        || schema != null && table.getSchema() != null && !table.getSchema().equalsIgnoreCase(schema)) continue;
                    if (freeSql && table.isSqlBlocked()) {
                        throw new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR,
                            "Free SQL is not allowed on large tables: " + ref.name()
                                + ". Use the service's parameterized tools or query a narrower aggregation instead.");
                    }
                    if (table.isTimeWindowRequired()) {
                        if (table.getTimeColumn() == null || table.getTimeColumn().isBlank()) {
                            throw new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR,
                                "Required time window has no configured time column for " + table.getName());
                        }
                        windows.putIfAbsent(table.getName().toLowerCase(Locale.ROOT), new TimeWindowEnforcer.Rule(
                            table.getName(), table.getTimeColumn(), table.getMaxRangeDays()));
                    }
                }
            }
            var violations = TimeWindowEnforcer.checkSelect(query.statements().get(index), parameters, windows);
            if (!violations.isEmpty()) {
                throw new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR, TimeWindowEnforcer.rejectionMessage(violations));
            }
        }
    }
}
