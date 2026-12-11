package com.dati.semantic.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.pojo.BasePO;
import com.dati.datasource.domain.service.JdbcMetaService.TableName;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.DbType;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.repository.dao.McpCustomToolDAO;
import com.dati.mcp.repository.dao.McpPrebuiltToolConfigDAO;
import com.dati.mcp.repository.dao.McpPromptDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceDataScopeDAO;
import com.dati.mcp.repository.mapper.McpCustomToolMapper;
import com.dati.mcp.repository.po.McpCustomToolPO;
import com.dati.mcp.repository.po.McpPrebuiltToolConfigPO;
import com.dati.mcp.repository.po.McpPromptPO;
import com.dati.mcp.repository.po.McpServiceDataScopePO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.TermRelationType;
import com.dati.semantic.domain.model.SemanticPackage;
import com.dati.semantic.domain.model.SemanticPackage.ColumnEntry;
import com.dati.semantic.domain.model.SemanticPackage.ColumnRef;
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
import com.dati.semantic.domain.model.SemanticPackage.SubjectEntry;
import com.dati.semantic.domain.model.SemanticPackage.TableEntry;
import com.dati.semantic.domain.model.SemanticPackage.TableRef;
import com.dati.semantic.domain.model.SemanticPackage.TermEntry;
import com.dati.semantic.domain.model.SemanticPackage.TermLink;
import com.dati.semantic.domain.model.SemanticPackage.ValidationCaseEntry;
import com.dati.semantic.domain.model.SemanticPackage.ValueEntry;
import com.dati.semantic.domain.model.SemanticPackageImport.Category;
import com.dati.semantic.domain.model.SemanticPackageImport.SkipReason;
import com.dati.semantic.domain.model.SemanticPackageImport.WarningCode;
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
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.dati.semantic.domain.service.SemanticPackageProjection.columnKey;
import static com.dati.semantic.domain.service.SemanticPackageProjection.tableKey;
import static com.dati.semantic.domain.service.SemanticPackageProjection.tableMatchKey;
import static com.dati.semantic.domain.service.SemanticPackageProjection.unchanged;

/**
 * Decides, without writing anything, what importing a package into a target does to each object: create it,
 * update it, leave it unchanged, or skip it with a reason. Objects are matched by natural key; nothing in the
 * target is ever deleted. Objects inside a skipped table, column, subject or service are implied by their
 * container and get no entry of their own; objects referencing something skipped get a DEPENDS_ON_SKIPPED entry.
 */
@Component
@RequiredArgsConstructor
class SemanticPackagePlanner {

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

    enum Action { CREATE, UPDATE, UNCHANGED, SKIP }

    /** Outcome of one object, or of one link or table membership that is skipped on its own. */
    record Decision(Category category, String key, Action action, SkipReason reason, List<String> args) {
    }

    record Warning(WarningCode code, List<String> args) {
    }

    /**
     * Target of a plan: {@code dataSourceId} is null for a new data source, {@code name} is the name of the data
     * source, and {@code catalog} lists target columns.
     */
    record Target(String dataSourceId, String name, DbType type, Map<TableName, List<String>> catalog) {
    }

    /** One planned object that is created, updated or left unchanged; {@code existing} is null when created. */
    record Step<E, P>(E entry, P existing, Action action) {
        boolean writes() {
            return action == Action.CREATE || action == Action.UPDATE;
        }
    }

    record TableStep(TableEntry entry, TableInfoPO existing, Action action, List<ColumnStep> columns) {
    }

    record ColumnStep(ColumnEntry entry, ColumnInfoPO existing, Action action,
                      List<Step<ValueEntry, ColumnValuePO>> values) {
    }

    record SubjectStep(SubjectEntry entry, SubjectPO existing, boolean writeOwn, List<TableRef> addMembers,
                       List<TermStep> terms, List<Step<RelationEntry, TableRelationPO>> relations,
                       List<Step<ConceptEntry, ConceptPO>> concepts,
                       List<Step<ConceptRelationEntry, ConceptRelationPO>> conceptRelations,
                       List<Step<MetricEntry, MetricPO>> metrics,
                       List<Step<ValidationCaseEntry, ValidationCasePO>> validationCases) {
    }

    record TermStep(TermEntry entry, TermPO existing, boolean writeOwn, List<TermLink> addLinks) {
    }

    record ServiceStep(McpServiceEntry entry, McpServicePO existing, Action action, List<ScopeEntry> addScopes,
                       List<Step<CustomToolEntry, McpCustomToolPO>> customTools,
                       List<Step<PromptEntry, McpPromptPO>> prompts) {
    }

    record Plan(List<Decision> decisions, List<Warning> warnings, List<TableStep> tables,
                List<SubjectStep> subjects, List<ServiceStep> services) {
    }

    Plan plan(SemanticPackage semanticPackage, Target target) {
        return new Run(semanticPackage, target).plan();
    }

    /** Why an object cannot be imported, as the reason of its skip entry. */
    private record Blocker(SkipReason reason, List<String> args) {
        static Blocker of(SkipReason reason, String... args) {
            return new Blocker(reason, List.of(args));
        }
    }

    /**
     * What the target will hold for a table after the import: {@code existing} is null for a table the import
     * creates, {@code columns} are the usable column names, and {@code blocker} is set when the table is unusable.
     */
    private record TableState(TableRef ref, boolean inPackage, TableInfoPO existing, Set<String> columns,
                              Blocker blocker, Set<String> packageColumns) {
    }

    /** A subject of the package as the target will hold it; {@code members} are table match keys. */
    private record SubjectState(SubjectPO existing, boolean writable, Set<String> members) {
    }

