package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.template.SqlRenderer;
import com.dati.common.template.TemplateParser;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.mcp.domain.service.QueryMetricExecutor;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.FirstPassDedup;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
    private final ValidationCaseService validations;
    private final PermissionService permissions;
    private final TemplateParser templates;
    private final SqlRenderer renderer;
    private final DataSourceService dataSources;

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
        Map<String, Set<String>> columnNames = new HashMap<>();
        if (!subjectRelations.isEmpty() && !scopedTables.isEmpty()) {
            for (var column : columns.findByTableIdIn(new ArrayList<>(scopedTables.keySet()))) {
                columnNames.computeIfAbsent(column.getTableId(), ignored -> new HashSet<>()).add(column.getName());
            }
        }
        for (var relation : subjectRelations) {
            if (!scopedTables.containsKey(relation.getFactTableId()) || !scopedTables.containsKey(relation.getDimensionTableId())
                || !hasColumn(columnNames, relation.getFactTableId(), relation.getFactColumn())
                || !hasColumn(columnNames, relation.getDimensionTableId(), relation.getDimensionColumn())) {
                blockers.add(new Issue("DANGLING_RELATION", relation.getId(),
                    "A relation references a table or column outside the current subject metadata: "
                        + relation.getFactTableId() + " → " + relation.getDimensionTableId()));
            }
        }
        for (var table : scopedTables.values()) {
            if ((table.isTimeWindowRequired() || table.isSqlBlocked()) && isBlank(table.getTimeColumn())) {
                warnings.add(new Issue("TIME_WINDOW_MISSING", table.getId(),
                    "Configure a time column for " + table.getName()));
            }
        }
        for (var metric : metrics.findBySubjectId(subjectId)) {
            checkMetric(metric, scopedTables.values(), blockers, warnings);
        }
        try {
            for (String message : validations.publishBlockingMessages(List.of(subjectId))) {
                blockers.add(new Issue("VALIDATION_FAILED", null, message));
                if (message.endsWith("changed after validation")) {
                    warnings.add(new Issue("VALIDATION_STALE", null, message));
                }
            }
        } catch (DatiException e) {
            if (e.getCode() != ErrorCode.PERMISSION_DENIED) throw e;
            blockers.add(new Issue("VALIDATION_ACCESS_REQUIRED", null, "A validation requires access to its metric data source"));
        }
        return new Report(List.copyOf(blockers), List.copyOf(warnings));
    }

    private void checkMetric(MetricPO metric, Iterable<TableInfoPO> scopedTables, List<Issue> blockers, List<Issue> warnings) {
        if (metric.getFirstPassDedup() != null && dataSources.getDataSourceInternal(metric.getDataSourceId())
            .filter(source -> FirstPassDedup.supports(source.getType())).isEmpty()) {
            blockers.add(new Issue("FIRST_PASS_DIALECT_UNSUPPORTED", metric.getId(),
                metric.getName() + ": " + FirstPassDedup.UNSUPPORTED_DIALECT));
        }
        if (isBlank(metric.getDescription())) {
            warnings.add(new Issue("METRIC_DESCRIPTION_MISSING", metric.getId(), "Describe the business definition of " + metric.getName()));
        }
        try {
            if (!isBlank(metric.getFactTableName())) {
                if (!containsTable(scopedTables, metric.getDataSourceId(), metric.getFactSchema(), metric.getFactTableName())) {
                    blockers.add(new Issue("METRIC_TABLE_OUT_OF_SCOPE", metric.getId(), metric.getName() + ": fact table is outside the subject scope"));
                }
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
        return columns.getOrDefault(tableId, Set.of()).stream().anyMatch(name -> name.equalsIgnoreCase(column));
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    private static String value(String text) {
        return text == null ? "" : text;
    }
}
