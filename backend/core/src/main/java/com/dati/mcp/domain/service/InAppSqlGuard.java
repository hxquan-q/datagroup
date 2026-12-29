package com.dati.mcp.domain.service;

import com.dati.base.RequestContext;
import com.dati.datasource.domain.model.ColumnDef;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.domain.service.TableMetadataService;
import com.dati.db.analysis.TableRef;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.db.rewrite.TableKey;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.service.PublishedToolDispatcher.VisibleScopes;
import com.dati.mcp.server.resolver.SnapshotToolResolver;
import com.dati.permission.domain.service.PermissionService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Checks free SQL written by the in-app assistant before it reaches the published execute_sql tool. It adds the
 * rules that external MCP calls do not have: one statement per call, tables described earlier in the turn, no data
 * restricted by a metric's permission dimension, and no sensitive columns. Anything it cannot resolve is refused.
 */
@Component
public class InAppSqlGuard {
    private static final int MAX_SUGGESTIONS = 5;
    private static final Pattern IDENTIFIER = Pattern.compile("[\\p{L}\\p{N}_$]+");
    private static final List<Pattern> UNKNOWN_COLUMN = List.of(
        Pattern.compile("Unknown column '([^']+)'", Pattern.CASE_INSENSITIVE),
        Pattern.compile("Column \"([^\"]+)\" not found", Pattern.CASE_INSENSITIVE),
        Pattern.compile("column \"?([\\w.]+)\"? does not exist", Pattern.CASE_INSENSITIVE));

    private final ScopeValidator scopeValidator;
    private final DataSourceService dataSources;
    private final TableMetadataService metadata;
    private final PermissionService permissions;
    private final SnapshotToolResolver resolver;
    private final QueryExecutionPipeline pipeline;

    public InAppSqlGuard(ScopeValidator scopeValidator, DataSourceService dataSources, TableMetadataService metadata,
                         PermissionService permissions, SnapshotToolResolver resolver, QueryExecutionPipeline pipeline) {
        this.scopeValidator = scopeValidator;
        this.dataSources = dataSources;
        this.metadata = metadata;
        this.permissions = permissions;
        this.resolver = resolver;
        this.pipeline = pipeline;
    }

    /** A table of one data source, compared without case. */
    public record SourceTable(String dataSourceId, TableKey table) {
        public SourceTable(String dataSourceId, String schema, String name) {
            this(dataSourceId, new TableKey(schema, name));
        }
    }

    /**
     * What an accepted statement reads.
     *
     * @param subjects       every subject visible to the caller that contains one of the tables
     * @param subjectCovered whether each table belongs to at least one of those subjects
     * @param labels         how often each lower-case label is expected in the result
     */
    public record Inspection(String dataSourceName, List<String> tables, Set<String> subjects, boolean subjectCovered,
                             Map<TableKey, List<String>> columns, Map<String, Integer> labels, boolean wildcard) {}

