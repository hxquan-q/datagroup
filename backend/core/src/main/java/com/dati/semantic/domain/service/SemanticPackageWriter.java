package com.dati.semantic.domain.service;

import com.dati.datasource.domain.model.ColumnInfo;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.model.TableInfo;
import com.dati.datasource.domain.service.ColumnService;
import com.dati.datasource.domain.service.ColumnValueService;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.domain.service.TableService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.datasource.server.pojo.AddTableRequest;
import com.dati.db.DbType;
import com.dati.mcp.domain.model.McpCustomTool;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpPrompt;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.service.McpPromptService;
import com.dati.mcp.domain.service.McpServiceAccessService;
import com.dati.mcp.domain.service.McpServiceDataScopeService;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.mcp.domain.service.McpToolService;
import com.dati.mcp.repository.dao.McpPrebuiltToolConfigDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceDataScopeDAO;
import com.dati.mcp.repository.mapper.McpServiceDataScopeMapper;
import com.dati.mcp.repository.po.McpCustomToolPO;
import com.dati.mcp.repository.po.McpPrebuiltToolConfigPO;
import com.dati.mcp.repository.po.McpPromptPO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.semantic.domain.model.Concept;
import com.dati.semantic.domain.model.ConceptRelation;
import com.dati.semantic.domain.model.FirstPassDedup;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.SemanticPackage.ColumnEntry;
import com.dati.semantic.domain.model.SemanticPackage.ConceptEntry;
import com.dati.semantic.domain.model.SemanticPackage.ConceptRelationEntry;
import com.dati.semantic.domain.model.SemanticPackage.CustomToolEntry;
import com.dati.semantic.domain.model.SemanticPackage.JoinRef;
import com.dati.semantic.domain.model.SemanticPackage.McpServiceEntry;
import com.dati.semantic.domain.model.SemanticPackage.MetricEntry;
import com.dati.semantic.domain.model.SemanticPackage.PrebuiltToolEntry;
import com.dati.semantic.domain.model.SemanticPackage.PromptEntry;
import com.dati.semantic.domain.model.SemanticPackage.RelationEntry;
import com.dati.semantic.domain.model.SemanticPackage.ScopeEntry;
import com.dati.semantic.domain.model.SemanticPackage.TableEntry;
import com.dati.semantic.domain.model.SemanticPackage.TableRef;
import com.dati.semantic.domain.model.SemanticPackage.TermEntry;
import com.dati.semantic.domain.model.SemanticPackage.TermLink;
import com.dati.semantic.domain.model.SemanticPackage.ValidationCaseEntry;
import com.dati.semantic.domain.model.SemanticPackageImport.AppliedService;
import com.dati.semantic.domain.model.Subject;
import com.dati.semantic.domain.model.TableRelation;
import com.dati.semantic.domain.model.Term;
import com.dati.semantic.domain.model.ValidationCase;
import com.dati.semantic.domain.service.SemanticPackagePlanner.ColumnStep;
import com.dati.semantic.domain.service.SemanticPackagePlanner.Plan;
import com.dati.semantic.domain.service.SemanticPackagePlanner.ServiceStep;
import com.dati.semantic.domain.service.SemanticPackagePlanner.Step;
import com.dati.semantic.domain.service.SemanticPackagePlanner.SubjectStep;
import com.dati.semantic.domain.service.SemanticPackagePlanner.TableStep;
import com.dati.semantic.domain.service.SemanticPackagePlanner.TermStep;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.po.ConceptPO;
import com.dati.semantic.repository.po.ConceptRelationPO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.TableRelationPO;
import com.dati.semantic.repository.po.ValidationCasePO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.dati.semantic.domain.service.SemanticPackageProjection.tableMatchKey;
import static com.dati.semantic.domain.service.SemanticPackageProjection.unchanged;