    private final class Run {
        private final SemanticPackage pkg;
        private final Target target;
        private final User user = RequestContext.getUser();
        private final boolean caseInsensitiveColumns;
        private final List<Decision> decisions = new ArrayList<>();
        private final Map<String, List<TableInfoPO>> targetTables;
        private final Map<String, TableState> tableStates = new HashMap<>();
        private final Map<String, Set<String>> targetColumnNames = new HashMap<>();
        private final Map<String, List<SubjectPO>> targetSubjects;
        private final Map<String, SubjectState> subjectStates = new HashMap<>();
        /** Differences an existing service keeps because the import never changes them, in plan order. */
        private final List<Warning> serviceWarnings = new ArrayList<>();

        Run(SemanticPackage pkg, Target target) {
            this.pkg = pkg;
            this.target = target;
            this.caseInsensitiveColumns = target.type() == DbType.MYSQL || target.type() == DbType.MARIADB
                || target.type() == DbType.DORIS;
            this.targetTables = target.dataSourceId() == null ? Map.of()
                : tables.findByDataSourceId(target.dataSourceId()).stream()
                    .collect(Collectors.groupingBy(table -> tableMatchKey(table.getSchema(), table.getName())));
            this.targetSubjects = target.dataSourceId() == null ? Map.of()
                : subjects.findByDatasourceId(target.dataSourceId()).stream()
                    .collect(Collectors.groupingBy(SubjectPO::getName));
        }

        Plan plan() {
            List<TableStep> tableSteps = planTables();
            List<SubjectStep> subjectSteps = new ArrayList<>();
            Map<String, Long> subjectCounts = pkg.subjects().stream()
                .collect(Collectors.groupingBy(SubjectEntry::name, Collectors.counting()));
            for (SubjectEntry subject : pkg.subjects()) {
                planSubject(subject, subjectCounts.get(subject.name()) > 1).ifPresent(subjectSteps::add);
            }
            List<ServiceStep> serviceSteps = planServices();
            return new Plan(List.copyOf(decisions), warnings(serviceSteps), tableSteps, subjectSteps, serviceSteps);
        }

        // ── tables, columns, values ──

        private List<TableStep> planTables() {
            Map<String, Long> counts = pkg.tables().stream()
                .collect(Collectors.groupingBy(table -> tableMatchKey(table.schema(), table.name()),
                    Collectors.counting()));
            List<TableStep> steps = new ArrayList<>();
            for (TableEntry table : pkg.tables()) {
                String matchKey = tableMatchKey(table.schema(), table.name());
                String key = tableKey(table.schema(), table.name());
                Set<String> packageColumns = table.columns().stream().map(ColumnEntry::name).collect(Collectors.toSet());
                List<TableInfoPO> matches = targetTables.getOrDefault(matchKey, List.of());
                List<String> dbColumns = target.catalog().getOrDefault(new TableName(table.schema(), table.name()),
                    List.of());
                Blocker blocker = null;
                if (counts.get(matchKey) > 1 || matches.size() > 1) {
                    blocker = Blocker.of(SkipReason.AMBIGUOUS_MATCH, key);
                } else if (dbColumns.isEmpty()) {
                    blocker = Blocker.of(SkipReason.TABLE_MISSING_IN_TARGET, key);
                }
                if (blocker != null) {
                    skip(Category.TABLES, key, blocker);
                    tableStates.put(matchKey, new TableState(table.ref(), true, null, Set.of(),
                        Blocker.of(SkipReason.DEPENDS_ON_SKIPPED, key), packageColumns));
                    continue;
                }
                TableInfoPO existing = matches.isEmpty() ? null : matches.getFirst();
                Set<String> available = new HashSet<>(dbColumns);
                Map<String, ColumnInfoPO> existingColumns = Map.of();
                if (existing != null) {
                    existingColumns = columns.findByTableId(existing.getId()).stream()
                        .collect(Collectors.toMap(ColumnInfoPO::getName, Function.identity(), (a, b) -> a));
                    available.retainAll(existingColumns.keySet());
                }
                Action action = existing == null ? Action.CREATE
                    : unchanged(SemanticPackageProjection.table(existing, List.of()), table)
                        ? Action.UNCHANGED : Action.UPDATE;
                record(Category.TABLES, key, action);
                List<ColumnStep> columnSteps = new ArrayList<>();
                for (ColumnEntry column : table.columns()) {
                    String columnKey = key + "." + column.name();
                    if (!available.contains(column.name())) {
                        skip(Category.COLUMNS, columnKey,
                            Blocker.of(SkipReason.COLUMN_MISSING_IN_TARGET, column.name(), key));
                        continue;
                    }
                    columnSteps.add(planColumn(column, columnKey, existingColumns.get(column.name())));
                }
                tableStates.put(matchKey, new TableState(table.ref(), true, existing, available, null, packageColumns));
                steps.add(new TableStep(table, existing, action, columnSteps));
            }
            return steps;
        }

        private ColumnStep planColumn(ColumnEntry column, String columnKey, ColumnInfoPO existing) {
            Action action = existing == null ? Action.CREATE
                : unchanged(SemanticPackageProjection.column(existing, List.of()), column)
                    ? Action.UNCHANGED : Action.UPDATE;
            record(Category.COLUMNS, columnKey, action);
            Map<String, List<ColumnValuePO>> stored = existing == null ? Map.of()
                : values.findByColumnId(existing.getId()).stream().collect(Collectors.groupingBy(ColumnValuePO::getValue));
            Map<String, Long> counts = column.values().stream()
                .collect(Collectors.groupingBy(ValueEntry::value, Collectors.counting()));
            List<Step<ValueEntry, ColumnValuePO>> steps = new ArrayList<>();
            for (ValueEntry value : column.values()) {
                String key = columnKey + " = " + value.value();
                List<ColumnValuePO> matches = stored.getOrDefault(value.value(), List.of());
                if (counts.get(value.value()) > 1 || matches.size() > 1) {
                    skip(Category.COLUMN_VALUES, key, Blocker.of(SkipReason.AMBIGUOUS_MATCH, key));
                    continue;
                }
                ColumnValuePO match = matches.isEmpty() ? null : matches.getFirst();
                Action valueAction = match == null ? Action.CREATE
                    : SemanticPackageProjection.value(match).equals(value) ? Action.UNCHANGED : Action.UPDATE;
                record(Category.COLUMN_VALUES, key, valueAction);
                steps.add(new Step<>(value, match, valueAction));
            }
            return new ColumnStep(column, existing, action, steps);
        }

