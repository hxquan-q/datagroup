package com.dati.semantic.domain.service;

import com.dati.base.PlatformVersion;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.BasePO;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.repository.dao.McpCustomToolDAO;
import com.dati.mcp.repository.dao.McpPrebuiltToolConfigDAO;
import com.dati.mcp.repository.dao.McpPromptDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceDataScopeDAO;
import com.dati.mcp.repository.po.McpCustomToolPO;
import com.dati.mcp.repository.po.McpPrebuiltToolConfigPO;
import com.dati.mcp.repository.po.McpPromptPO;
import com.dati.mcp.repository.po.McpServiceDataScopePO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.semantic.domain.model.SemanticPackage;
import com.dati.semantic.domain.model.SemanticPackage.ColumnEntry;
import com.dati.semantic.domain.model.SemanticPackage.ConceptEntry;
import com.dati.semantic.domain.model.SemanticPackage.ConceptRelationEntry;
import com.dati.semantic.domain.model.SemanticPackage.CustomToolEntry;
import com.dati.semantic.domain.model.SemanticPackage.DataSourceEntry;
import com.dati.semantic.domain.model.SemanticPackage.McpServiceEntry;
import com.dati.semantic.domain.model.SemanticPackage.MetricEntry;
import com.dati.semantic.domain.model.SemanticPackage.PrebuiltToolEntry;
import com.dati.semantic.domain.model.SemanticPackage.PromptEntry;
import com.dati.semantic.domain.model.SemanticPackage.RelationEntry;
import com.dati.semantic.domain.model.SemanticPackage.ScopeEntry;
import com.dati.semantic.domain.model.SemanticPackage.SubjectEntry;
import com.dati.semantic.domain.model.SemanticPackage.TableEntry;
import com.dati.semantic.domain.model.SemanticPackage.TableRef;
import com.dati.semantic.domain.model.SemanticPackage.TermEntry;
import com.dati.semantic.domain.model.SemanticPackage.TermLink;
import com.dati.semantic.domain.model.SemanticPackage.ValidationCaseEntry;
import com.dati.semantic.domain.model.SemanticPackage.ValueEntry;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.dao.TermRelationDAO;
import com.dati.semantic.repository.dao.ValidationCaseDAO;
import com.dati.semantic.repository.po.ConceptPO;
import com.dati.semantic.repository.po.ConceptRelationPO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TableRelationPO;
import com.dati.semantic.repository.po.TermPO;
import com.dati.semantic.repository.po.TermRelationPO;
import com.dati.semantic.repository.po.ValidationCasePO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Exports the semantic assets of one data source as a {@link SemanticPackage}. Connection details and secrets,
 * service keys, IP allowlists, users, grants, row policies, audit, history and last validation results stay out of
 * the package; column values are omitted for tables with an enabled row policy.
 */
@Service
@RequiredArgsConstructor
public class SemanticPackageExportService {

    private static final Comparator<String> TEXT = Comparator.nullsFirst(Comparator.naturalOrder());

    private final DataSourceDAO dataSources;
    private final TableInfoDAO tables;
    private final ColumnInfoDAO columns;
    private final ColumnValueDAO values;
    private final SubjectDAO subjects;
    private final SubjectTableDAO subjectTables;
    private final TermDAO terms;
    private final TermRelationDAO termRelations;
    private final TableRelationDAO tableRelations;
    private final ConceptDAO concepts;
    private final ConceptRelationDAO conceptRelations;
    private final MetricDAO metrics;
    private final ValidationCaseDAO validationCases;
    private final McpServiceDAO services;
    private final McpServiceDataScopeDAO scopes;
    private final McpPrebuiltToolConfigDAO prebuiltTools;
    private final McpCustomToolDAO customTools;
    private final McpPromptDAO prompts;
    private final PermissionService permissions;
    private final RowPolicyService rowPolicies;
    private final AdminAuditService adminAuditService;
    private final PlatformTransactionManager transactionManager;

