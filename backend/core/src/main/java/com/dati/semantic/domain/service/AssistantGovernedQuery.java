package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.service.McpToolTestService;
import com.dati.mcp.server.pojo.MetricExecution;
import com.dati.mcp.server.pojo.MetricInspection;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.mcp.server.pojo.ToolTestRequest;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryResult;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class AssistantGovernedQuery {
    private static final int MAX_ROWS = 50;
    private static final int MAX_COLUMNS = 24;
    private static final Set<String> QUERY_FIELDS = Set.of("metric", "arguments", "dimensions", "time_grain", "order_by", "limit");

    private final McpToolTestService tools;

    public AssistantGovernedQuery(McpToolTestService tools) {
        this.tools = tools;
    }

    public MetricInspection inspect(String serviceId, String metric) {
        return (MetricInspection) execute(serviceId, McpToolType.INSPECT_METRIC, Map.of("metric", metric), null);
    }

    public List<QueryResult> query(String serviceId, Map<String, Object> args) {
        return query(serviceId, args, null);
    }

    public List<QueryResult> query(String serviceId, Map<String, Object> args, Long deadlineNanos) {
        if (!(args.get("metric") instanceof String metric) || metric.isBlank() || !QUERY_FIELDS.containsAll(args.keySet())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "governed metric arguments");
        }
        var result = (MetricExecution) execute(serviceId, McpToolType.QUERY_METRIC, args, deadlineNanos);
        return result.execution().results().stream()
            .filter(item -> item instanceof StatementResult.SelectResult select && select.success())
            .map(item -> view((StatementResult.SelectResult) item)).limit(1).toList();
    }

    private ToolTestData execute(String serviceId, McpToolType type, Map<String, Object> args, Long deadlineNanos) {
        if (serviceId == null) throw new DatiException(ErrorCode.INVALID_PARAMETER, "open an MCP service to query data");
        var reply = tools.test(serviceId, type.name(), new ToolTestRequest(args), deadlineNanos);
        if (!reply.success()) throw new DatiException(ErrorCode.INVALID_PARAMETER, reply.error().message());
        return reply.data();
    }

    private QueryResult view(StatementResult.SelectResult result) {
        var columns = result.columns().stream().limit(MAX_COLUMNS).toList();
        var rows = result.rows().stream().limit(MAX_ROWS)
            .map(row -> row.stream().limit(MAX_COLUMNS).map(AssistantGovernedQuery::boundedCell).toList()).toList();
        return new QueryResult(columns, rows, result.truncated() || result.rows().size() > MAX_ROWS
            || result.columns().size() > MAX_COLUMNS);
    }

    static Object boundedCell(Object value) {
        if (value == null || value instanceof Number || value instanceof Boolean) return value;
        String text = value.toString();
        return text.length() > 256 ? text.substring(0, 256) : text;
    }
}