/**
 * Carries out a {@link Plan} inside the caller's transaction through the same services the console uses, so
 * their validation, permission checks and search indexing apply. Optional text the package leaves empty is
 * written as an empty string where the services keep a stored value for null; other empty fields are passed as
 * null and keep their stored value, as {@link SemanticPackageProjection} describes for each kind of object. Value
 * extraction of a column is only ever turned on, and the live call timeout of an existing MCP service is never
 * changed.
 */
@Component
@RequiredArgsConstructor
class SemanticPackageWriter {

    private final DataSourceService dataSources;
    private final TableService tableService;
    private final ColumnService columnService;
    private final ColumnValueService valueService;
    private final TableInfoDAO tables;
    private final ColumnInfoDAO columns;
    private final SubjectService subjectService;
    private final TermService termService;
    private final TableRelationService relationService;
    private final OntologyService ontologyService;
    private final MetricService metricService;
    private final ValidationCaseService caseService;
    private final TableRelationDAO tableRelations;
    private final ConceptDAO concepts;
    private final MetricDAO metrics;
    private final McpServiceService serviceService;
    private final McpServiceAccessService accessService;
    private final McpServiceDataScopeService scopeService;
    private final McpToolService toolService;
    private final McpPromptService promptService;
    private final McpServiceDAO serviceDAO;
    private final McpServiceDataScopeDAO scopeDAO;
    private final McpPrebuiltToolConfigDAO prebuiltDAO;

    /**
     * Where a plan is written: the existing data source {@code dataSourceId}, or, when it is null, a new data source
     * created from {@code connection}.
     */
    record Destination(String dataSourceId, DataSource connection) {
    }

    /** Search documents the writes changed immediately, which a rollback does not undo. */
    static final class IndexedChanges {
        final Set<String> createdTables = new LinkedHashSet<>();
        final Set<String> updatedTables = new LinkedHashSet<>();
        final Set<String> updatedColumns = new LinkedHashSet<>();
        final Set<String> createdSubjects = new LinkedHashSet<>();
        final Set<String> updatedSubjects = new LinkedHashSet<>();
    }

    record Written(String dataSourceId, List<AppliedService> services) {
    }

    Written write(Plan plan, Destination destination, String actor, IndexedChanges indexed) {
        String dataSourceId = destination.dataSourceId();
        if (dataSourceId == null) {
            destination.connection().setCreatedBy(actor);
            destination.connection().setUpdatedBy(actor);
            dataSourceId = dataSources.addDataSource(destination.connection());
        }
        DbType type = destination.connection().getType();
        Map<String, TableInfoPO> tablesByKey = writeTables(plan.tables(), dataSourceId, actor, indexed);
        Map<String, String> subjectIds = new HashMap<>();
        for (SubjectStep subject : plan.subjects()) {
            subjectIds.put(subject.entry().name(),
                writeSubject(subject, dataSourceId, type, tablesByKey, actor, indexed));
        }
        List<AppliedService> services = new ArrayList<>();
        for (ServiceStep service : plan.services()) {
            services.add(writeService(service, dataSourceId, subjectIds, actor));
        }
        return new Written(dataSourceId, services);
    }

    // ── tables, columns, values ──

