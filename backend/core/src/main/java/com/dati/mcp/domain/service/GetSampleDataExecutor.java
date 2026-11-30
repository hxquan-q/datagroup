package com.dati.mcp.domain.service;

import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.GetSampleDataArgs;
import com.dati.mcp.server.pojo.SampleData;
import com.dati.mcp.server.pojo.ToolTestData;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

@Component
public class GetSampleDataExecutor implements ToolExecutor {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private final ScopeValidator scopeValidator;
    private final DataSourceService dataSourceService;
    private final QueryExecutionPipeline pipeline;

    public GetSampleDataExecutor(ScopeValidator scopeValidator, DataSourceService dataSourceService,
                                 QueryExecutionPipeline pipeline) {
        this.scopeValidator = scopeValidator;
        this.dataSourceService = dataSourceService;
        this.pipeline = pipeline;
    }

    @Override
    public McpToolType getToolType() {
        return McpToolType.GET_SAMPLE_DATA;
    }

    @Override
    public ToolTestData execute(ToolExecutionContext ctx) {
        GetSampleDataArgs args = ctx.args(GetSampleDataArgs.class);
        String schema = null;
        String table = args.tableName().trim();
        int dot = table.indexOf('.');
        if (dot > 0) {
            schema = table.substring(0, dot);
            table = table.substring(dot + 1);
        }
        validateIdentifier(table, "table_name");
        if (schema != null) {
            validateIdentifier(schema, "schema");
        }
        List<String> columns = new ArrayList<>(args.columns());
        for (String column : columns) {
            validateIdentifier(column.trim(), "column");
        }

        DataSource dataSource = dataSourceService.getDataSourceInternal(args.dataSourceId())
            .orElseThrow(() -> new ToolExecuteException(ToolError.DATA_SOURCE_NOT_FOUND, args.dataSourceId()));

        boolean mysqlFamily = dataSource.getType() == com.dati.db.DbType.MYSQL
            || dataSource.getType() == com.dati.db.DbType.MARIADB
            || dataSource.getType() == com.dati.db.DbType.DORIS;
        if (!mysqlFamily) {
            table = table.toLowerCase(java.util.Locale.ROOT);
            if (schema != null) {
                schema = schema.toLowerCase(java.util.Locale.ROOT);
            }
            columns = columns.stream().map(c -> c.trim().toLowerCase(java.util.Locale.ROOT))
                .collect(java.util.stream.Collectors.toList());
        }

        String quote = mysqlFamily ? "`" : "\"";
        java.util.function.Function<String, String> q = id -> quote + id + quote;
        String columnSql = columns.isEmpty() ? "*"
            : columns.stream().map(String::trim).map(q).collect(java.util.stream.Collectors.joining(", "));
        String tableSql = schema != null ? q.apply(schema) + "." + q.apply(table) : q.apply(table);
        String sql = "SELECT " + columnSql + " FROM " + tableSql + " LIMIT " + args.limit();

        var result = pipeline.execute(dataSource, sql, List.of(), args.limit(),
            ParameterizedSqlExecutor.queryTimeout(15, ctx.deadlineNanos()), -1,
            analysis -> scopeValidator.validate(ctx.scopeItems(), args.dataSourceId(),
                analysis.referencedTables(), analysis.createdTables(), dataSource.getDefaultSchema())).getFirst();
        var resultColumns = result.columns();
        var maskedColumns = resultColumns.stream().filter(DataMasker::isSensitive).toList();
        var rows = result.rows().stream().map(row -> {
            List<Object> masked = new ArrayList<>(row.size());
            for (int i = 0; i < row.size(); i++) {
                masked.add(DataMasker.mask(resultColumns.get(i), row.get(i)));
            }
            return masked;
        }).toList();
        return new SampleData(tableSql, resultColumns, rows, maskedColumns, result.truncated());
    }

    private void validateIdentifier(String identifier, String label) {
        if (!IDENTIFIER.matcher(identifier).matches()) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID,
                label + " must be a plain identifier (letters, digits, underscore): " + identifier);
        }
    }
}
