package com.dati.semantic.domain.service;

import com.dati.mcp.audit.McpAuditTrail;
import com.dati.mcp.domain.service.SnapshotCacheScope;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.service.InspectMetricExecutor;
import com.dati.mcp.domain.service.McpActiveSnapshotCache;
import com.dati.mcp.domain.service.PublishedToolDispatcher;
import com.dati.mcp.domain.service.PublishedToolDispatcher.VisibleScopes;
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
import com.dati.datasource.domain.model.TableDef;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.service.InAppColumnPolicy;
import com.dati.mcp.domain.service.InAppSqlGuard;
import com.dati.mcp.domain.service.InAppSqlGuard.SourceTable;
import com.dati.mcp.server.pojo.JoinCheck;
import com.dati.mcp.server.pojo.SearchHit;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.TableMetadata;
import com.dati.mcp.server.resolver.SnapshotToolResolver.ResolvedTool;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryKind;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryReference;
import com.dati.semantic.domain.model.AssistantArtifacts.SqlEvidence;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
public class AssistantGovernedQuery {
    private static final int MAX_SEARCH_RESULTS = 20;
    private static final int MAX_ROWS = 50;
    private static final int MAX_COLUMNS = 24;
    private static final Set<McpToolType> SQL_METADATA_TOOLS =
        Set.of(McpToolType.SEARCH_METADATA, McpToolType.GET_TABLE_INFO);
    private static final Set<String> QUERY_FIELDS = Set.of("metric", "arguments", "dimensions", "time_grain", "order_by", "limit");

    private final McpServiceDAO services;
    private final McpActiveSnapshotCache snapshots;
    private final PublishedToolDispatcher dispatcher;
    private final PermissionService permissions;
    private final McpAuditTrail audit;
    private final InAppSqlGuard guard;

    public AssistantGovernedQuery(McpServiceDAO services, McpActiveSnapshotCache snapshots,
                                  PublishedToolDispatcher dispatcher, PermissionService permissions, McpAuditTrail audit,
                                  InAppSqlGuard guard) {
        this.services = services;
        this.snapshots = snapshots;
        this.dispatcher = dispatcher;
        this.permissions = permissions;
        this.audit = audit;
        this.guard = guard;
    }

    /** A published tool refused the call; keeps the tool error for the model next to the HTTP error code. */
    static final class ToolRefused extends DatiException {
        private final ToolError toolError;
        private final String toolMessage;

        ToolRefused(ErrorCode code, ToolExecuteException cause) {
            super(code, cause.getMessage());
            toolError = cause.getToolError();
            toolMessage = cause.getMessage();
        }

        ToolError toolError() {
            return toolError;
        }

        String toolMessage() {
            return toolMessage;
        }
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