    private Map<String, TableInfoPO> writeTables(List<TableStep> steps, String dataSourceId, String actor,
                                                 IndexedChanges indexed) {
        List<AddTableRequest> additions = steps.stream().filter(step -> step.existing() == null)
            .map(step -> {
                var request = new AddTableRequest();
                request.setSchema(step.entry().schema());
                request.setName(step.entry().name());
                return request;
            }).toList();
        if (!additions.isEmpty()) {
            indexed.createdTables.addAll(tableService.batchAddTables(dataSourceId, additions));
        }
        Map<String, TableInfoPO> tablesByKey = tables.findByDataSourceId(dataSourceId).stream()
            .collect(Collectors.toMap(table -> tableMatchKey(table.getSchema(), table.getName()), Function.identity(),
                (first, second) -> first));
        for (TableStep step : steps) {
            TableInfoPO table = tablesByKey.get(tableMatchKey(step.entry().schema(), step.entry().name()));
            boolean existed = step.existing() != null;
            if (!unchanged(SemanticPackageProjection.table(table, List.of()), step.entry())) {
                if (existed) {
                    indexed.updatedTables.add(table.getId());
                }
                tableService.updateTable(dataSourceId, table.getId(), tableInfo(step.entry(), actor));
            }
            Map<String, ColumnInfoPO> columnsByName = columns.findByTableId(table.getId()).stream()
                .collect(Collectors.toMap(ColumnInfoPO::getName, Function.identity(), (first, second) -> first));
            for (ColumnStep columnStep : step.columns()) {
                writeColumn(columnStep, dataSourceId, table, columnsByName.get(columnStep.entry().name()), existed,
                    actor, indexed);
            }
        }
        return tablesByKey;
    }

    private void writeColumn(ColumnStep step, String dataSourceId, TableInfoPO table, ColumnInfoPO column,
                             boolean tableExisted, String actor, IndexedChanges indexed) {
        ColumnEntry entry = step.entry();
        if (!unchanged(SemanticPackageProjection.column(column, List.of()), entry)) {
            if (tableExisted) {
                indexed.updatedTables.add(table.getId());
                indexed.updatedColumns.add(column.getId());
            }
            var info = new ColumnInfo();
            info.setAliases(new ArrayList<>(entry.aliases()));
            info.setDescription(orEmpty(entry.description()));
            info.setExtractValueEnabled(entry.extractValueEnabled() ? Boolean.TRUE : null);
            info.setUpdatedBy(actor);
            columnService.updateColumn(dataSourceId, table.getId(), column.getId(), info);
        }
        List<ColumnValueService.ValueItem> items = step.values().stream().filter(Step::writes).map(value -> {
            var item = new ColumnValueService.ValueItem();
            item.setId(value.existing() == null ? null : value.existing().getId());
            item.setValue(value.entry().value());
            item.setSynonyms(new ArrayList<>(value.entry().synonyms()));
            return item;
        }).toList();
        if (!items.isEmpty()) {
            valueService.saveValues(dataSourceId, table.getId(), column.getId(), items, null);
        }
    }

    private static TableInfo tableInfo(TableEntry entry, String actor) {
        var info = new TableInfo();
        info.setAliases(new ArrayList<>(entry.aliases()));
        info.setDescription(entry.description());
        info.setTimeColumn(orEmpty(entry.timeColumn()));
        info.setTimeWindowRequired(entry.timeWindowRequired());
        info.setMaxRangeDays(entry.maxRangeDays());
        info.setSqlBlocked(entry.sqlBlocked());
        info.setUpdatedBy(actor);
        return info;
    }

    // ── subjects and their objects ──