        /** The target table a reference resolves to, whether the package carries it or the target already has it. */
        private TableState table(TableRef ref) {
            String matchKey = tableMatchKey(ref);
            TableState state = tableStates.get(matchKey);
            if (state != null) {
                return state;
            }
            String key = tableKey(ref);
            List<TableInfoPO> matches = targetTables.getOrDefault(matchKey, List.of());
            if (matches.size() != 1) {
                state = new TableState(ref, false, null, Set.of(), matches.isEmpty()
                    ? Blocker.of(SkipReason.TABLE_MISSING_IN_TARGET, key)
                    : Blocker.of(SkipReason.AMBIGUOUS_MATCH, key), Set.of());
            } else {
                TableInfoPO existing = matches.getFirst();
                state = new TableState(ref, false, existing, columnNames(existing), null, Set.of());
            }
            tableStates.put(matchKey, state);
            return state;
        }

        private Set<String> columnNames(TableInfoPO table) {
            return targetColumnNames.computeIfAbsent(table.getId(), id -> columns.findByTableId(id).stream()
                .map(ColumnInfoPO::getName).collect(Collectors.toSet()));
        }

        /** Blocker of a reference to a table of the subject: the table must be imported and belong to the subject. */
        private Blocker memberBlocker(SubjectState subject, String subjectName, TableRef ref) {
            TableState state = table(ref);
            if (state.blocker() != null) {
                return state.blocker();
            }
            return subject.members().contains(tableMatchKey(ref)) ? null
                : Blocker.of(SkipReason.DEPENDS_ON_SKIPPED, subjectName + " / table " + tableKey(ref));
        }

        private Blocker columnBlocker(SubjectState subject, String subjectName, ColumnRef ref) {
            Blocker tableBlocker = memberBlocker(subject, subjectName, ref.tableRef());
            if (tableBlocker != null) {
                return tableBlocker;
            }
            TableState state = table(ref.tableRef());
            if (state.columns().contains(ref.column())) {
                return null;
            }
            return state.packageColumns().contains(ref.column())
                ? Blocker.of(SkipReason.DEPENDS_ON_SKIPPED, columnKey(ref))
                : Blocker.of(SkipReason.COLUMN_MISSING_IN_TARGET, ref.column(), tableKey(ref.tableRef()));
        }

        private String tableId(TableRef ref) {
            TableInfoPO existing = table(ref).existing();
            return existing == null ? null : existing.getId();
        }

        // ── subjects and their objects ──

        private Optional<SubjectStep> planSubject(SubjectEntry entry, boolean duplicated) {
            String name = entry.name();
            List<SubjectPO> matches = targetSubjects.getOrDefault(name, List.of());
            if (duplicated || matches.size() > 1) {
                skip(Category.SUBJECTS, name, Blocker.of(SkipReason.AMBIGUOUS_MATCH, name));
                return Optional.empty();
            }
            SubjectPO existing = matches.isEmpty() ? null : matches.getFirst();
            boolean writable = existing == null || can(ResourceType.SUBJECT, existing.getId(), existing.getCreatedBy(),
                Permission.EDIT);
            Set<String> members = new HashSet<>();
            Set<String> existingMemberIds = existing == null ? Set.of()
                : subjectTables.findBySubjectId(existing.getId()).stream().map(SubjectTablePO::getTableId)
                    .collect(Collectors.toSet());
            List<TableRef> addMembers = new ArrayList<>();
            for (TableRef ref : entry.tables()) {
                TableState state = table(ref);
                if (state.blocker() != null) {
                    skip(Category.SUBJECTS, name + " / table " + tableKey(ref), state.blocker());
                } else if (state.existing() != null && existingMemberIds.contains(state.existing().getId())) {
                    members.add(tableMatchKey(ref));
                } else {
                    addMembers.add(ref);
                }
            }
            if (existing != null) {
                targetTables.values().stream().flatMap(List::stream)
                    .filter(table -> existingMemberIds.contains(table.getId()))
                    .forEach(table -> members.add(tableMatchKey(table.getSchema(), table.getName())));
            }
            boolean writeOwn = existing != null
                && !SemanticPackageProjection.subject(existing).equals(entry.ownFields());
            Action action = existing == null ? Action.CREATE
                : writeOwn || !addMembers.isEmpty() ? Action.UPDATE : Action.UNCHANGED;
            if (action != Action.UNCHANGED && !writable) {
                skip(Category.SUBJECTS, name, Blocker.of(SkipReason.NOT_PERMITTED, name));
                writeOwn = false;
                addMembers = List.of();
            } else {
                record(Category.SUBJECTS, name, action);
                addMembers.forEach(ref -> members.add(tableMatchKey(ref)));
            }
            SubjectState state = new SubjectState(existing, writable, members);
            subjectStates.put(name, state);

            String subjectId = existing == null ? null : existing.getId();
            List<TermStep> termSteps = planTerms(entry, state, subjectId);
            Map<String, TableRelationPO> relationsByJoin = new HashMap<>();
            List<Step<RelationEntry, TableRelationPO>> relationSteps = planRelations(entry, state, subjectId,
                relationsByJoin);
            Set<String> conceptCodes = new HashSet<>();
            Map<String, String> conceptCodeById = new HashMap<>();
            List<Step<ConceptEntry, ConceptPO>> conceptSteps = planConcepts(entry, state, subjectId, conceptCodes,
                conceptCodeById);
            Set<String> packageJoins = relationSteps.stream().map(step -> joinKey(step.entry().join()))
                .collect(Collectors.toSet());
            List<Step<ConceptRelationEntry, ConceptRelationPO>> conceptRelationSteps = planConceptRelations(entry,
                state, subjectId, conceptCodes, conceptCodeById, relationsByJoin, packageJoins);
            Set<String> metricCodes = new HashSet<>();
            Map<String, String> metricCodeById = new HashMap<>();
            List<Step<MetricEntry, MetricPO>> metricSteps = planMetrics(entry, state, subjectId, conceptCodes,
                conceptCodeById, metricCodes, metricCodeById);
            List<Step<ValidationCaseEntry, ValidationCasePO>> caseSteps = planValidationCases(entry, state, subjectId,
                metricCodes, metricCodeById);
            return Optional.of(new SubjectStep(entry, existing, writeOwn, addMembers, termSteps, relationSteps,
                conceptSteps, conceptRelationSteps, metricSteps, caseSteps));
        }

