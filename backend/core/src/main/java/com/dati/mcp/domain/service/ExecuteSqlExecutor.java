package com.dati.mcp.domain.service;

import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.SqlPolicy;
import com.dati.mcp.domain.model.ToolConfig.ExecuteSqlConfig;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.ExecuteSqlArgs;
import com.dati.mcp.server.pojo.JoinCheck;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.mcp.server.pojo.ToolTestData;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

@Component
public class ExecuteSqlExecutor implements ToolExecutor {

    private final ScopeValidator scopeValidator;
    private final DataSourceService dataSourceService;
    private final QueryExecutionPipeline pipeline;

    public ExecuteSqlExecutor(ScopeValidator scopeValidator, DataSourceService dataSourceService,
                              QueryExecutionPipeline pipeline) {
        this.scopeValidator = scopeValidator;
        this.dataSourceService = dataSourceService;
        this.pipeline = pipeline;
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

        var joinCheck = new AtomicReference<JoinCheck>();
        List<StatementResult> results = new ArrayList<>(pipeline.execute(
            () -> dataSourceService.getDataSourceInternal(dsId)
                .orElseThrow(() -> new ToolExecuteException(ToolError.DATA_SOURCE_NOT_FOUND, dsId)),
            sql, args.params() != null ? args.params() : List.of(),
            config.getMaxRows(), ParameterizedSqlExecutor.queryTimeout(config.getTimeout(), ctx.deadlineNanos()),
            config.getMaxExplainRows(), config.getSqlPolicy()::validate,
            (source, parsed) -> {
                scopeValidator.validate(ctx.scopeItems(), dsId, parsed.analysis().referencedTables(),
                    parsed.analysis().createdTables(), source.getDefaultSchema());
                joinCheck.set(JoinDuplicateCheck.check(parsed.statements(), ctx.relations(), dsId, source.getDefaultSchema()));
            }, true));
        return new SqlExecution(sql, results, null, Map.of(), joinCheck.get());
    }
}