    private String writeSubject(SubjectStep step, String dataSourceId, DbType type,
                                Map<String, TableInfoPO> tablesByKey, String actor, IndexedChanges indexed) {
        var entry = step.entry();
        String subjectId;
        if (step.existing() == null) {
            var subject = new Subject();
            subject.setName(entry.name());
            subject.setDescription(entry.description());
            subject.setAliases(new ArrayList<>(entry.aliases()));
            subject.setDatasourceId(dataSourceId);
            subject.setCreatedBy(actor);
            subject.setUpdatedBy(actor);
            subjectId = subjectService.createSubject(subject).getId();
            indexed.createdSubjects.add(subjectId);
        } else {
            subjectId = step.existing().getId();
            if (step.writeOwn()) {
                indexed.updatedSubjects.add(subjectId);
                var patch = new Subject();
                patch.setDescription(orEmpty(entry.description()));
                patch.setAliases(new ArrayList<>(entry.aliases()));
                patch.setUpdatedBy(actor);
                subjectService.updateSubject(subjectId, patch);
            }
        }
        Function<TableRef, String> tableId = ref -> tablesByKey.get(tableMatchKey(ref)).getId();
        for (TableRef member : step.addMembers()) {
            subjectService.addTableToSubject(subjectId, tableId.apply(member));
        }
        for (TermStep term : step.terms()) {
            writeTerm(term, subjectId, tableId, actor);
        }
        for (var relation : step.relations()) {
            writeRelation(relation, subjectId, tableId, actor);
        }
        for (var concept : step.concepts()) {
            writeConcept(concept, subjectId, tableId, actor);
        }
        Map<String, String> conceptIds = concepts.findBySubjectId(subjectId).stream()
            .collect(Collectors.toMap(ConceptPO::getCode, ConceptPO::getId));
        List<TableRelationPO> joins = tableRelations.findBySubjectId(subjectId);
        boolean caseInsensitive = type == DbType.MYSQL || type == DbType.MARIADB || type == DbType.DORIS;
        for (var relation : step.conceptRelations()) {
            if (relation.writes()) {
                writeConceptRelation(relation, subjectId, conceptIds,
                    joinId(joins, relation.entry().relation(), tableId, caseInsensitive), actor);
            }
        }
        for (var metric : step.metrics()) {
            writeMetric(metric, subjectId, conceptIds, actor);
        }
        Map<String, String> metricIds = metrics.findBySubjectId(subjectId).stream()
            .collect(Collectors.toMap(MetricPO::getCode, MetricPO::getId));
        for (var item : step.validationCases()) {
            writeValidationCase(item, subjectId, metricIds, actor);
        }
        return subjectId;
    }

    private void writeTerm(TermStep step, String subjectId, Function<TableRef, String> tableId, String actor) {
        TermEntry entry = step.entry();
        String termId;
        if (step.existing() == null) {
            var term = new Term();
            term.setSubjectId(subjectId);
            term.setName(entry.name());
            term.setDescription(entry.description());
            term.setAliases(new ArrayList<>(entry.aliases()));
            term.setCreatedBy(actor);
            term.setUpdatedBy(actor);
            termId = termService.createTerm(term).getId();
        } else {
            termId = step.existing().getId();
            if (step.writeOwn()) {
                var patch = new Term();
                patch.setDescription(orEmpty(entry.description()));
                patch.setAliases(new ArrayList<>(entry.aliases()));
                patch.setUpdatedBy(actor);
                termService.updateTerm(termId, patch);
            }
        }
        for (TermLink link : step.addLinks()) {
            termService.linkEntity(termId, link.entityType(), tableId.apply(link.tableRef()), link.fieldName());
        }
    }

    private void writeRelation(Step<RelationEntry, TableRelationPO> step, String subjectId,
                               Function<TableRef, String> tableId, String actor) {
        if (!step.writes()) {
            return;
        }
        RelationEntry entry = step.entry();
        var relation = new TableRelation();
        relation.setCardinality(entry.cardinality());
        relation.setUpdatedBy(actor);
        if (step.existing() == null) {
            relation.setFactTableId(tableId.apply(entry.fact().tableRef()));
            relation.setFactColumn(entry.fact().column());
            relation.setDimensionTableId(tableId.apply(entry.dimension().tableRef()));
            relation.setDimensionColumn(entry.dimension().column());
            relation.setOwner(entry.owner());
            relation.setDescription(entry.description());
            relation.setCreatedBy(actor);
            relationService.createRelation(subjectId, relation);
        } else {
            relation.setOwner(orEmpty(entry.owner()));
            relation.setDescription(orEmpty(entry.description()));
            relationService.updateRelation(step.existing().getId(), relation);
        }
    }

