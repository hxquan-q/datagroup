package com.dati.mcp.domain.service;

import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.DbType;
import com.dati.db.JdbcConnector;
import com.dati.db.JdbcFailures;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.mcp.domain.model.ToolError;
import com.dati.semantic.domain.model.FirstPassDedup;
import org.springframework.stereotype.Component;

import java.sql.SQLException;
import java.util.Locale;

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

    void requireFirstPassSupport(MetricDraft metric) {
        var type = dataSources.getDataSourceInternal(metric.dataSourceId())
            .orElseThrow(() -> new ToolExecuteException(ToolError.DATA_SOURCE_NOT_FOUND, metric.dataSourceId()))
            .getType();
        if (!FirstPassDedup.supports(type)) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, FirstPassDedup.UNSUPPORTED_DIALECT);
        }
    }

    boolean isTimestamp(MetricDraft metric, String zone, Long deadlineNanos) {
        var source = dataSources.getDataSourceInternal(metric.dataSourceId())
            .orElseThrow(() -> new ToolExecuteException(ToolError.DATA_SOURCE_NOT_FOUND, metric.dataSourceId()));
        if (source.getType() != DbType.MYSQL) {
            if (zone != null) {
                throw new ToolExecuteException(ToolError.PARAM_INVALID, "time_grain is only supported for MySQL data sources");
            }
            return false;
        }
        return switch (readColumn(metric, new JdbcConnector(source), zone, deadlineNanos)) {
            case TIMESTAMP -> true;
            case WALL_TIME -> false;
            case MISSING -> throw new ToolExecuteException(ToolError.PARAM_INVALID, "Metric time column was not found in MySQL");
            case UNSUPPORTED -> throw new ToolExecuteException(ToolError.PARAM_INVALID,
                "MySQL metric time columns must be DATE, DATETIME, or TIMESTAMP");
        };
    }

    private ColumnTime readColumn(MetricDraft metric, JdbcConnector connector, String zone, Long deadlineNanos) {
        try (var connection = QueryExecutionPipeline.openReadOnlyConnection(metric.dataSourceId(), connector);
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
                if (!rows.next()) return ColumnTime.MISSING;
                return switch (rows.getString(1).toLowerCase(Locale.ROOT)) {
                    case "timestamp" -> {
                        if (zone != null && !rows.getBoolean(2)) {
                            throw new ToolExecuteException(ToolError.TIME_ZONE_UNAVAILABLE, zone);
                        }
                        yield ColumnTime.TIMESTAMP;
                    }
                    case "date", "datetime" -> ColumnTime.WALL_TIME;
                    default -> ColumnTime.UNSUPPORTED;
                };
            }
        } catch (SQLException e) {
            if (JdbcFailures.isConnectionFailure(e)) {
                throw new ToolExecuteException(ToolError.DATA_SOURCE_UNAVAILABLE);
            }
            throw new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR, e.getMessage());
        }
    }

    private enum ColumnTime {
        TIMESTAMP, WALL_TIME, MISSING, UNSUPPORTED
    }
}