    record Publication(String serviceId, String snapshotId, Integer version, SnapshotContent content, Set<String> subjects,
                       String selectedSubjectId) {
        Publication(String serviceId, String snapshotId, Integer version, SnapshotContent content, Set<String> subjects) {
            this(serviceId, snapshotId, version, content, subjects, null);
        }

        Publication inSubject(String subjectId) {
            if (subjectId == null) return this;
            if (!subjects.contains(subjectId)) throw new DatiException(ErrorCode.PERMISSION_DENIED);
            return new Publication(serviceId, snapshotId, version, content, Set.of(subjectId), subjectId);
        }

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

    /** The original request scope is separate from the subject attributed to a query result. */
    public record SavedQuery(QueryReference reference, String selectedSubjectId) {}

    /** Runs a stored query again with the caller's current permissions and the original subject selection. */
    public List<QueryResult> rerun(SavedQuery saved, Long deadlineNanos) {
        var reference = saved.reference();
        var publication = active(reference.serviceId()).inSubject(saved.selectedSubjectId());
        if (reference.kind() != QueryKind.sql) {
            return run(publication, reference.arguments(), deadlineNanos).results();
        }
        return List.of(runSql(publication, text(reference.arguments(), "data_source_id"),
            text(reference.arguments(), "sql"), null, deadlineNanos).result());
    }

    private static String text(Map<String, Object> arguments, String name) {
        return arguments.get(name) instanceof String value ? value : null;
    }

    /** Whether the published version enables execute_sql, which also opens the two metadata tools it depends on. */
    boolean sqlAvailable(Publication active) {
        return resolve(active.content(), McpToolType.EXECUTE_SQL).isPresent();
    }

    private Optional<ResolvedTool> resolve(SnapshotContent content, McpToolType type) {
        var tool = dispatcher.resolve(content, type.getToolName()).filter(resolved -> resolved.toolType() == type);
        if (tool.isEmpty() && SQL_METADATA_TOOLS.contains(type) && resolve(content, McpToolType.EXECUTE_SQL).isPresent()) {
            return Optional.of(new ResolvedTool(type, type.getDefaultConfig(), type.getToolName()));
        }
        return tool;
    }

    /** @param described tables whose schema this call returned */
    record TableCatalog(Map<String, Object> view, Set<SourceTable> described, Set<String> subjects) {}

    TableCatalog searchTables(Publication active, List<String> keywords, Long deadlineNanos) {
        var hit = (SearchHit) execute(active, McpToolType.SEARCH_METADATA, Map.of("keywords", keywords), deadlineNanos);
        var visible = visibleScopes(active);
        var subjects = new HashSet<String>();
        var tables = new ArrayList<Map<String, Object>>();
        for (var source : hit.dataSources()) {
            for (var table : source.tables()) {
                String schema = table.schema() == null ? source.defaultSchema() : table.schema();
                subjects.addAll(guard.subjects(visible, new SourceTable(source.id(), schema, table.table())));
                // Sample values are left to get_table_schema, which removes the protected ones.
                tables.add(tableView(source.id(), schema, table, false));
            }
        }
        hit.relations().forEach(relation -> subjects.add(relation.subjectId()));
        return new TableCatalog(Map.of("tables", tables, "relations", hit.relations()), Set.of(), subjects);
    }

    TableCatalog describeTables(Publication active, String dataSourceId, List<Map<String, Object>> requested,
                                Long deadlineNanos) {
        var arguments = requested.stream().map(table -> {
            Map<String, Object> item = new LinkedHashMap<>(table);
            item.put("data_source_id", dataSourceId);
            return item;
        }).toList();
        var metadata = (TableMetadata) execute(active, McpToolType.GET_TABLE_INFO, Map.of("tables", arguments), deadlineNanos);
        var visible = visibleScopes(active);
        var restricted = guard.restrictedTables(active.serviceId(), active.content());
        var described = new HashSet<SourceTable>();
        var subjects = new HashSet<String>();
        var tables = new ArrayList<Map<String, Object>>();
        for (var table : metadata.tables()) {
            var key = new SourceTable(dataSourceId, table.schema(), table.table());
            described.add(key);
            subjects.addAll(guard.subjects(visible, key));
            var safe = new TableDef(table.table(), table.schema(), table.description(), table.aliases(),
                guard.withoutProtectedSamples(table.table(), table.columns(), restricted.test(key)));
            tables.add(tableView(dataSourceId, table.schema(), safe, true));
        }
        metadata.relations().forEach(relation -> subjects.add(relation.subjectId()));
        return new TableCatalog(Map.of("tables", tables, "relations", metadata.relations()), described, subjects);
    }

    private static Map<String, Object> tableView(String dataSourceId, String schema, TableDef table, boolean samples) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("data_source_id", dataSourceId);
        view.put("schema", schema);
        view.put("table", table.table());
        view.put("description", table.description());
        view.put("aliases", table.aliases());
        view.put("columns", table.columns() == null ? List.of() : table.columns().stream().map(column -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", column.name());
            item.put("type", column.type());
            item.put("comment", column.comment());
            if (samples && column.sampleValues() != null && !column.sampleValues().isEmpty()) {
                item.put("sample_values", column.sampleValues());
            }
            if (InAppColumnPolicy.blocks(table.table(), column.name())) item.put("sensitive", true);
            return item;
        }).toList());
        return view;
    }

    /** @param subjectId null when a table belongs to no visible subject */
    record SqlRun(QueryResult result, Map<String, Object> replayArguments, Set<String> subjects, String subjectId) {}