    private void writeConcept(Step<ConceptEntry, ConceptPO> step, String subjectId, Function<TableRef, String> tableId,
                              String actor) {
        if (!step.writes()) {
            return;
        }
        ConceptEntry entry = step.entry();
        var concept = new Concept(null, null, entry.code(), entry.name(), entry.definition(), entry.synonyms(),
            tableId.apply(entry.table()), entry.primaryKeyColumn(), entry.displayColumn(), actor, actor);
        if (step.existing() == null) {
            ontologyService.createConcept(subjectId, concept);
        } else {
            ontologyService.updateConcept(subjectId, step.existing().getId(), concept);
        }
    }

    private static String joinId(List<TableRelationPO> joins, JoinRef join, Function<TableRef, String> tableId,
                                 boolean caseInsensitive) {
        String factId = tableId.apply(join.fact().tableRef());
        String dimensionId = tableId.apply(join.dimension().tableRef());
        return joins.stream()
            .filter(relation -> relation.getFactTableId().equals(factId)
                && relation.getDimensionTableId().equals(dimensionId)
                && sameColumn(relation.getFactColumn(), join.fact().column(), caseInsensitive)
                && sameColumn(relation.getDimensionColumn(), join.dimension().column(), caseInsensitive))
            .map(TableRelationPO::getId)
            .findFirst().orElseThrow();
    }

    private static boolean sameColumn(String stored, String imported, boolean caseInsensitive) {
        return caseInsensitive ? stored.equalsIgnoreCase(imported) : stored.equals(imported);
    }

    private void writeConceptRelation(Step<ConceptRelationEntry, ConceptRelationPO> step, String subjectId,
                                      Map<String, String> conceptIds, String joinId, String actor) {
        ConceptRelationEntry entry = step.entry();
        var relation = new ConceptRelation(null, null, conceptIds.get(entry.from()), conceptIds.get(entry.to()),
            entry.name(), entry.cardinality(), entry.definition(), joinId, actor, actor);
        if (step.existing() == null) {
            ontologyService.createRelation(subjectId, relation);
        } else {
            ontologyService.updateRelation(subjectId, step.existing().getId(), relation);
        }
    }

    private void writeMetric(Step<MetricEntry, MetricPO> step, String subjectId, Map<String, String> conceptIds,
                             String actor) {
        if (!step.writes()) {
            return;
        }
        MetricEntry entry = step.entry();
        var metric = new Metric();
        boolean create = step.existing() == null;
        metric.setCode(entry.code());
        metric.setName(create ? entry.name() : orEmpty(entry.name()));
        metric.setDescription(create ? entry.description() : orEmpty(entry.description()));
        metric.setAliases(new ArrayList<>(entry.aliases()));
        metric.setOwner(create ? entry.owner() : orEmpty(entry.owner()));
        metric.setGrain(create ? entry.grain() : orEmpty(entry.grain()));
        metric.setTimeField(create ? entry.timeField() : orEmpty(entry.timeField()));
        metric.setTimeZone(create ? entry.timeZone() : orEmpty(entry.timeZone()));
        metric.setAllowedDimensions(new ArrayList<>(entry.allowedDimensions()));
        metric.setDimensionMappings(new ArrayList<>(entry.dimensionMappings()));
        metric.setMeasureExpression(create ? entry.measureExpression() : orEmpty(entry.measureExpression()));
        metric.setNumeratorExpression(create ? entry.numeratorExpression() : orEmpty(entry.numeratorExpression()));
        metric.setDenominatorExpression(create ? entry.denominatorExpression()
            : orEmpty(entry.denominatorExpression()));
        metric.setFirstPassDedup(entry.firstPassDedup() != null || create ? entry.firstPassDedup()
            : new FirstPassDedup(null, null, null));
        String conceptId = entry.concept() == null ? null : conceptIds.get(entry.concept());
        metric.setConceptId(create ? conceptId : orEmpty(conceptId));
        metric.setPermissionDimension(create ? entry.permissionDimension() : orEmpty(entry.permissionDimension()));
        metric.setFactSchema(create ? entry.factSchema() : orEmpty(entry.factSchema()));
        metric.setFactTableName(create ? entry.factTableName() : orEmpty(entry.factTableName()));
        metric.setSqlTemplate(create ? entry.sqlTemplate() : orEmpty(entry.sqlTemplate()));
        metric.setParameters(new ArrayList<>(entry.parameters()));
        metric.setTimeout(entry.timeout() == null && create ? Integer.valueOf(30) : entry.timeout());
        metric.setMaxRows(entry.maxRows() == null && create ? Integer.valueOf(1000) : entry.maxRows());
        metric.setUpdatedBy(actor);
        if (create) {
            metric.setCreatedBy(actor);
            metricService.createMetric(subjectId, metric);
        } else {
            metricService.updateMetric(step.existing().getId(), metric);
        }
    }