        private List<TermStep> planTerms(SubjectEntry subject, SubjectState state, String subjectId) {
            List<TermPO> stored = subjectId == null ? List.of() : terms.findBySubjectId(subjectId);
            Map<String, List<TermPO>> byName = stored.stream().collect(Collectors.groupingBy(TermPO::getName));
            Map<String, List<TermRelationPO>> linksByTerm = stored.isEmpty() ? Map.of()
                : termRelations.findByTermIdIn(stored.stream().map(BasePO::getId).toList()).stream()
                    .collect(Collectors.groupingBy(TermRelationPO::getTermId));
            Map<String, Long> counts = subject.terms().stream()
                .collect(Collectors.groupingBy(TermEntry::name, Collectors.counting()));
            List<TermStep> steps = new ArrayList<>();
            for (TermEntry term : subject.terms()) {
                String key = subject.name() + " / term " + term.name();
                List<TermPO> matches = byName.getOrDefault(term.name(), List.of());
                if (counts.get(term.name()) > 1 || matches.size() > 1) {
                    skip(Category.TERMS, key, Blocker.of(SkipReason.AMBIGUOUS_MATCH, key));
                    continue;
                }
                TermPO existing = matches.isEmpty() ? null : matches.getFirst();
                Set<String> storedLinks = existing == null ? Set.of()
                    : linksByTerm.getOrDefault(existing.getId(), List.of()).stream()
                        .map(link -> link.getTableId() + '\u0000' + Objects.toString(link.getFieldName(), ""))
                        .collect(Collectors.toSet());
                List<TermLink> addLinks = new ArrayList<>();
                for (TermLink link : term.links()) {
                    String linkKey = key + " / link " + tableKey(link.tableRef())
                        + (link.fieldName() == null ? "" : "." + link.fieldName());
                    Blocker blocker = link.entityType() == TermRelationType.FIELD
                        ? columnBlocker(state, subject.name(), new ColumnRef(link.schema(), link.table(), link.fieldName()))
                        : memberBlocker(state, subject.name(), link.tableRef());
                    if (blocker != null) {
                        skip(Category.TERMS, linkKey, blocker);
                        continue;
                    }
                    String tableId = tableId(link.tableRef());
                    if (tableId == null || !storedLinks.contains(tableId + '\u0000'
                        + Objects.toString(link.fieldName(), ""))) {
                        addLinks.add(link);
                    }
                }
                boolean writeOwn = existing != null
                    && !SemanticPackageProjection.term(existing, List.of()).equals(term.ownFields());
                Action action = existing == null ? Action.CREATE
                    : writeOwn || !addLinks.isEmpty() ? Action.UPDATE : Action.UNCHANGED;
                if (decide(Category.TERMS, key, action, state)) {
                    steps.add(new TermStep(term, existing, writeOwn, addLinks));
                }
            }
            return steps;
        }

        private List<Step<RelationEntry, TableRelationPO>> planRelations(SubjectEntry subject, SubjectState state,
                                                                         String subjectId,
                                                                         Map<String, TableRelationPO> relationsByJoin) {
            List<TableRelationPO> stored = subjectId == null ? List.of() : tableRelations.findBySubjectId(subjectId);
            Map<String, List<TableRelationPO>> byJoin = stored.stream()
                .collect(Collectors.groupingBy(relation -> storedJoinKey(relation.getFactTableId(),
                    relation.getFactColumn(), relation.getDimensionTableId(), relation.getDimensionColumn())));
            byJoin.forEach((join, matches) -> {
                if (matches.size() == 1) {
                    relationsByJoin.put(join, matches.getFirst());
                }
            });
            Map<String, Long> counts = subject.relations().stream()
                .collect(Collectors.groupingBy(relation -> joinKey(relation.join()), Collectors.counting()));
            List<Step<RelationEntry, TableRelationPO>> steps = new ArrayList<>();
            for (RelationEntry relation : subject.relations()) {
                String key = subject.name() + " / relation " + columnKey(relation.fact()) + " -> "
                    + columnKey(relation.dimension());
                Blocker blocker = columnBlocker(state, subject.name(), relation.fact());
                if (blocker == null) {
                    blocker = columnBlocker(state, subject.name(), relation.dimension());
                }
                if (blocker != null) {
                    skip(Category.RELATIONS, key, blocker);
                    continue;
                }
                String factId = tableId(relation.fact().tableRef());
                String dimensionId = tableId(relation.dimension().tableRef());
                List<TableRelationPO> matches = factId == null || dimensionId == null ? List.of()
                    : byJoin.getOrDefault(storedJoinKey(factId, relation.fact().column(), dimensionId,
                        relation.dimension().column()), List.of());
                if (counts.get(joinKey(relation.join())) > 1 || matches.size() > 1) {
                    skip(Category.RELATIONS, key, Blocker.of(SkipReason.AMBIGUOUS_MATCH, key));
                    continue;
                }
                TableRelationPO existing = matches.isEmpty() ? null : matches.getFirst();
                Action action = existing == null ? Action.CREATE
                    : (relation.cardinality() == null || relation.cardinality().equals(existing.getCardinality()))
                        && Objects.equals(text(existing.getOwner()), relation.owner())
                        && Objects.equals(text(existing.getDescription()), relation.description())
                        ? Action.UNCHANGED : Action.UPDATE;
                if (decide(Category.RELATIONS, key, action, state)) {
                    steps.add(new Step<>(relation, existing, action));
                }
            }
            return steps;
        }

