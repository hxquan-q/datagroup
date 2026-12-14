package com.dati.semantic.domain.service;

import com.dati.mcp.audit.McpAuditTrail;
import com.dati.mcp.domain.service.SnapshotCacheScope;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.service.InspectMetricExecutor;
import com.dati.mcp.domain.service.McpActiveSnapshotCache;
import com.dati.mcp.domain.service.PublishedToolDispatcher;
import com.dati.mcp.domain.service.SemanticMetricSearch;
import com.dati.mcp.domain.service.ToolExecuteException;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.server.pojo.MetricExecution;
import com.dati.mcp.server.pojo.MetricInspection;
import com.dati.mcp.server.pojo.SemanticCatalog;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.permission.domain.model.Permission;
import com.dati.semantic.domain.model.OntologyGraph;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryResult;
import com.dati.semantic.domain.model.AssistantArtifacts.MetricEvidence;
import com.dati.common.template.PreparedSql.ParameterUse;
import org.springframework.stereotype.Component;

import java.util.stream.Collectors;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class AssistantGovernedQuery {
    private static final int MAX_SEARCH_RESULTS = 20;
    private static final int MAX_ROWS = 50;
    private static final int MAX_COLUMNS = 24;
    private static final Set<String> QUERY_FIELDS = Set.of("metric", "arguments", "dimensions", "time_grain", "order_by", "limit");

    private final McpServiceDAO services;
    private final McpActiveSnapshotCache snapshots;
    private final PublishedToolDispatcher dispatcher;
    private final PermissionService permissions;
    private final McpAuditTrail audit;

    public AssistantGovernedQuery(McpServiceDAO services, McpActiveSnapshotCache snapshots,
                                  PublishedToolDispatcher dispatcher, PermissionService permissions, McpAuditTrail audit) {
        this.services = services;
        this.snapshots = snapshots;
        this.dispatcher = dispatcher;
        this.permissions = permissions;
        this.audit = audit;
    }

    public List<SemanticCatalog.SemanticMetric> search(String serviceId, String keyword, String subjectId) {
        return search(active(serviceId), keyword, subjectId);
    }

    public MetricInspection inspect(String serviceId, String metric) {
        return inspect(active(serviceId), metric);
    }

    public MetricInspection.MetricDetail detail(String serviceId, String metricId) {
        return detail(active(serviceId), metricId);
    }

    public OntologyGraph ontology(String serviceId, java.util.function.Predicate<String> includeSubject) {
        var active = active(serviceId);
        return active.content().getOntology().select(includeSubject.and(active.subjects()::contains), OntologyGraph.TOOL_LIMIT);
    }

    record Publication(String serviceId, String snapshotId, Integer version, SnapshotContent content, Set<String> subjects) {
        List<MetricDraft> metrics() {
            if (content.getMetrics() == null) return List.of();
            return content.getMetrics().stream().filter(metric -> subjects.contains(metric.subjectId())).toList();
        }

        OntologyGraph ontology() {
            return content.getOntology().select(subjects::contains, OntologyGraph.TOOL_LIMIT);
        }
    }

    Publication active(String serviceId) {
        if (serviceId == null) throw new DatiException(ErrorCode.INVALID_PARAMETER, "open an MCP service to query data");
        permissions.requireMcpService(serviceId, Permission.VIEW);
        var service = services.findById(serviceId).orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        var snapshotId = service.getActiveVersionId();
        if (snapshotId == null) throw new DatiException(ErrorCode.MS_SERVICE_NOT_PUBLISHED);
        if (service.getStatus() != McpServiceStatus.PUBLISHED) {
            throw new DatiException(ErrorCode.MS_SERVICE_STATUS_INVALID, service.getStatus());
        }
        var content = snapshots.get(serviceId, snapshotId);
        if (content == null) throw new DatiException(ErrorCode.MS_SERVICE_NOT_PUBLISHED);
        var subjects = SnapshotCacheScope.subjects(content).stream()
            .filter(id -> permissions.canSubject(id, Permission.VIEW)).collect(Collectors.toUnmodifiableSet());
        return new Publication(serviceId, snapshotId, service.getActiveVersionNumber(), content, subjects);
    }

    List<SemanticCatalog.SemanticMetric> search(Publication active, String keyword, String subjectId) {
        var metrics = active.metrics().stream()
            .filter(metric -> subjectId == null || subjectId.isBlank() || subjectId.equals(metric.subjectId()))
            .toList();
        var graph = active.content().getOntology().select(id -> active.subjects().contains(id)
            && (subjectId == null || subjectId.isBlank() || subjectId.equals(id)), Integer.MAX_VALUE);
        return SemanticMetricSearch.search(metrics, graph, List.of(keyword), MAX_SEARCH_RESULTS, true);
    }

    MetricInspection inspect(Publication active, String metric) {
        return (MetricInspection) execute(active, McpToolType.INSPECT_METRIC, Map.of("metric", metric), null);
    }

    MetricInspection.MetricDetail detail(Publication active, String metricId) {
        return active.metrics().stream()
            .filter(metric -> metricId.equals(metric.metricId()))
            .findFirst().map(InspectMetricExecutor::describe)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_METRIC_NOT_FOUND, metricId));
    }

    public List<QueryResult> query(String serviceId, Map<String, Object> args) {
        return query(serviceId, args, null);
    }

    public List<QueryResult> query(String serviceId, Map<String, Object> args, Long deadlineNanos) {
        return run(active(serviceId), args, deadlineNanos).results();
    }

    record QueryRun(List<QueryResult> results, Map<String, Object> replayArguments) {}

    QueryRun run(Publication active, Map<String, Object> args, Long deadlineNanos) {
        if (!(args.get("metric") instanceof String metric) || metric.isBlank() || !QUERY_FIELDS.containsAll(args.keySet())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "governed metric arguments");
        }
        var result = (MetricExecution) execute(active, McpToolType.QUERY_METRIC, args, deadlineNanos);
        var evidence = evidence(result, active.version());
        var rows = result.execution().results().stream()
            .filter(item -> item instanceof StatementResult.SelectResult select && select.success())
            .map(item -> view((StatementResult.SelectResult) item, evidence)).limit(1).toList();
        var replay = result.replayArguments();
        if (replay == null || rows.isEmpty()) {
            return new QueryRun(rows, null);
        }
        Map<String, Object> inputs = new LinkedHashMap<>(JsonUtils.toMap(JsonUtils.toJson(replay)));
        inputs.values().removeIf(value -> value == null || value instanceof List<?> list && list.isEmpty()
            || value instanceof Map<?, ?> map && map.isEmpty());
        return new QueryRun(rows, Map.copyOf(inputs));
    }

    private MetricEvidence evidence(MetricExecution result, Integer version) {
        var metric = result.metric();
        if (metric == null) return null;
        Map<String, Object> filters = new LinkedHashMap<>(result.appliedDefaults());
        if (result.replayArguments() != null) {
            result.replayArguments().arguments().forEach((key, value) -> {
                if (result.execution().usedParameters().get(key) == ParameterUse.VALUE) filters.put(key, value);
            });
        }
        return new MetricEvidence(metric.name(), metric.code(), metric.revision(), version,
            metric.timeZone(), result.dimensions(), filters);
    }

    private ToolTestData execute(Publication active, McpToolType type, Map<String, Object> args, Long deadlineNanos) {
        var content = active.content();
        try {
            return audit.record(active.serviceId(), active.version(), "PLATFORM_ASSISTANT", type.getToolName(), args, () -> {
                var tool = dispatcher.resolve(content, type.getToolName()).filter(resolved -> resolved.toolType() == type)
                    .orElseThrow(() -> new DatiException(ErrorCode.MS_TOOL_DISABLED, type.getToolName()));
                return dispatcher.execute(active.serviceId(), content, tool, args, deadlineNanos, active.subjects()::contains);
            });
        } catch (ToolExecuteException e) {
            boolean dataPermission = "PERMISSION_DENIED".equals(e.getErrorCategory())
                && e.getToolError() != ToolError.SQL_POLICY_VIOLATION;
            var code = dataPermission ? ErrorCode.MS_QUERY_PERMISSION_DENIED : ErrorCode.INVALID_PARAMETER;
            throw new DatiException(code, e.getMessage());
        }
    }

    private QueryResult view(StatementResult.SelectResult result, MetricEvidence evidence) {
        var columns = result.columns().stream().limit(MAX_COLUMNS).toList();
        var rows = result.rows().stream().limit(MAX_ROWS)
            .map(row -> row.stream().limit(MAX_COLUMNS).map(AssistantGovernedQuery::boundedCell).toList()).toList();
        return new QueryResult(columns, rows, result.truncated() || result.rows().size() > MAX_ROWS
            || result.columns().size() > MAX_COLUMNS, result.rowFiltered(), evidence);
    }

    static Object boundedCell(Object value) {
        if (value == null || value instanceof Number || value instanceof Boolean) return value;
        String text = value.toString();
        return text.length() > 256 ? text.substring(0, 256) : text;
    }
}