    private void writeValidationCase(Step<ValidationCaseEntry, ValidationCasePO> step, String subjectId,
                                     Map<String, String> metricIds, String actor) {
        if (!step.writes()) {
            return;
        }
        ValidationCaseEntry entry = step.entry();
        boolean create = step.existing() == null;
        var item = new ValidationCase();
        item.setName(entry.name());
        item.setDescription(create ? entry.description() : orEmpty(entry.description()));
        item.setMetricId(metricIds.get(entry.metric()));
        item.setBaselineMetricId(entry.baselineMetric() == null ? null : metricIds.get(entry.baselineMetric()));
        item.setQuestion(entry.question());
        item.setArguments(new HashMap<>(entry.arguments()));
        item.setDimensions(new ArrayList<>(entry.dimensions()));
        item.setAssertionType(entry.assertionType());
        item.setExpectedValue(entry.expectedValue());
        item.setAbsoluteTolerance(create ? entry.absoluteTolerance() : orEmpty(entry.absoluteTolerance()));
        item.setRelativeTolerance(create ? entry.relativeTolerance() : orEmpty(entry.relativeTolerance()));
        item.setOwner(create ? entry.owner() : orEmpty(entry.owner()));
        item.setEnabled(entry.enabled());
        item.setUpdatedBy(actor);
        if (create) {
            item.setCreatedBy(actor);
            caseService.createCase(subjectId, item);
        } else {
            caseService.updateCase(step.existing().getId(), item);
        }
    }

    // ── MCP services ──

    private AppliedService writeService(ServiceStep step, String dataSourceId, Map<String, String> subjectIds,
                                        String actor) {
        McpServiceEntry entry = step.entry();
        McpServicePO existing = step.existing();
        String serviceId;
        if (existing == null) {
            var service = new McpService();
            service.setCode(entry.code());
            service.setName(entry.name());
            service.setDescription(entry.description());
            service.setCreatedBy(actor);
            service.setUpdatedBy(actor);
            serviceId = serviceService.createMcpService(service, scopes(entry.scopes(), dataSourceId, subjectIds));
            if (entry.callTimeoutSeconds() != null) {
                accessService.updatePolicy(serviceId, List.of(), entry.callTimeoutSeconds());
            }
        } else {
            serviceId = existing.getId();
            if (step.action() == SemanticPackagePlanner.Action.UNCHANGED) {
                return applied(serviceId);
            }
            if (entry.name() != null && !entry.name().equals(existing.getName())
                || !Objects.equals(SemanticPackagePlanner.text(existing.getDescription()), entry.description())) {
                var patch = new McpService();
                patch.setName(entry.name());
                patch.setDescription(orEmpty(entry.description()));
                patch.setUpdatedBy(actor);
                serviceService.updateMcpService(serviceId, patch);
            }
            if (!step.addScopes().isEmpty()) {
                List<McpServiceDataScope> scopes = new ArrayList<>(scopeDAO.findAllByServiceId(serviceId).stream()
                    .map(McpServiceDataScopeMapper::toModel).toList());
                scopes.addAll(scopes(step.addScopes(), dataSourceId, subjectIds));
                scopes.forEach(scope -> scope.setServiceId(serviceId));
                scopeService.saveDataScope(serviceId, scopes);
            }
        }
        writePrebuiltTools(serviceId, entry.prebuiltTools());
        for (Step<CustomToolEntry, McpCustomToolPO> tool : step.customTools()) {
            if (tool.writes()) {
                writeCustomTool(tool, serviceId, dataSourceId, actor);
            }
        }
        for (Step<PromptEntry, McpPromptPO> prompt : step.prompts()) {
            if (prompt.writes()) {
                writePrompt(prompt, serviceId, actor);
            }
        }
        return applied(serviceId);
    }