    /**
     * Requires EDIT on the data source. Subjects and MCP services the caller cannot view are left out, and so is
     * any service with a scope outside the exported data source and subjects. The package is read inside a
     * read-only transaction that ends before the audit entry opens its own transaction.
     */
    public SemanticPackage export(String dataSourceId) {
        var readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        Exported exported = readOnly.execute(status -> exportInTransaction(dataSourceId));
        adminAuditService.recordInNewTransaction(AuditTargetType.DATA_SOURCE, exported.dataSourceId(),
            exported.dataSourceName(), AuditAction.EXPORT, null,
            Map.of("format", exported.semanticPackage().format()));
        return exported.semanticPackage();
    }

    private record Exported(SemanticPackage semanticPackage, String dataSourceId, String dataSourceName) {
    }

    private Exported exportInTransaction(String dataSourceId) {
        DataSourcePO source = dataSources.findById(dataSourceId)
            .orElseThrow(() -> new DatiException(ErrorCode.DS_NOT_FOUND, dataSourceId));
        permissions.requireDataSource(source, Permission.EDIT);

        List<TableInfoPO> tableList = tables.findByDataSourceId(dataSourceId);
        Map<String, TableInfoPO> tablesById = tableList.stream()
            .collect(Collectors.toMap(BasePO::getId, Function.identity()));
        List<SubjectPO> subjectList = subjects.findByDatasourceId(dataSourceId).stream()
            .filter(subject -> permissions.canSubject(subject.getId(), Permission.VIEW))
            .sorted(Comparator.comparing(SubjectPO::getName, TEXT).thenComparing(BasePO::getId))
            .toList();
        Map<String, String> subjectNames = subjectList.stream()
            .collect(Collectors.toMap(BasePO::getId, SubjectPO::getName));

        SemanticPackage semanticPackage = new SemanticPackage(SemanticPackage.FORMAT, SemanticPackage.VERSION,
            Instant.now(), PlatformVersion.CURRENT,
            new DataSourceEntry(source.getName(), source.getDescription(), source.getType()),
            exportTables(dataSourceId, tableList),
            subjectList.stream().map(subject -> exportSubject(subject, tablesById)).toList(),
            exportServices(dataSourceId, subjectNames));
        return new Exported(semanticPackage, source.getId(), source.getName());
    }

    private List<TableEntry> exportTables(String dataSourceId, List<TableInfoPO> tableList) {
        Map<String, List<ColumnInfoPO>> columnsByTable = tableList.isEmpty() ? Map.of()
            : columns.findByTableIdIn(tableList.stream().map(BasePO::getId).toList()).stream()
                .collect(Collectors.groupingBy(ColumnInfoPO::getTableId));
        Map<String, List<ColumnValuePO>> valuesByColumn = values.findByDataSourceId(dataSourceId).stream()
            .collect(Collectors.groupingBy(ColumnValuePO::getColumnId));
        Set<String> protectedTableIds = rowPolicies.tableIdsWithEnabledPolicy(dataSourceId, tableList);
        return tableList.stream()
            .sorted(Comparator.comparing(TableInfoPO::getSchema, TEXT).thenComparing(TableInfoPO::getName, TEXT))
            .map(table -> exportTable(table, columnsByTable, valuesByColumn,
                protectedTableIds.contains(table.getId())))
            .toList();
    }

    private TableEntry exportTable(TableInfoPO table,
                                   Map<String, List<ColumnInfoPO>> columnsByTable,
                                   Map<String, List<ColumnValuePO>> valuesByColumn,
                                   boolean policyProtected) {
        return SemanticPackageProjection.table(table,
            columnsByTable.getOrDefault(table.getId(), List.of()).stream()
                .sorted(Comparator.comparing(ColumnInfoPO::getName, TEXT))
                .map(column -> SemanticPackageProjection.column(column, policyProtected
                    ? List.of()
                    : valuesByColumn.getOrDefault(column.getId(), List.of()).stream()
                        .map(SemanticPackageProjection::value)
                        .sorted(Comparator.comparing(ValueEntry::value, TEXT))
                        .toList()))
                .toList());
    }