        private List<Step<ConceptEntry, ConceptPO>> planConcepts(SubjectEntry subject, SubjectState state,
                                                                 String subjectId, Set<String> available,
                                                                 Map<String, String> codeById) {
            Map<String, ConceptPO> byCode = new HashMap<>();
            if (subjectId != null) {
                for (ConceptPO concept : concepts.findBySubjectId(subjectId)) {
                    byCode.put(concept.getCode(), concept);
                    codeById.put(concept.getId(), concept.getCode());
                    available.add(concept.getCode());
                }
            }
            Map<String, Long> counts = subject.concepts().stream()
                .collect(Collectors.groupingBy(ConceptEntry::code, Collectors.counting()));
            List<Step<ConceptEntry, ConceptPO>> steps = new ArrayList<>();
            for (ConceptEntry concept : subject.concepts()) {
                String key = subject.name() + " / concept " + concept.code();
                if (counts.get(concept.code()) > 1) {
                    skip(Category.CONCEPTS, key, Blocker.of(SkipReason.AMBIGUOUS_MATCH, key));
                    continue;
                }
                Blocker blocker = columnBlocker(state, subject.name(), new ColumnRef(concept.table().schema(),
                    concept.table().name(), concept.primaryKeyColumn()));
                if (blocker == null && concept.displayColumn() != null) {
                    blocker = columnBlocker(state, subject.name(), new ColumnRef(concept.table().schema(),
                        concept.table().name(), concept.displayColumn()));
                }
                if (blocker != null) {
                    skip(Category.CONCEPTS, key, blocker);
                    continue;
                }
                ConceptPO existing = byCode.get(concept.code());
                Action action = existing == null ? Action.CREATE : sameConcept(existing, concept)
                    ? Action.UNCHANGED : Action.UPDATE;
                if (decide(Category.CONCEPTS, key, action, state)) {
                    steps.add(new Step<>(concept, existing, action));
                    available.add(concept.code());
                }
            }
            return steps;
        }

        private boolean sameConcept(ConceptPO existing, ConceptEntry concept) {
            TableInfoPO table = tables.findById(existing.getSubjectTable().getTableId()).orElse(null);
            return table != null
                && SemanticPackageProjection.concept(existing, table).equals(new ConceptEntry(concept.code(),
                    concept.name(), concept.definition(), concept.synonyms(),
                    SemanticPackageProjection.tableRef(table), concept.primaryKeyColumn(), concept.displayColumn()))
                && tableMatchKey(concept.table()).equals(tableMatchKey(table.getSchema(), table.getName()));
        }

        private List<Step<ConceptRelationEntry, ConceptRelationPO>> planConceptRelations(
                SubjectEntry subject, SubjectState state, String subjectId, Set<String> concepts,
                Map<String, String> conceptCodeById, Map<String, TableRelationPO> relationsByJoin,
                Set<String> packageJoins) {
            Map<String, String> joinById = new HashMap<>();
            relationsByJoin.forEach((join, relation) -> joinById.put(relation.getId(), join));
            List<ConceptRelationPO> stored = subjectId == null ? List.of()
                : conceptRelations.findBySubjectId(subjectId);
            Map<String, List<ConceptRelationPO>> byKey = stored.stream().collect(Collectors.groupingBy(relation ->
                conceptCodeById.get(relation.getFromConceptId()) + '\u0000'
                    + conceptCodeById.get(relation.getToConceptId()) + '\u0000' + relation.getName()));
            Map<String, Long> counts = subject.conceptRelations().stream()
                .collect(Collectors.groupingBy(relation -> relation.from() + '\u0000' + relation.to() + '\u0000'
                    + relation.name(), Collectors.counting()));
            List<Step<ConceptRelationEntry, ConceptRelationPO>> steps = new ArrayList<>();
            for (ConceptRelationEntry relation : subject.conceptRelations()) {
                String naturalKey = relation.from() + '\u0000' + relation.to() + '\u0000' + relation.name();
                String key = subject.name() + " / concept relation " + relation.from() + " -> " + relation.to()
                    + " (" + relation.name() + ")";
                List<ConceptRelationPO> matches = byKey.getOrDefault(naturalKey, List.of());
                if (counts.get(naturalKey) > 1 || matches.size() > 1) {
                    skip(Category.CONCEPT_RELATIONS, key, Blocker.of(SkipReason.AMBIGUOUS_MATCH, key));
                    continue;
                }
                Blocker blocker = null;
                for (String code : List.of(relation.from(), relation.to())) {
                    if (blocker == null && !concepts.contains(code)) {
                        blocker = Blocker.of(SkipReason.DEPENDS_ON_SKIPPED, subject.name() + " / concept " + code);
                    }
                }
                if (blocker == null && !packageJoins.contains(joinKey(relation.relation()))
                    && !relationsByJoin.containsKey(storedJoinKey(relation.relation()))) {
                    blocker = Blocker.of(SkipReason.DEPENDS_ON_SKIPPED, subject.name() + " / relation "
                        + columnKey(relation.relation().fact()) + " -> " + columnKey(relation.relation().dimension()));
                }
                if (blocker != null) {
                    skip(Category.CONCEPT_RELATIONS, key, blocker);
                    continue;
                }
                ConceptRelationPO existing = matches.isEmpty() ? null : matches.getFirst();
                Action action = existing == null ? Action.CREATE
                    : Objects.equals(existing.getDescription(), relation.definition())
                        && existing.getCardinality() == relation.cardinality()
                        && sameJoin(joinById.get(existing.getTableRelationId()), relation.relation())
                        ? Action.UNCHANGED : Action.UPDATE;
                if (decide(Category.CONCEPT_RELATIONS, key, action, state)) {
                    steps.add(new Step<>(relation, existing, action));
                }
            }
            return steps;
        }