    /**
     * Accepts or refuses one statement for the current caller.
     *
     * @param described tables whose schema the model read in this turn, or null when that step is not required
     */
    public Inspection inspect(String serviceId, SnapshotContent content, VisibleScopes visible, String dataSourceId,
                              String sql, Set<SourceTable> described) {
        if (dataSourceId == null || dataSourceId.isBlank()) throw new ToolExecuteException(ToolError.PARAM_MISSING, "data_source_id");
        if (sql == null || sql.isBlank()) throw new ToolExecuteException(ToolError.PARAM_MISSING, "sql");
        // MySQL ends a string containing a backslash elsewhere than the parser does, so the checks could miss SQL.
        if (sql.indexOf('\\') >= 0) {
            throw new ToolExecuteException(ToolError.SQL_POLICY_VIOLATION, "backslashes are not supported in ad hoc SQL");
        }
        var analysis = QueryExecutionPipeline.validateReadOnlySql(sql);
        if (analysis.statements().size() != 1) {
            throw new ToolExecuteException(ToolError.SQL_POLICY_VIOLATION, "only one statement per call");
        }
        // The scope check comes first so later refusals say nothing about tables the caller cannot see.
        var covered = McpScopeResolution.resolvedDataSourceIds(visible.scopes());
        var source = dataSources.getDataSourceInternal(dataSourceId).filter(item -> covered.contains(dataSourceId))
            .orElseThrow(() -> new ToolExecuteException(ToolError.SCOPE_VIOLATION,
                "Data source " + dataSourceId + " not in service scope"));
        String defaultSchema = source.getDefaultSchema();
        var references = analysis.referencedTables();
        scopeValidator.validate(visible.scopes(), dataSourceId, references, analysis.createdTables(), defaultSchema);
        if (references.isEmpty()) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, "the query must read at least one published table");
        }

        var tables = new LinkedHashMap<TableKey, TableRef>();
        references.stream().sorted(Comparator.comparing(TableRef::qualifiedName))
            .forEach(reference -> tables.putIfAbsent(key(reference, defaultSchema), reference));
        if (described != null) {
            var missing = tables.keySet().stream().filter(table -> !described.contains(new SourceTable(dataSourceId, table)))
                .map(TableKey::qualifiedName).toList();
            if (!missing.isEmpty()) {
                throw new ToolExecuteException(ToolError.TABLE_SCHEMA_REQUIRED, String.join(", ", missing));
            }
        }
        var restricted = restrictedTables(serviceId, content);
        if (tables.keySet().stream().anyMatch(table -> restricted.test(new SourceTable(dataSourceId, table)))) {
            throw new ToolExecuteException(ToolError.USER_RESTRICTED_DATA);
        }

        var columns = new LinkedHashMap<TableKey, List<String>>();
        tables.forEach((table, reference) -> columns.put(table, columns(visible, dataSourceId, table, reference)));
        SqlColumnUse use;
        try {
            use = SqlColumnUse.check(sql, columns, defaultSchema);
        } catch (SqlColumnUse.UnknownColumn e) {
            throw suggest(new ToolExecuteException(ToolError.COLUMN_UNRESOLVED, e.getMessage()), e.getMessage(), columns, true);
        }
        var subjects = new LinkedHashSet<String>();
        boolean covers = true;
        for (var table : tables.keySet()) {
            var owners = subjects(visible, new SourceTable(dataSourceId, table));
            covers &= !owners.isEmpty();
            subjects.addAll(owners);
        }
        return new Inspection(source.getName(), columns.keySet().stream().map(TableKey::qualifiedName).toList(),
            Set.copyOf(subjects), covers, columns, use.labels(), use.wildcard());
    }

    /** Refuses a wildcard result that returned a sensitive column the stored metadata did not list. */
    public void checkResult(Inspection inspection, List<String> labels) {
        if (!inspection.wildcard() || labels == null) return;
        var seen = new HashMap<String, Integer>();
        for (String label : labels) {
            if (label == null || !IDENTIFIER.matcher(label).matches()
                || InAppColumnPolicy.classify(label) == InAppColumnPolicy.Decision.ALLOWED) {
                continue;
            }
            // A label the statement does not account for comes from an unlisted column, whose table is unknown.
            String name = label.toLowerCase(Locale.ROOT);
            if (seen.merge(name, 1, Integer::sum) > inspection.labels().getOrDefault(name, 0)) {
                throw new ToolExecuteException(ToolError.SENSITIVE_COLUMN, label);
            }
        }
    }

    /** Removes the executed statement, database accounts and addresses from a database error. */
    public static ToolExecuteException withoutInternals(ToolExecuteException failure) {
        if (failure.getToolError() != ToolError.SQL_EXECUTION_ERROR) return failure;
        String message = Objects.toString(failure.getMessage(), "");
        // H2 appends the statement it ran, which may contain injected row-policy predicates.
        String cleaned = message.replaceAll("(?s); SQL statement:.*?(\\[\\d+-\\d+]|$)", "")
            .replaceAll("jdbc:\\S+", "[connection]")
            .replaceAll("'[^']*'@'[^']*'", "[account]")
            .replaceAll("\\b\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?\\b", "[address]");
        return cleaned.equals(message) ? failure : new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR,
            cleaned.replaceFirst("^SQL execution failed: ", ""));
    }

    /** Cleans a database error and adds close column names to an unknown-column error. */
    public ToolExecuteException explain(ToolExecuteException failure, Inspection inspection) {
        if (failure.getToolError() != ToolError.SQL_EXECUTION_ERROR) return failure;
        var cleaned = withoutInternals(failure);
        String message = cleaned.getMessage();
        for (var pattern : UNKNOWN_COLUMN) {
            var match = pattern.matcher(message);
            if (match.find()) return suggest(cleaned, match.group(1), inspection.columns(), false);
        }
        return cleaned;
    }

    /** The rows a statement can return under the published execute_sql limit and the platform guardrail. */
    public int rowLimit(int configured) {
        return pipeline.rowLimit(configured);
    }

    public Set<String> subjects(VisibleScopes visible, SourceTable table) {
        return visible.scopes().stream().filter(scope -> scope.getScopeType() == McpDataScopeType.SUBJECT)
            .filter(scope -> scope.getResolvedTables().stream().anyMatch(item -> table.equals(sourceTable(item, null))))
            .map(scope -> scope.getReferenceId()).collect(Collectors.toUnmodifiableSet());
    }

    /** Columns safe to show the model: no sample values for sensitive columns or per-user restricted tables. */
    public List<ColumnDef> withoutProtectedSamples(String table, List<ColumnDef> columns, boolean restrictedTable) {
        return columns == null ? List.of() : columns.stream().map(column -> restrictedTable
            || InAppColumnPolicy.blocks(table, column.name()) ? new ColumnDef(column.name(), column.type(), column.comment(),
                column.aliases(), List.of()) : column).toList();
    }

    /**
     * Tables that hold data some published metric restricts per user, for a caller who is not an administrator.
     * The full snapshot counts, including metrics of subjects the caller cannot see. A metric whose permission
     * path cannot be resolved restricts its whole data source.
     */
    public Predicate<SourceTable> restrictedTables(String serviceId, SnapshotContent content) {
        if (content.getMetrics() == null || permissions.isAdmin(RequestContext.getUser())) return table -> false;
        var scopes = resolver.buildScopeItems(serviceId, content);
        var relations = content.getRelations() == null
            ? List.<com.dati.mcp.domain.model.McpServiceSnapshot.TableRelationDraft>of() : content.getRelations();
        Set<SourceTable> tables = new HashSet<>();
        Set<String> sources = new HashSet<>();
        for (var metric : content.getMetrics()) {
            if (metric.permissionDimension() == null || metric.permissionDimension().isBlank()) continue;
            var binding = InspectMetricExecutor.resolvePermissionBinding(metric, relations, content.getOntology(),
                MetricJoinPlanner.scope(metric, scopes)).orElse(null);
            if (binding == null) {
                sources.add(metric.dataSourceId());
                continue;
            }
            String defaultSchema = dataSources.getDataSourceInternal(metric.dataSourceId())
                .map(source -> source.getDefaultSchema()).orElse(null);
            tables.add(sourceTable(binding.fact(), defaultSchema));
            tables.add(sourceTable(binding.dimension(), defaultSchema));
            for (var step : binding.steps()) {
                tables.add(sourceTable(new McpResolvedTable(metric.dataSourceId(), step.factSchema(), step.factTable()), defaultSchema));
                tables.add(sourceTable(new McpResolvedTable(metric.dataSourceId(), step.dimensionSchema(), step.dimensionTable()), defaultSchema));
            }
        }
        return table -> sources.contains(table.dataSourceId()) || tables.contains(table);
    }

    private static SourceTable sourceTable(McpResolvedTable table, String defaultSchema) {
        return new SourceTable(table.dataSourceId(),
            McpDataScopeSchemas.effectiveSchema(table.schema(), defaultSchema), table.tableName());
    }

    private static TableKey key(TableRef reference, String defaultSchema) {
        return new TableKey(McpDataScopeSchemas.effectiveSchema(reference, defaultSchema), reference.name());
    }

    private List<String> columns(VisibleScopes visible, String dataSourceId, TableKey table, TableRef reference) {
        var found = metadata.getTableMeta(dataSourceId, table.schema(), reference.name());
        if (found.isEmpty() && McpDataScopeSchemas.allowedSchemas(visible.scopes(), dataSourceId).contains(table.schema())) {
            found = metadata.getPhysicalTableMeta(dataSourceId, table.schema(), reference.name());
        }
        var names = found.map(item -> item.columns().stream().map(ColumnDef::name).toList()).orElse(List.of());
        if (names.isEmpty()) {
            throw new ToolExecuteException(ToolError.COLUMN_UNRESOLVED, table.qualifiedName() + ".*");
        }
        return names;
    }

    /** @param sameName whether a column of exactly the unknown name may exist in one of the tables */
    private static ToolExecuteException suggest(ToolExecuteException failure, String unknown,
                                                Map<TableKey, List<String>> columns, boolean sameName) {
        String name = unknown.substring(unknown.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        record Candidate(String text, int distance) {}
        var close = new ArrayList<Candidate>();
        columns.forEach((table, names) -> names.stream().filter(column -> !InAppColumnPolicy.blocks(table.name(), column)
            && (sameName || !column.equalsIgnoreCase(name))).forEach(column -> {
            String candidate = column.toLowerCase(Locale.ROOT);
            boolean contained = name.length() > 2 && candidate.length() > 2
                && (candidate.contains(name) || name.contains(candidate));
            int distance = contained ? 1 : distance(name, candidate);
            if (distance <= Math.max(2, name.length() / 2)) {
                close.add(new Candidate(table.qualifiedName() + "." + column, distance));
            }
        }));
        if (close.isEmpty()) return failure;
        return failure.withDetail(" Similar columns: " + close.stream()
            .sorted(Comparator.comparingInt(Candidate::distance).thenComparing(Candidate::text))
            .limit(MAX_SUGGESTIONS).map(Candidate::text).collect(Collectors.joining(", ")) + ".");
    }

    private static int distance(String a, String b) {
        int[] previous = new int[b.length() + 1];
        Arrays.setAll(previous, i -> i);
        for (int i = 1; i <= a.length(); i++) {
            int[] current = new int[b.length() + 1];
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                current[j] = Math.min(Math.min(current[j - 1], previous[j]) + 1,
                    previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            }
            previous = current;
        }
        return previous[b.length()];
    }
}