    private SubjectEntry exportSubject(SubjectPO subject, Map<String, TableInfoPO> tablesById) {
        String subjectId = subject.getId();
        List<TableRef> members = subjectTables.findBySubjectId(subjectId).stream()
            .map(SubjectTablePO::getTableId).map(tablesById::get).filter(Objects::nonNull)
            .map(SemanticPackageProjection::tableRef)
            .sorted(Comparator.comparing(TableRef::schema, TEXT).thenComparing(TableRef::name, TEXT))
            .toList();

        List<TermPO> termList = terms.findBySubjectId(subjectId);
        Map<String, List<TermRelationPO>> linksByTerm = termList.isEmpty() ? Map.of()
            : termRelations.findByTermIdIn(termList.stream().map(BasePO::getId).toList()).stream()
                .collect(Collectors.groupingBy(TermRelationPO::getTermId));
        List<TermEntry> termEntries = termList.stream()
            .sorted(Comparator.comparing(TermPO::getName, TEXT).thenComparing(BasePO::getId))
            .map(term -> SemanticPackageProjection.term(term, linksByTerm.getOrDefault(term.getId(), List.of())
                .stream()
                .filter(link -> tablesById.containsKey(link.getTableId()))
                .map(link -> SemanticPackageProjection.link(link, tablesById.get(link.getTableId())))
                .sorted(Comparator.comparing(TermLink::schema, TEXT).thenComparing(TermLink::table, TEXT)
                    .thenComparing(TermLink::fieldName, TEXT))
                .toList()))
            .toList();

        Map<String, TableRelationPO> relationsById = tableRelations.findBySubjectId(subjectId).stream()
            .filter(relation -> tablesById.containsKey(relation.getFactTableId())
                && tablesById.containsKey(relation.getDimensionTableId()))
            .collect(Collectors.toMap(BasePO::getId, Function.identity()));
        List<RelationEntry> relationEntries = relationsById.values().stream()
            .map(relation -> SemanticPackageProjection.relation(relation, tablesById.get(relation.getFactTableId()),
                tablesById.get(relation.getDimensionTableId())))
            .sorted(Comparator.comparing((RelationEntry relation) -> SemanticPackageProjection.columnKey(relation.fact()))
                .thenComparing(relation -> SemanticPackageProjection.columnKey(relation.dimension())))
            .toList();

        List<ConceptPO> conceptList = concepts.findBySubjectId(subjectId).stream()
            .filter(concept -> tablesById.containsKey(concept.getSubjectTable().getTableId()))
            .toList();
        Map<String, String> conceptCodes = conceptList.stream()
            .collect(Collectors.toMap(BasePO::getId, ConceptPO::getCode));
        List<ConceptEntry> conceptEntries = conceptList.stream()
            .map(concept -> SemanticPackageProjection.concept(concept,
                tablesById.get(concept.getSubjectTable().getTableId())))
            .sorted(Comparator.comparing(ConceptEntry::code, TEXT))
            .toList();
        List<ConceptRelationEntry> conceptRelationEntries = conceptRelations.findBySubjectId(subjectId).stream()
            .filter(relation -> conceptCodes.containsKey(relation.getFromConceptId())
                && conceptCodes.containsKey(relation.getToConceptId())
                && relationsById.containsKey(relation.getTableRelationId()))
            .map(relation -> conceptRelation(relation, conceptCodes, relationsById, tablesById))
            .sorted(Comparator.comparing(ConceptRelationEntry::from, TEXT).thenComparing(ConceptRelationEntry::to, TEXT)
                .thenComparing(ConceptRelationEntry::name, TEXT))
            .toList();

        List<MetricPO> metricList = metrics.findBySubjectId(subjectId);
        Map<String, String> metricCodes = metricList.stream()
            .collect(Collectors.toMap(BasePO::getId, MetricPO::getCode));
        List<MetricEntry> metricEntries = metricList.stream()
            .map(metric -> SemanticPackageProjection.metric(metric,
                metric.getConceptId() == null ? null : conceptCodes.get(metric.getConceptId())))
            .sorted(Comparator.comparing(MetricEntry::code, TEXT))
            .toList();
        List<ValidationCaseEntry> caseEntries = validationCases.findBySubjectId(subjectId).stream()
            .filter(item -> metricCodes.containsKey(item.getMetricId()))
            .sorted(Comparator.comparing(ValidationCasePO::getName, TEXT).thenComparing(BasePO::getId))
            .map(item -> SemanticPackageProjection.validationCase(item, metricCodes.get(item.getMetricId()),
                item.getBaselineMetricId() == null ? null : metricCodes.get(item.getBaselineMetricId())))
            .toList();

        SubjectEntry own = SemanticPackageProjection.subject(subject);
        return new SubjectEntry(own.name(), own.description(), own.aliases(), members, termEntries, relationEntries,
            conceptEntries, conceptRelationEntries, metricEntries, caseEntries);
    }