        private boolean sameJoin(String storedJoin, JoinRef join) {
            return storedJoin != null && storedJoin.equals(storedJoinKey(join));
        }

        /** Key of a join between tables the target already holds, or null when either table is still to be created. */
        private String storedJoinKey(JoinRef join) {
            String factId = tableId(join.fact().tableRef());
            String dimensionId = tableId(join.dimension().tableRef());
            return factId == null || dimensionId == null ? null
                : storedJoinKey(factId, join.fact().column(), dimensionId, join.dimension().column());
        }

        private List<Step<MetricEntry, MetricPO>> planMetrics(SubjectEntry subject, SubjectState state,
                                                              String subjectId, Set<String> concepts,
                                                              Map<String, String> conceptCodeById,
                                                              Set<String> available, Map<String, String> codeById) {
            Map<String, MetricPO> byCode = new HashMap<>();
            if (subjectId != null) {
                for (MetricPO metric : metrics.findBySubjectId(subjectId)) {
                    byCode.put(metric.getCode(), metric);
                    codeById.put(metric.getId(), metric.getCode());
                    available.add(metric.getCode());
                }
            }
            Map<String, Long> counts = subject.metrics().stream()
                .collect(Collectors.groupingBy(MetricEntry::code, Collectors.counting()));
            List<Step<MetricEntry, MetricPO>> steps = new ArrayList<>();
            for (MetricEntry metric : subject.metrics()) {
                String key = subject.name() + " / metric " + metric.code();
                if (counts.get(metric.code()) > 1) {
                    skip(Category.METRICS, key, Blocker.of(SkipReason.AMBIGUOUS_MATCH, key));
                    continue;
                }
                Blocker blocker = metric.concept() != null && !concepts.contains(metric.concept())
                    ? Blocker.of(SkipReason.DEPENDS_ON_SKIPPED, subject.name() + " / concept " + metric.concept())
                    : metricTableBlocker(metric);
                if (blocker != null) {
                    skip(Category.METRICS, key, blocker);
                    continue;
                }
                MetricPO existing = byCode.get(metric.code());
                Action action = existing == null ? Action.CREATE
                    : unchanged(SemanticPackageProjection.metric(existing, existing.getConceptId() == null ? null
                        : conceptCodeById.get(existing.getConceptId())), metric)
                        ? Action.UNCHANGED : Action.UPDATE;
                if (decide(Category.METRICS, key, action, state)) {
                    steps.add(new Step<>(metric, existing, action));
                    available.add(metric.code());
                }
            }
            return steps;
        }

        /** A metric names its tables loosely (schema optional); any skipped package table it names blocks it. */
        private Blocker metricTableBlocker(MetricEntry metric) {
            List<TableRef> named = new ArrayList<>();
            if (metric.factTableName() != null) {
                named.add(new TableRef(metric.factSchema(), metric.factTableName()));
            }
            for (var dimension : metric.dimensionMappings()) {
                if (dimension != null && dimension.getTableName() != null) {
                    named.add(new TableRef(dimension.getSchema(), dimension.getTableName()));
                }
            }
            for (TableRef ref : named) {
                for (TableState state : tableStates.values()) {
                    if (state.inPackage() && state.blocker() != null
                        && state.ref().name().equalsIgnoreCase(ref.name())
                        && (ref.schema() == null || ref.schema().equals(state.ref().schema()))) {
                        return Blocker.of(SkipReason.DEPENDS_ON_SKIPPED, tableKey(state.ref()));
                    }
                }
            }
            return null;
        }

        private List<Step<ValidationCaseEntry, ValidationCasePO>> planValidationCases(
                SubjectEntry subject, SubjectState state, String subjectId, Set<String> metricCodes,
                Map<String, String> metricCodeById) {
            List<ValidationCasePO> stored = subjectId == null ? List.of() : validationCases.findBySubjectId(subjectId);
            Map<String, List<ValidationCasePO>> byName = stored.stream()
                .collect(Collectors.groupingBy(ValidationCasePO::getName));
            Map<String, Long> counts = subject.validationCases().stream()
                .collect(Collectors.groupingBy(ValidationCaseEntry::name, Collectors.counting()));
            List<Step<ValidationCaseEntry, ValidationCasePO>> steps = new ArrayList<>();
            for (ValidationCaseEntry item : subject.validationCases()) {
                String key = subject.name() + " / validation case " + item.name();
                List<ValidationCasePO> matches = byName.getOrDefault(item.name(), List.of());
                if (counts.get(item.name()) > 1 || matches.size() > 1) {
                    skip(Category.VALIDATION_CASES, key, Blocker.of(SkipReason.AMBIGUOUS_MATCH, key));
                    continue;
                }
                Blocker blocker = null;
                for (String code : Arrays.asList(item.metric(), item.baselineMetric())) {
                    if (blocker == null && code != null && !metricCodes.contains(code)) {
                        blocker = Blocker.of(SkipReason.DEPENDS_ON_SKIPPED, subject.name() + " / metric " + code);
                    }
                }
                if (blocker != null) {
                    skip(Category.VALIDATION_CASES, key, blocker);
                    continue;
                }
                ValidationCasePO existing = matches.isEmpty() ? null : matches.getFirst();
                Action action = existing == null ? Action.CREATE
                    : unchanged(SemanticPackageProjection.validationCase(existing,
                        metricCodeById.get(existing.getMetricId()), existing.getBaselineMetricId() == null ? null
                            : metricCodeById.get(existing.getBaselineMetricId())), item)
                        ? Action.UNCHANGED : Action.UPDATE;
                if (decide(Category.VALIDATION_CASES, key, action, state)) {
                    steps.add(new Step<>(item, existing, action));
                }
            }
            return steps;
        }

