package com.dati.mcp.domain.service;

import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.DbType;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.mcp.domain.model.ToolError;
import org.springframework.stereotype.Component;

import java.sql.SQLException;

@Component
class MetricTrendTime {
    private final DataSourceService dataSources;

    MetricTrendTime(DataSourceService dataSources) {
        this.dataSources = dataSources;
    }

    boolean supports(MetricDraft metric) {
        return dataSources.getDataSourceInternal(metric.dataSourceId())
            .filter(source -> source.getType() == DbType.MYSQL).isPresent();
    }

    boolean isTimestamp(MetricDraft metric, String zone, Long deadlineNanos) {
        var source = dataSources.getDataSourceInternal(metric.dataSourceId())
            .orElseThrow(() -> new ToolExecuteException(ToolError.DATA_SOURCE_NOT_FOUND, metric.dataSourceId()));
        if (source.getType() != DbType.MYSQL) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, "time_grain is only supported for MySQL data sources");
        }
        try (var connection = HikariPoolManager.getConnection(new JdbcConnector(source));
             var statement = connection.prepareStatement("""
                 SELECT DATA_TYPE, CONVERT_TZ('2026-01-01 00:00:00', '+00:00', ?) IS NOT NULL
                 FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = COALESCE(?, DATABASE()) AND TABLE_NAME = ? AND COLUMN_NAME = ?
                 """)) {
            statement.setQueryTimeout(ParameterizedSqlExecutor.queryTimeout(metric.timeout(), deadlineNanos));
            statement.setString(1, zone);
            statement.setString(2, metric.factSchema() == null || metric.factSchema().isBlank() ? null : metric.factSchema());
            statement.setString(3, metric.factTableName());
            statement.setString(4, metric.timeField());
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new ToolExecuteException(ToolError.PARAM_INVALID, "Metric time column was not found in MySQL");
                }
                if ("timestamp".equalsIgnoreCase(rows.getString(1))) {
                    if (!rows.getBoolean(2)) {
                        throw new ToolExecuteException(ToolError.PARAM_INVALID,
                            "MySQL cannot resolve the metric time zone; load MySQL time zone tables or use a supported fixed offset");
                    }
                    return true;
                }
                return false;
            }
        } catch (SQLException e) {
            throw new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR, e.getMessage());
        }
    }
}