    private static ConceptRelationEntry conceptRelation(ConceptRelationPO relation, Map<String, String> conceptCodes,
                                                        Map<String, TableRelationPO> relationsById,
                                                        Map<String, TableInfoPO> tablesById) {
        TableRelationPO carrier = relationsById.get(relation.getTableRelationId());
        RelationEntry join = SemanticPackageProjection.relation(carrier, tablesById.get(carrier.getFactTableId()),
            tablesById.get(carrier.getDimensionTableId()));
        return SemanticPackageProjection.conceptRelation(relation, conceptCodes.get(relation.getFromConceptId()),
            conceptCodes.get(relation.getToConceptId()), join.join());
    }

    private List<McpServiceEntry> exportServices(String dataSourceId, Map<String, String> subjectNames) {
        Set<String> references = new HashSet<>(subjectNames.keySet());
        references.add(dataSourceId);
        Set<String> candidates = scopes.findAllByReferenceIdIn(references).stream()
            .map(McpServiceDataScopePO::getServiceId).collect(Collectors.toSet());
        if (candidates.isEmpty()) {
            return List.of();
        }
        Map<String, List<McpServiceDataScopePO>> scopesByService = scopes.findAllByServiceIdIn(candidates).stream()
            .collect(Collectors.groupingBy(McpServiceDataScopePO::getServiceId));
        return services.findAllById(candidates).stream()
            .filter(service -> scopesByService.get(service.getId()).stream()
                .allMatch(scope -> scope.getScopeType() == McpDataScopeType.DATA_SOURCE
                    ? dataSourceId.equals(scope.getReferenceId())
                    : subjectNames.containsKey(scope.getReferenceId())))
            .filter(service -> permissions.canMcpService(service.getId(), Permission.VIEW))
            .sorted(Comparator.comparing(McpServicePO::getCode))
            .map(service -> exportService(service, scopesByService.get(service.getId()), subjectNames))
            .toList();
    }

    private McpServiceEntry exportService(McpServicePO service, List<McpServiceDataScopePO> serviceScopes,
                                          Map<String, String> subjectNames) {
        List<ScopeEntry> scopeEntries = serviceScopes.stream()
            .map(scope -> SemanticPackageProjection.scope(scope, scope.getScopeType() == McpDataScopeType.SUBJECT
                ? subjectNames.get(scope.getReferenceId()) : null))
            .sorted(Comparator.comparing(ScopeEntry::type).thenComparing(ScopeEntry::subject, TEXT))
            .toList();
        Map<McpToolType, McpPrebuiltToolConfigPO> stored = prebuiltTools.findAllByServiceId(service.getId()).stream()
            .collect(Collectors.toMap(McpPrebuiltToolConfigPO::getToolType, Function.identity()));
        List<PrebuiltToolEntry> prebuilt = Arrays.stream(McpToolType.values())
            .filter(McpToolType::isPrebuilt)
            .map(type -> SemanticPackageProjection.prebuiltTool(type, stored.get(type)))
            .toList();
        List<CustomToolEntry> tools = customTools.findAllByServiceIdOrderByCreatedAtDesc(service.getId()).stream()
            .sorted(Comparator.comparing(McpCustomToolPO::getName))
            .map(SemanticPackageProjection::customTool)
            .toList();
        List<PromptEntry> promptEntries = prompts.findAllByServiceIdOrderByCreatedAtDesc(service.getId()).stream()
            .sorted(Comparator.comparing(McpPromptPO::getName))
            .map(SemanticPackageProjection::prompt)
            .toList();
        return new McpServiceEntry(service.getCode(), service.getName(), service.getDescription(),
            service.getCallTimeoutSeconds(), scopeEntries, prebuilt, tools, promptEntries);
    }
}