    /** @param described tables whose schema the model read in this turn, or null when rerunning a stored query */
    SqlRun runSql(Publication active, String dataSourceId, String sql, Set<SourceTable> described, Long deadlineNanos) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("data_source_id", dataSourceId);
        arguments.put("sql", sql);
        var inspected = new AtomicReference<InAppSqlGuard.Inspection>();
        var limit = new AtomicInteger();
        var data = audited(active, McpToolType.EXECUTE_SQL, arguments, tool -> {
            var visible = visibleScopes(active);
            var inspection = guard.inspect(active.serviceId(), active.content(), visible, dataSourceId, sql, described);
            inspected.set(inspection);
            limit.set(tool.config() instanceof ToolConfig.ExecuteSqlConfig config ? config.getMaxRows() : 0);
            ToolTestData result;
            try {
                result = dispatcher.execute(active.serviceId(), active.content(), tool, arguments, deadlineNanos, visible);
            } catch (ToolExecuteException e) {
                throw guard.explain(e, inspection);
            }
            guard.checkResult(inspection, select(result).columns());
            return result;
        });
        var inspection = inspected.get();
        var check = ((SqlExecution) data).joinCheck();
        var evidence = new SqlEvidence(sql, inspection.dataSourceName(), inspection.tables(),
            Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(), Math.min(MAX_ROWS, guard.rowLimit(limit.get())),
            active.version(), check == null ? JoinCheck.unverified : check);
        String subject = inspection.subjectCovered()
            ? inspection.subjects().stream().sorted().findFirst().orElse(null) : null;
        return new SqlRun(view(select(data), QueryKind.sql, null, evidence), arguments, inspection.subjects(), subject);
    }

    private static StatementResult.SelectResult select(ToolTestData data) {
        return data instanceof SqlExecution execution && execution.results().size() == 1
            && execution.results().getFirst() instanceof StatementResult.SelectResult select && select.success()
            ? select : failedSelect();
    }

    private static StatementResult.SelectResult failedSelect() {
        throw new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR, "the query returned no result set");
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
            .map(item -> view((StatementResult.SelectResult) item, QueryKind.metric, evidence, null)).limit(1).toList();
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
            metric.timeZone(), result.timeGrain(), result.dimensions(), filters);
    }

    /** Restrict executable scopes while keeping the complete snapshot for shared-table policies. */
    private VisibleScopes visibleScopes(Publication active) {
        var visible = dispatcher.visibleScopes(active.serviceId(), active.content());
        String subjectId = active.selectedSubjectId();
        if (subjectId == null) return visible;
        var selected = visible.scopes().stream()
            .filter(item -> item.getScopeType() == McpDataScopeType.SUBJECT && subjectId.equals(item.getReferenceId()))
            .toList();
        if (selected.isEmpty()) throw new DatiException(ErrorCode.PERMISSION_DENIED);
        return new VisibleScopes(false, selected, List.of(subjectId));
    }

    private ToolTestData execute(Publication active, McpToolType type, Map<String, Object> args, Long deadlineNanos) {
        return audited(active, type, args, tool -> active.selectedSubjectId() == null
            ? dispatcher.execute(active.serviceId(), active.content(), tool, args, deadlineNanos)
            : dispatcher.execute(active.serviceId(), active.content(), tool, args, deadlineNanos, visibleScopes(active)));
    }

    private ToolTestData audited(Publication active, McpToolType type, Map<String, Object> args,
                                 Function<ResolvedTool, ToolTestData> call) {
        var content = active.content();
        try {
            return audit.record(active.serviceId(), active.version(), "PLATFORM_ASSISTANT", type.getToolName(), args, () -> {
                var tool = resolve(content, type)
                    .orElseThrow(() -> new DatiException(ErrorCode.MS_TOOL_DISABLED, type.getToolName()));
                return call.apply(tool);
            });
        } catch (ToolExecuteException failure) {
            var e = InAppSqlGuard.withoutInternals(failure);
            boolean dataPermission = "PERMISSION_DENIED".equals(e.getErrorCategory())
                && e.getToolError() != ToolError.SQL_POLICY_VIOLATION;
            var code = dataPermission ? ErrorCode.MS_QUERY_PERMISSION_DENIED : ErrorCode.INVALID_PARAMETER;
            throw new ToolRefused(code, e);
        }
    }

    private QueryResult view(StatementResult.SelectResult result, QueryKind kind, MetricEvidence evidence,
                             SqlEvidence sqlEvidence) {
        var columns = result.columns().stream().limit(MAX_COLUMNS).toList();
        var rows = result.rows().stream().limit(MAX_ROWS)
            .map(row -> row.stream().limit(MAX_COLUMNS).map(AssistantGovernedQuery::boundedCell).toList()).toList();
        return new QueryResult(kind, columns, rows, result.truncated() || result.rows().size() > MAX_ROWS
            || result.columns().size() > MAX_COLUMNS, result.rowFiltered(), evidence, sqlEvidence);
    }

    static Object boundedCell(Object value) {
        if (value == null || value instanceof Number || value instanceof Boolean) return value;
        String text = value.toString();
        return text.length() > 256 ? text.substring(0, 256) : text;
    }
}