    private AppliedService applied(String serviceId) {
        McpServicePO service = serviceDAO.findById(serviceId).orElseThrow();
        return new AppliedService(service.getId(), service.getCode(), service.getName(), service.getStatus());
    }

    private static List<McpServiceDataScope> scopes(List<ScopeEntry> entries, String dataSourceId,
                                                    Map<String, String> subjectIds) {
        return entries.stream().map(entry -> {
            var scope = new McpServiceDataScope();
            scope.setScopeType(entry.type());
            scope.setReferenceId(entry.type() == McpDataScopeType.DATA_SOURCE ? dataSourceId
                : subjectIds.get(entry.subject()));
            scope.setAccessMode(entry.accessMode());
            scope.setAllowedSchemas(new ArrayList<>(entry.allowedSchemas()));
            return scope;
        }).toList();
    }

    private void writePrebuiltTools(String serviceId, List<PrebuiltToolEntry> tools) {
        Map<McpToolType, McpPrebuiltToolConfigPO> stored = prebuiltDAO.findAllByServiceId(serviceId).stream()
            .collect(Collectors.toMap(McpPrebuiltToolConfigPO::getToolType, Function.identity()));
        for (PrebuiltToolEntry tool : tools) {
            if (!SemanticPackageProjection.prebuiltTool(tool.toolType(), stored.get(tool.toolType()))
                .equals(SemanticPackagePlanner.normalized(tool))) {
                toolService.updatePrebuiltTool(serviceId, tool.toolType(),
                    SemanticPackageProjection.prebuiltConfig(tool.toolType(), tool.config()), tool.enabled());
            }
        }
    }

    private void writeCustomTool(Step<CustomToolEntry, McpCustomToolPO> step, String serviceId, String dataSourceId,
                                 String actor) {
        CustomToolEntry entry = step.entry();
        var tool = new McpCustomTool();
        tool.setServiceId(serviceId);
        tool.setName(entry.name());
        tool.setTitle(entry.title() == null && step.existing() != null ? "" : entry.title());
        tool.setDescription(entry.description());
        tool.setToolType(entry.toolType());
        tool.setEnabled(entry.enabled());
        tool.setConfig(SemanticPackageProjection.paramSqlConfig(entry.config(), dataSourceId));
        tool.setUpdatedBy(actor);
        if (step.existing() == null) {
            tool.setCreatedBy(actor);
            toolService.createCustomTool(serviceId, tool);
        } else {
            tool.setId(step.existing().getId());
            toolService.updateCustomTool(tool, entry.enabled());
        }
    }

    private void writePrompt(Step<PromptEntry, McpPromptPO> step, String serviceId, String actor) {
        PromptEntry entry = step.entry();
        var prompt = new McpPrompt();
        prompt.setServiceId(serviceId);
        prompt.setName(entry.name());
        prompt.setDescription(entry.description() == null && step.existing() != null ? "" : entry.description());
        prompt.setEnabled(entry.enabled());
        prompt.setContent(entry.content());
        prompt.setParameters(new ArrayList<>(entry.parameters()));
        prompt.setUpdatedBy(actor);
        if (step.existing() == null) {
            prompt.setCreatedBy(actor);
            promptService.createPrompt(serviceId, prompt);
        } else {
            prompt.setId(step.existing().getId());
            promptService.updatePrompt(prompt, entry.enabled());
        }
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