        // ── MCP services ──

        private List<ServiceStep> planServices() {
            Map<String, Long> counts = pkg.mcpServices().stream()
                .collect(Collectors.groupingBy(McpServiceEntry::code, Collectors.counting()));
            List<ServiceStep> steps = new ArrayList<>();
            for (McpServiceEntry service : pkg.mcpServices()) {
                String key = service.code();
                if (counts.get(key) > 1) {
                    skip(Category.MCP_SERVICES, key, Blocker.of(SkipReason.AMBIGUOUS_MATCH, key));
                    continue;
                }
                McpServicePO existing = services.findByCode(key).orElse(null);
                List<McpServiceDataScopePO> storedScopes = existing == null ? List.of()
                    : scopes.findAllByServiceId(existing.getId());
                if (existing != null && (!can(ResourceType.MCP_SERVICE, existing.getId(), existing.getCreatedBy(),
                    Permission.EDIT) || !storedScopes.stream().allMatch(this::insideTarget))) {
                    skip(Category.MCP_SERVICES, key, Blocker.of(SkipReason.MCP_CODE_TAKEN, key));
                    continue;
                }
                Blocker blocker = scopeBlocker(service, storedScopes);
                if (blocker != null) {
                    skip(Category.MCP_SERVICES, key, blocker);
                    continue;
                }
                steps.add(planService(service, existing, storedScopes));
            }
            return steps;
        }

        private boolean insideTarget(McpServiceDataScopePO scope) {
            if (target.dataSourceId() == null) {
                return false;
            }
            if (scope.getScopeType() == McpDataScopeType.DATA_SOURCE) {
                return target.dataSourceId().equals(scope.getReferenceId());
            }
            return subjects.findById(scope.getReferenceId())
                .map(subject -> target.dataSourceId().equals(subject.getDatasourceId())).orElse(false);
        }

        /** Every scope subject must be imported, and the importer must see each subject the service will hold. */
        private Blocker scopeBlocker(McpServiceEntry service, List<McpServiceDataScopePO> storedScopes) {
            for (ScopeEntry scope : service.scopes()) {
                if (scope.type() != McpDataScopeType.SUBJECT) {
                    continue;
                }
                SubjectState state = subjectStates.get(scope.subject());
                if (state == null) {
                    return Blocker.of(SkipReason.DEPENDS_ON_SKIPPED, scope.subject());
                }
                SubjectPO subject = state.existing();
                if (subject != null && !can(ResourceType.SUBJECT, subject.getId(), subject.getCreatedBy(),
                    Permission.VIEW)) {
                    return Blocker.of(SkipReason.NOT_PERMITTED, scope.subject());
                }
            }
            for (McpServiceDataScopePO scope : storedScopes) {
                if (scope.getScopeType() == McpDataScopeType.SUBJECT) {
                    SubjectPO subject = subjects.findById(scope.getReferenceId()).orElse(null);
                    if (subject != null && !can(ResourceType.SUBJECT, subject.getId(), subject.getCreatedBy(),
                        Permission.VIEW)) {
                        return Blocker.of(SkipReason.NOT_PERMITTED, subject.getName());
                    }
                }
            }
            return null;
        }

