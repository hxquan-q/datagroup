package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.exception.ErrorMessages;
import com.dati.common.template.SqlRenderer;
import com.dati.common.template.TemplateParser;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableForeignKeyDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableForeignKeyPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.service.InspectMetricExecutor;
import com.dati.mcp.domain.service.QueryMetricExecutor;
import com.dati.mcp.repository.mapper.McpServiceSnapshotMapper;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.FirstPassDedup;
import com.dati.semantic.domain.model.ConceptRelation.Cardinality;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO.CatalogEntry;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.mapper.MetricMapper;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TableRelationPO;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SubjectPublishGate {
    private final SubjectDAO subjects;
    private final SubjectTableDAO subjectTables;
    private final TableInfoDAO tables;
    private final ColumnInfoDAO columns;
    private final TableRelationDAO relations;
    private final MetricDAO metrics;
    private final ConceptDAO concepts;
    private final ConceptRelationDAO conceptRelations;
    private final TableForeignKeyDAO foreignKeys;
    private final ValidationCaseService validations;
    private final PermissionService permissions;
    private final TemplateParser templates;
    private final SqlRenderer renderer;
    private final DataSourceService dataSources;
    private final OntologyGraphService ontology;

    @Schema(name = "SubjectPublishIssue")
    public record Issue(String code, String resourceId, String message) {}

    @Schema(name = "SubjectPublishReport")
    public record Report(List<Issue> blockers, List<Issue> warnings) {}

    @Transactional(readOnly = true)
    public Report preflight(String subjectId) {
        var subject = subjects.findById(subjectId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, subjectId));
        permissions.requireCurrentUser(ResourceType.SUBJECT, subjectId, Permission.VIEW, subject.getCreatedBy());
        return inspectDraft(subjectId);
    }

    public Report inspectDraft(String subjectId) {
        List<Issue> blockers = new ArrayList<>();
        List<Issue> warnings = new ArrayList<>();
        var tableIds = subjectTables.findBySubjectId(subjectId).stream().map(SubjectTablePO::getTableId).distinct().toList();
        var scopedTables = tables.findAllById(tableIds).stream().collect(Collectors.toMap(TableInfoPO::getId, Function.identity()));
        for (String tableId : tableIds) {
            if (!scopedTables.containsKey(tableId)) {
                blockers.add(new Issue("MISSING_TABLE", tableId, "A table linked to this subject no longer exists: " + tableId));
            }
        }
        var subjectRelations = relations.findBySubjectId(subjectId);
        var subjectConcepts = concepts.findBySubjectId(subjectId);
        var ontologyRelations = conceptRelations.findBySubjectId(subjectId);
        var subjectMetrics = metrics.findBySubjectId(subjectId);
        Map<String, Set<String>> columnNames = new HashMap<>();
        List<ColumnInfoPO> scopedColumns = List.of();
        if ((!subjectRelations.isEmpty() || !subjectConcepts.isEmpty()
            || subjectMetrics.stream().anyMatch(metric -> !isBlank(metric.getFactTableName()))) && !scopedTables.isEmpty()) {
            scopedColumns = columns.findByTableIdIn(new ArrayList<>(scopedTables.keySet()));
            for (var column : scopedColumns) {
                columnNames.computeIfAbsent(column.getTableId(), ignored -> new HashSet<>()).add(column.getName());
            }
        }
        var danglingJoins = subjectRelations.stream()
            .filter(relation -> !scopedTables.containsKey(relation.getFactTableId())
                || !scopedTables.containsKey(relation.getDimensionTableId())
                || !hasColumn(columnNames, relation.getFactTableId(), relation.getFactColumn())
                || !hasColumn(columnNames, relation.getDimensionTableId(), relation.getDimensionColumn()))
            .toList();
        var invalidJoins = danglingJoins.stream().map(TableRelationPO::getId).collect(Collectors.toSet());
        var tableNames = tableNames(danglingJoins, scopedTables);
        for (var relation : danglingJoins) {
            blockers.add(localizedIssue(ErrorCode.SM_DANGLING_RELATION, relation.getId(),
                tableNames.getOrDefault(relation.getFactTableId(), relation.getFactTableId()), relation.getFactColumn(),
                tableNames.getOrDefault(relation.getDimensionTableId(), relation.getDimensionTableId()),
                relation.getDimensionColumn()));
        }
        Map<String, TableInfoPO> mappedConcepts = new HashMap<>();
        for (var concept : subjectConcepts) {
            var association = concept.getSubjectTable();
            var table = association == null ? null : scopedTables.get(association.getTableId());
            if (table == null || !subjectId.equals(association.getSubjectId())
                || !hasExactColumn(columnNames, table.getId(), concept.getPrimaryKeyColumn())
                || (concept.getDisplayColumn() != null
                    && !hasExactColumn(columnNames, table.getId(), concept.getDisplayColumn()))) {
                blockers.add(localizedIssue(ErrorCode.SM_ONTOLOGY_MAPPING_INVALID, concept.getId(), concept.getName()));
            } else {
                mappedConcepts.put(concept.getId(), table);
            }
        }
        var joins = subjectRelations.stream().filter(relation -> !invalidJoins.contains(relation.getId()))
            .collect(Collectors.toMap(TableRelationPO::getId, Function.identity()));
        var keys = ontologyRelations.isEmpty() || scopedTables.isEmpty() ? List.<TableForeignKeyPO>of()
            : SingleColumnForeignKeys.select(foreignKeys.findByTableIdIn(scopedTables.keySet()), scopedTables.values());
        for (var relation : ontologyRelations) {
            var from = mappedConcepts.get(relation.getFromConceptId());
            var to = mappedConcepts.get(relation.getToConceptId());
            var join = joins.get(relation.getTableRelationId());
            if (from == null || to == null || join == null
                || !connects(join, from.getId(), to.getId())) {
                blockers.add(localizedIssue(ErrorCode.SM_ONTOLOGY_RELATION_INVALID, relation.getId(), relation.getName()));
                continue;
            }
            var cardinality = inferCardinality(join, from, to, scopedColumns, keys);
            if (cardinality == null) {
                warnings.add(localizedIssue(ErrorCode.SM_ONTOLOGY_CARDINALITY_UNKNOWN, relation.getId(), relation.getName()));
            } else if (cardinality != relation.getCardinality()) {
                blockers.add(localizedIssue(ErrorCode.SM_ONTOLOGY_CARDINALITY_CONFLICT,
                    relation.getId(), relation.getName(), cardinality));
            }
        }
        for (var table : scopedTables.values()) {
            if ((table.isTimeWindowRequired() || table.isSqlBlocked()) && isBlank(table.getTimeColumn())) {
                warnings.add(new Issue("TIME_WINDOW_MISSING", table.getId(),
                    "Configure a time column for " + table.getName()));
            }
        }
        var singleKeys = McpServiceSnapshotMapper.singlePrimaryKeys(scopedColumns);
        List<McpServiceSnapshot.TableRelationDraft> permissionJoins = subjectMetrics.stream()
            .anyMatch(metric -> !isBlank(metric.getPermissionDimension()))
            ? joins.values().stream()
                .filter(join -> hasExactColumn(columnNames, join.getFactTableId(), join.getFactColumn())
                    && hasExactColumn(columnNames, join.getDimensionTableId(), join.getDimensionColumn()))
                .map(join -> McpServiceSnapshotMapper.toTableRelationDraft(join,
                    scopedTables.get(join.getFactTableId()), scopedTables.get(join.getDimensionTableId()), singleKeys))
                .toList()
            : List.of();
        var permissionGraph = permissionJoins.isEmpty() ? com.dati.semantic.domain.model.OntologyGraph.EMPTY
            : ontology.buildSnapshot(List.of(subjectId));
        var permissionScope = scopedTables.values().stream()
            .map(t -> new McpResolvedTable(t.getDataSourceId(), t.getSchema(), t.getName())).collect(Collectors.toSet());
        for (var metric : subjectMetrics) {
            checkMetric(metric, scopedTables.values(), columnNames, blockers, warnings);
            if (!isBlank(metric.getPermissionDimension())) {
                var draft = McpServiceSnapshotMapper.toMetricDraft(MetricMapper.toMetric(metric));
                if (InspectMetricExecutor.resolvePermissionBinding(draft, permissionJoins, permissionGraph, permissionScope).isEmpty()) {
                    blockers.add(invalidPermissionBinding(draft));
                }
            }
            if (metric.getConceptId() != null) {
                var mapped = mappedConcepts.get(metric.getConceptId());
                if (mapped == null || (!isBlank(metric.getFactTableName())
                    && !containsTable(List.of(mapped), metric.getDataSourceId(), metric.getFactSchema(), metric.getFactTableName()))) {
                    warnings.add(localizedIssue(ErrorCode.SM_ONTOLOGY_METRIC_FACT_MISMATCH, metric.getId(), metric.getName()));
                }
            }
            if (metric.getDimensionMappings() != null) {
                for (var dimension : metric.getDimensionMappings()) {
                    if (dimension != null && !isBlank(dimension.getTableName()) && !containsTable(mappedConcepts.values(),
                        metric.getDataSourceId(), dimension.getSchema(), dimension.getTableName())) {
                        warnings.add(localizedIssue(ErrorCode.SM_ONTOLOGY_DIMENSION_UNMAPPED,
                            metric.getId(), metric.getName(), dimension.getName()));
                    }
                }
            }
        }
        for (var validation : validations.publishValidationIssues(List.of(subjectId))) {
            blockers.add(validationBlocker(validation));
        }
        return new Report(List.copyOf(blockers), List.copyOf(warnings));
    }

    public List<Issue> inspectFrozenValidationEvidence(List<String> subjectIds, McpServiceSnapshot.SnapshotContent candidate) {
        return validations.publishFrozenValidationIssues(subjectIds, candidate).stream()
            .map(SubjectPublishGate::validationBlocker).toList();
    }

    private static Issue validationBlocker(ValidationCaseService.PublishValidationIssue validation) {
        return switch (validation.kind()) {
            case ACCESS_REQUIRED, SOURCE_UNAVAILABLE -> new Issue("VALIDATION_ACCESS_REQUIRED", null, validation.message());
            case NOT_RUN -> new Issue("VALIDATION_NOT_RUN", validation.caseId(), validation.message());
            case FAILED -> new Issue("VALIDATION_FAILED", validation.caseId(), validation.message());
            case STALE -> new Issue("VALIDATION_STALE", validation.caseId(), validation.message());
        };
    }

    /** Checks mandatory row-filter bindings against the candidate's own frozen scopes and current catalog. */
    public List<Issue> inspectFrozenPermissionBindings(McpServiceSnapshot.SnapshotContent candidate) {
        var protectedMetrics = candidate.getMetrics().stream()
            .filter(metric -> !isBlank(metric.permissionDimension())).toList();
        if (protectedMetrics.isEmpty()) return List.of();

        var scopesBySubject = candidate.getDataScopes().stream()
            .filter(scope -> scope.scopeType() == McpDataScopeType.SUBJECT)
            .collect(Collectors.toMap(McpServiceSnapshot.DataScopeDraft::referenceId,
                scope -> Set.copyOf(scope.resolvedTables()), (first, duplicate) -> first));
        var subjectIds = protectedMetrics.stream().map(McpServiceSnapshot.MetricDraft::subjectId).distinct().toList();
        var catalogBySubject = subjectTables.findCurrentCatalog(subjectIds).stream()
            .collect(Collectors.groupingBy(CatalogEntry::getSubjectId));
        return protectedMetrics.stream()
            .filter(metric -> InspectMetricExecutor.resolvePermissionBinding(metric, candidate.getRelations(),
                    candidate.getOntology(), scopesBySubject.getOrDefault(metric.subjectId(), Set.of()))
                .filter(binding -> {
                    var rows = catalogBySubject.getOrDefault(metric.subjectId(), List.of());
                    var scope = scopesBySubject.getOrDefault(metric.subjectId(), Set.of());
                    return containsBindingTable(rows, scope, binding.fact(), null)
                        && containsBindingTable(rows, scope, binding.dimension(), binding.column())
                        && binding.steps().stream().allMatch(step ->
                            containsBindingTable(rows, scope, new McpResolvedTable(metric.dataSourceId(),
                                step.factSchema(), step.factTable()), step.factColumn())
                            && containsBindingTable(rows, scope, new McpResolvedTable(metric.dataSourceId(),
                                step.dimensionSchema(), step.dimensionTable()), step.dimensionColumn()));
                }).isEmpty())
            .map(SubjectPublishGate::invalidPermissionBinding)
            .toList();
    }

    private static boolean containsBindingTable(List<CatalogEntry> rows, Set<McpResolvedTable> scope,
                                                 McpResolvedTable table, String column) {
        var candidates = rows.stream()
            .filter(row -> matchesTable(table.dataSourceId(), table.schema(), table.tableName(),
                row.getDataSourceId(), row.getSchemaName(), row.getTableName()))
            .filter(row -> scope.contains(new McpResolvedTable(row.getDataSourceId(), row.getSchemaName(), row.getTableName())))
            .toList();
        return candidates.stream().map(CatalogEntry::getTableId).distinct().count() == 1
            && (column == null || candidates.stream().anyMatch(row -> column.equalsIgnoreCase(row.getColumnName())));
    }

    private static Issue invalidPermissionBinding(McpServiceSnapshot.MetricDraft metric) {
        return localizedIssue(ErrorCode.SM_METRIC_PERMISSION_BINDING_INVALID,
            metric.metricId(), metric.name(), metric.permissionDimension());
    }

    private static boolean connects(TableRelationPO join, String from, String to) {
        return (from.equals(join.getFactTableId()) && to.equals(join.getDimensionTableId()))
            || (to.equals(join.getFactTableId()) && from.equals(join.getDimensionTableId()));
    }

    /** Names of the tables the joins reference, including tables no longer linked to the subject. */
    private Map<String, String> tableNames(List<TableRelationPO> joins, Map<String, TableInfoPO> scopedTables) {
        Map<String, String> names = new HashMap<>();
        scopedTables.forEach((id, table) -> names.put(id, table.getName()));
        var unscoped = joins.stream().flatMap(join -> java.util.stream.Stream.of(join.getFactTableId(), join.getDimensionTableId()))
            .filter(id -> !names.containsKey(id)).distinct().toList();
        if (!unscoped.isEmpty()) {
            tables.findAllById(unscoped).forEach(table -> names.put(table.getId(), table.getName()));
        }
        return names;
    }

    private static Issue localizedIssue(ErrorCode code, String id, Object... args) {
        return new Issue(code.name().substring(3), id, ErrorMessages.formatLocalized(code, args, LocaleContextHolder.getLocale()));
    }

    private static Cardinality inferCardinality(TableRelationPO join, TableInfoPO from, TableInfoPO to,
                                                List<ColumnInfoPO> columns, List<TableForeignKeyPO> keys) {
        if (from.getId().equals(to.getId())) {
            return null;
        }
        boolean forward = from.getId().equals(join.getFactTableId());
        String fromColumn = forward ? join.getFactColumn() : join.getDimensionColumn();
        String toColumn = forward ? join.getDimensionColumn() : join.getFactColumn();
        boolean fromFk = hasForeignKey(keys, from, fromColumn, to, toColumn);
        boolean toFk = hasForeignKey(keys, to, toColumn, from, fromColumn);
        if (fromFk == toFk) {
            return null;
        }
        TableInfoPO referencing = fromFk ? from : to;
        String referencingColumn = fromFk ? fromColumn : toColumn;
        if (columns.stream().anyMatch(column -> referencing.getId().equals(column.getTableId())
            && referencingColumn.equals(column.getName()) && column.isUniqueKey())) {
            return "ONE_TO_ONE".equals(join.getCardinality()) ? Cardinality.ONE_TO_ONE : null;
        }
        return fromFk ? Cardinality.MANY_TO_ONE : Cardinality.ONE_TO_MANY;
    }

    private static boolean hasForeignKey(List<TableForeignKeyPO> keys, TableInfoPO from, String fromColumn,
                                         TableInfoPO to, String toColumn) {
        return keys.stream().anyMatch(key -> from.getId().equals(key.getTableId())
            && Objects.equals(to.getSchema(), key.getRefSchema()) && Objects.equals(to.getName(), key.getRefTable())
            && Objects.equals(fromColumn, key.getColumnName()) && Objects.equals(toColumn, key.getRefColumn()));
    }

    private static boolean hasExactColumn(Map<String, Set<String>> columns, String tableId, String column) {
        return column != null && columns.getOrDefault(tableId, Set.of()).contains(column);
    }

    private void checkMetric(MetricPO metric, Iterable<TableInfoPO> scopedTables, Map<String, Set<String>> columnNames,
                             List<Issue> blockers, List<Issue> warnings) {
        if (metric.getFirstPassDedup() != null && dataSources.getDataSourceInternal(metric.getDataSourceId())
            .filter(source -> FirstPassDedup.supports(source.getType())).isEmpty()) {
            blockers.add(new Issue("FIRST_PASS_DIALECT_UNSUPPORTED", metric.getId(),
                metric.getName() + ": " + FirstPassDedup.UNSUPPORTED_DIALECT));
        }
        if (isBlank(metric.getDescription())) {
            warnings.add(new Issue("METRIC_DESCRIPTION_MISSING", metric.getId(), "Describe the business definition of " + metric.getName()));
        }
        if (!isBlank(metric.getFactTableName())) {
            checkStructuredReferences(metric, scopedTables, columnNames, blockers);
        }
        try {
            if (!isBlank(metric.getFactTableName())) {
                for (String expression : List.of(value(metric.getMeasureExpression()), value(metric.getNumeratorExpression()),
                    value(metric.getDenominatorExpression()))) {
                    if (!expression.isBlank()) requireSingleSelect("SELECT " + expression);
                }
            } else {
                String sql = value(metric.getSqlTemplate());
                if (QueryMetricExecutor.containsRawPlaceholder(sql)) {
                    throw new IllegalArgumentException("Metric SQL requires bound placeholders");
                }
                var template = templates.parse(sql);
                Map<String, Object> examples = new HashMap<>();
                template.getVariables().forEach(variable -> examples.put(variable, 1));
                var analysis = requireSingleSelect(renderer.render(template, examples).sql());
                if (analysis.referencedTables().stream().anyMatch(ref ->
                    !containsTable(scopedTables, metric.getDataSourceId(), ref.schema(), ref.name()))) {
                    blockers.add(new Issue("METRIC_TABLE_OUT_OF_SCOPE", metric.getId(), metric.getName() + ": SQL references a table outside the subject scope"));
                }
            }
        } catch (RuntimeException e) {
            blockers.add(new Issue("INVALID_METRIC_SQL", metric.getId(), metric.getName() + ": metric SQL must be a valid read-only query"));
        }
    }

    private static void checkStructuredReferences(MetricPO metric, Iterable<TableInfoPO> scopedTables,
                                                  Map<String, Set<String>> columnNames, List<Issue> blockers) {
        var fact = resolveMetricTable(metric, scopedTables, metric.getFactSchema(), metric.getFactTableName(), blockers);
        Set<String> factColumns = new LinkedHashSet<>();
        if (!isBlank(metric.getTimeField())) {
            factColumns.add(metric.getTimeField());
        }
        if (metric.getFirstPassDedup() != null) {
            var firstPass = metric.getFirstPassDedup();
            try {
                firstPass.validate();
                factColumns.addAll(firstPass.partitionColumns());
                factColumns.addAll(firstPass.orderColumns());
                if (firstPass.eligibility() != null) {
                    firstPass.eligibility().forEach(filter -> factColumns.add(filter.column()));
                }
            } catch (IllegalArgumentException e) {
                blockers.add(localizedIssue(ErrorCode.SM_FIRST_PASS_DEFINITION_INVALID, metric.getId(), metric.getName()));
            }
        }
        for (String column : factColumns) {
            requireMetricColumn(metric, fact, column, columnNames, blockers);
        }
        if (metric.getDimensionMappings() != null) {
            for (var dimension : metric.getDimensionMappings()) {
                if (dimension == null) continue;
                String schema = isBlank(dimension.getSchema()) ? metric.getFactSchema() : dimension.getSchema();
                var table = resolveMetricTable(metric, scopedTables, schema, dimension.getTableName(), blockers);
                requireMetricColumn(metric, table, dimension.getColumn(), columnNames, blockers);
            }
        }
    }

    private static TableInfoPO resolveMetricTable(MetricPO metric, Iterable<TableInfoPO> tables, String schema,
                                                    String name, List<Issue> blockers) {
        var matches = new ArrayList<TableInfoPO>();
        for (var table : tables) {
            if (matchesTable(metric.getDataSourceId(), schema, name,
                table.getDataSourceId(), table.getSchema(), table.getName())) {
                matches.add(table);
            }
        }
        if (matches.size() == 1) {
            return matches.getFirst();
        }
        String reference = isBlank(schema) ? name : schema + "." + name;
        blockers.add(localizedIssue(matches.isEmpty() ? ErrorCode.SM_METRIC_TABLE_OUT_OF_SCOPE : ErrorCode.SM_METRIC_TABLE_AMBIGUOUS,
            metric.getId(), metric.getName(), reference));
        return null;
    }

    private static boolean matchesTable(String dataSourceId, String schema, String name,
                                        String catalogDataSourceId, String catalogSchema, String catalogName) {
        return Objects.equals(dataSourceId, catalogDataSourceId) && !isBlank(name)
            && name.equalsIgnoreCase(catalogName) && (isBlank(schema) || schema.equalsIgnoreCase(catalogSchema));
    }

    private static void requireMetricColumn(MetricPO metric, TableInfoPO table, String column,
                                            Map<String, Set<String>> columnNames, List<Issue> blockers) {
        if (table != null && !hasColumn(columnNames, table.getId(), column)) {
            String reference = isBlank(table.getSchema()) ? table.getName() : table.getSchema() + "." + table.getName();
            blockers.add(localizedIssue(ErrorCode.SM_METRIC_COLUMN_MISSING, metric.getId(), metric.getName(), reference, column));
        }
    }

    private static com.dati.db.analysis.SqlAnalysisResult requireSingleSelect(String sql) {
        var analysis = QueryExecutionPipeline.validateReadOnlySql(sql);
        if (analysis.statements().size() != 1) throw new IllegalArgumentException("Expected one SELECT");
        return analysis;
    }

    private static boolean containsTable(Iterable<TableInfoPO> tables, String source, String schema, String name) {
        for (var table : tables) {
            if (java.util.Objects.equals(table.getDataSourceId(), source) && name.equalsIgnoreCase(table.getName())
                && (schema == null || schema.equalsIgnoreCase(table.getSchema()))) return true;
        }
        return false;
    }

    private static boolean hasColumn(Map<String, Set<String>> columns, String tableId, String column) {
        return !isBlank(column) && columns.getOrDefault(tableId, Set.of()).stream().anyMatch(column::equalsIgnoreCase);
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    private static String value(String text) {
        return text == null ? "" : text;
    }
}