        private ServiceStep planService(McpServiceEntry service, McpServicePO existing,
                                        List<McpServiceDataScopePO> storedScopes) {
            if (existing == null) {
                record(Category.MCP_SERVICES, service.code(), Action.CREATE);
                return new ServiceStep(service, null, Action.CREATE, service.scopes(),
                    service.customTools().stream().map(tool -> new Step<CustomToolEntry, McpCustomToolPO>(tool, null,
                        Action.CREATE)).toList(),
                    service.prompts().stream().map(prompt -> new Step<PromptEntry, McpPromptPO>(prompt, null,
                        Action.CREATE)).toList());
            }
            if (!Objects.equals(existing.getCallTimeoutSeconds(), service.callTimeoutSeconds())) {
                serviceWarnings.add(new Warning(WarningCode.MCP_CALL_TIMEOUT_KEPT, List.of(service.code())));
            }
            Map<String, McpServiceDataScopePO> storedScopesByKey = storedScopes.stream()
                .collect(Collectors.toMap(scope -> scope.getScopeType() + ":" + scope.getReferenceId(),
                    Function.identity(), (first, second) -> first));
            List<ScopeEntry> addScopes = new ArrayList<>();
            for (ScopeEntry scope : service.scopes()) {
                String reference = scope.type() == McpDataScopeType.DATA_SOURCE ? target.dataSourceId()
                    : Objects.toString(subjectId(scope.subject()), "");
                McpServiceDataScopePO stored = storedScopesByKey.get(scope.type() + ":" + reference);
                if (stored == null) {
                    addScopes.add(scope);
                } else if (!SemanticPackageProjection.scope(stored, scope.subject()).equals(scope)) {
                    serviceWarnings.add(new Warning(WarningCode.MCP_SCOPE_KEPT, List.of(service.code(),
                        scope.type() == McpDataScopeType.DATA_SOURCE ? target.name() : scope.subject())));
                }
            }
            Map<McpToolType, McpPrebuiltToolConfigPO> storedPrebuilt = prebuiltTools.findAllByServiceId(existing.getId())
                .stream().collect(Collectors.toMap(McpPrebuiltToolConfigPO::getToolType, Function.identity()));
            boolean prebuiltChanged = service.prebuiltTools().stream().anyMatch(tool ->
                !SemanticPackageProjection.prebuiltTool(tool.toolType(), storedPrebuilt.get(tool.toolType()))
                    .equals(normalized(tool)));
            Map<String, McpCustomToolPO> storedTools = customTools.findAllByServiceIdOrderByCreatedAtDesc(existing.getId())
                .stream().collect(Collectors.toMap(McpCustomToolPO::getName, Function.identity()));
            List<Step<CustomToolEntry, McpCustomToolPO>> toolSteps = service.customTools().stream()
                .map(tool -> {
                    McpCustomToolPO stored = storedTools.get(tool.name());
                    return new Step<>(tool, stored, stored == null ? Action.CREATE
                        : sameCustomTool(stored, tool) ? Action.UNCHANGED : Action.UPDATE);
                }).toList();
            Map<String, McpPromptPO> storedPrompts = prompts.findAllByServiceIdOrderByCreatedAtDesc(existing.getId())
                .stream().collect(Collectors.toMap(McpPromptPO::getName, Function.identity()));
            List<Step<PromptEntry, McpPromptPO>> promptSteps = service.prompts().stream()
                .map(prompt -> {
                    McpPromptPO stored = storedPrompts.get(prompt.name());
                    return new Step<>(prompt, stored, stored == null ? Action.CREATE
                        : unchanged(SemanticPackageProjection.prompt(stored), prompt) ? Action.UNCHANGED
                            : Action.UPDATE);
                }).toList();
            boolean changed = service.name() != null && !service.name().equals(existing.getName())
                || !Objects.equals(text(existing.getDescription()), service.description())
                || !addScopes.isEmpty() || prebuiltChanged
                || toolSteps.stream().anyMatch(Step::writes) || promptSteps.stream().anyMatch(Step::writes);
            Action action = changed ? Action.UPDATE : Action.UNCHANGED;
            record(Category.MCP_SERVICES, service.code(), action);
            return new ServiceStep(service, existing, action, addScopes, toolSteps, promptSteps);
        }

        private String subjectId(String name) {
            SubjectState state = subjectStates.get(name);
            return state == null || state.existing() == null ? null : state.existing().getId();
        }

        private boolean sameCustomTool(McpCustomToolPO stored, CustomToolEntry tool) {
            var config = (ToolConfig.ParamSqlConfig) McpCustomToolMapper.toModel(stored).getConfig();
            return unchanged(SemanticPackageProjection.customTool(stored), tool)
                && Objects.equals(config.getDataSourceId(), target.dataSourceId());
        }

        private List<Warning> warnings(List<ServiceStep> serviceSteps) {
            List<Warning> warnings = new ArrayList<>();
            DbType packageType = pkg.dataSource().type();
            if (target.dataSourceId() != null && packageType != target.type()) {
                warnings.add(new Warning(WarningCode.DATA_SOURCE_TYPE_MISMATCH,
                    List.of(packageType.getLabel(), target.type().getLabel())));
            }
            List<String> skippedTables = decisions.stream()
                .filter(decision -> decision.category() == Category.TABLES && decision.action() == Action.SKIP)
                .map(Decision::key).toList();
            boolean toolsWritten = serviceSteps.stream().flatMap(step -> step.customTools().stream())
                .anyMatch(Step::writes);
            if (!skippedTables.isEmpty() && toolsWritten) {
                warnings.add(new Warning(WarningCode.CUSTOM_TOOL_SQL_UNCHECKED, List.of(String.join(", ", skippedTables))));
            }
            warnings.addAll(serviceWarnings);
            if (serviceSteps.stream().anyMatch(step -> step.action() != Action.UNCHANGED)) {
                warnings.add(new Warning(WarningCode.MCP_SERVICES_STAY_DRAFT, List.of()));
            }
            return warnings;
        }

        // ── decisions and helpers ──

        /** Records the outcome of a subject's object; a write the importer may not make becomes NOT_PERMITTED. */
        private boolean decide(Category category, String key, Action action, SubjectState subject) {
            if (action != Action.UNCHANGED && !subject.writable()) {
                skip(category, key, Blocker.of(SkipReason.NOT_PERMITTED, key));
                return false;
            }
            record(category, key, action);
            return true;
        }

        private void record(Category category, String key, Action action) {
            decisions.add(new Decision(category, key, action, null, List.of()));
        }

        private void skip(Category category, String key, Blocker blocker) {
            decisions.add(new Decision(category, key, Action.SKIP, blocker.reason(), blocker.args()));
        }

        private boolean can(ResourceType type, String id, String ownerId, Permission permission) {
            return permissions.can(user.getId(), user.getName(), type, id, permission, ownerId);
        }

        private String joinKey(JoinRef join) {
            return tableMatchKey(join.fact().tableRef()) + '\u0001' + column(join.fact().column()) + '\u0001'
                + tableMatchKey(join.dimension().tableRef()) + '\u0001' + column(join.dimension().column());
        }

        private String storedJoinKey(String factTableId, String factColumn, String dimensionTableId,
                                     String dimensionColumn) {
            return factTableId + '\u0002' + column(factColumn) + '\u0002' + dimensionTableId + '\u0002'
                + column(dimensionColumn);
        }

        private String column(String name) {
            return caseInsensitiveColumns ? name.toLowerCase(Locale.ROOT) : name;
        }
    }

    /** A package prebuilt tool with its config read the way a stored one is, so the two compare equal. */
    static PrebuiltToolEntry normalized(PrebuiltToolEntry tool) {
        return SemanticPackageProjection.prebuiltTool(tool.toolType(), tool.enabled(),
            SemanticPackageProjection.prebuiltConfig(tool.toolType(), tool.config()));
    }

    static String text(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
