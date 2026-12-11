package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.exception.ErrorMessages;
import com.dati.common.HashUtils;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.ColumnValueIndex;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.domain.service.JdbcMetaService;
import com.dati.datasource.domain.service.JdbcMetaService.TableName;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.mapper.DSMapper;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.db.JdbcFailures;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.TermRelationType;
import com.dati.semantic.domain.model.SemanticPackage;
import com.dati.semantic.domain.model.SemanticPackage.ColumnRef;
import com.dati.semantic.domain.model.SemanticPackage.TableRef;
import com.dati.semantic.domain.model.SemanticPackageImport.Applied;
import com.dati.semantic.domain.model.SemanticPackageImport.Category;
import com.dati.semantic.domain.model.SemanticPackageImport.CategoryCount;
import com.dati.semantic.domain.model.SemanticPackageImport.Connection;
import com.dati.semantic.domain.model.SemanticPackageImport.Mode;
import com.dati.semantic.domain.model.SemanticPackageImport.Preview;
import com.dati.semantic.domain.model.SemanticPackageImport.SkippedItem;
import com.dati.semantic.domain.model.SemanticPackageImport.Target;
import com.dati.semantic.domain.model.SemanticPackageImport.TargetSummary;
import com.dati.semantic.domain.model.SemanticPackageImport.Warning;
import com.dati.semantic.domain.service.SemanticPackagePlanner.Action;
import com.dati.semantic.domain.service.SemanticPackagePlanner.Decision;
import com.dati.semantic.domain.service.SemanticPackagePlanner.Plan;
import com.dati.semantic.domain.service.SemanticPackageWriter.Destination;
import com.dati.semantic.domain.service.SemanticPackageWriter.IndexedChanges;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.mapper.SemanticDocumentMapper;
import com.dati.semantic.search.SemanticSearchEngine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Imports a {@link SemanticPackage} into a new or an existing data source. Preview reads the target database and
 * metadata and writes nothing; apply re-plans, requires the preview token to still match, and writes everything in
 * one metadata transaction. A failed apply leaves the target as it was: the transaction rolls back, search
 * documents written before the failure are restored from the database, and the connection pool opened for a new
 * data source is closed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SemanticPackageImportService {

    private final DataSourceDAO dataSources;
    private final DataSourceService dataSourceService;
    private final JdbcMetaService jdbcMeta;
    private final PermissionService permissions;
    private final SemanticPackagePlanner planner;
    private final SemanticPackageWriter writer;
    private final TableInfoDAO tables;
    private final ColumnInfoDAO columns;
    private final SubjectDAO subjects;
    private final SemanticSearchEngine search;
    private final ColumnValueIndex columnValueIndex;
    private final PlatformTransactionManager transactionManager;

    /** The resolved target: {@code dataSourceId} is null for a new data source, {@code connection} has the secret. */
    private record Resolved(Mode mode, String dataSourceId, DataSource connection, String name) {
    }

    public Preview preview(SemanticPackage semanticPackage, Target target) {
        validate(semanticPackage);
        Resolved resolved = resolve(semanticPackage, target);
        var catalog = describe(resolved, semanticPackage);
        var readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        Plan plan = readOnly.execute(status -> planner.plan(semanticPackage, plannerTarget(resolved, catalog)));
        return new Preview(token(semanticPackage, resolved, plan),
            new TargetSummary(resolved.mode(), resolved.dataSourceId(), resolved.name()),
            categories(plan.decisions()), skipped(plan.decisions()), warnings(plan));
    }

    public Applied apply(SemanticPackage semanticPackage, Target target, String token, String actor) {
        validate(semanticPackage);
        Resolved resolved = resolve(semanticPackage, target);
        var catalog = describe(resolved, semanticPackage);
        IndexedChanges indexed = new IndexedChanges();
        try {
            return new TransactionTemplate(transactionManager).execute(status -> {
                Plan plan = planner.plan(semanticPackage, plannerTarget(resolved, catalog));
                if (!token(semanticPackage, resolved, plan).equals(token)) {
                    throw new DatiException(ErrorCode.SM_PACKAGE_PREVIEW_STALE);
                }
                var written = writer.write(plan, new Destination(resolved.dataSourceId(), resolved.connection()),
                    actor, indexed);
                return new Applied(written.dataSourceId(), categories(plan.decisions()), skipped(plan.decisions()),
                    written.services());
            });
        } catch (RuntimeException failure) {
            restoreAfterRollback(resolved, indexed, failure);
            throw failure;
        }
    }

    // ── target ──

    private Resolved resolve(SemanticPackage semanticPackage, Target target) {
        if (target == null || target.mode() == null) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "target.mode is required");
        }
        if (target.mode() == Mode.EXISTING) {
            if (blank(target.dataSourceId())) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER, "target.data_source_id is required");
            }
            DataSourcePO po = dataSources.findById(target.dataSourceId())
                .orElseThrow(() -> new DatiException(ErrorCode.DS_NOT_FOUND, target.dataSourceId()));
            permissions.requireDataSource(po, Permission.EDIT);
            return new Resolved(Mode.EXISTING, po.getId(), DSMapper.toDataSource(po), po.getName());
        }
        Connection connection = target.connection();
        if (connection == null || blank(connection.name()) || blank(connection.jdbcUrl())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "target.connection needs a name and a jdbc_url");
        }
        var candidate = new DataSource();
        candidate.setName(connection.name());
        candidate.setDescription(connection.description());
        candidate.setType(semanticPackage.dataSource().type());
        candidate.setJdbcUrl(connection.jdbcUrl());
        candidate.setUsername(connection.username());
        candidate.setPassword(connection.password());
        dataSourceService.testConnection(candidate, null);
        return new Resolved(Mode.NEW, null, candidate, connection.name());
    }

    /** Columns of every package table in the target database; a missing table has none. */
    private Map<TableName, List<String>> describe(Resolved resolved, SemanticPackage semanticPackage) {
        List<TableName> names = semanticPackage.tables().stream()
            .map(table -> new TableName(table.schema(), table.name())).distinct().toList();
        if (names.isEmpty()) {
            return Map.of();
        }
        try {
            return jdbcMeta.describeTables(resolved.connection(), names);
        } catch (SQLException e) {
            throw JdbcFailures.translate(e, new JdbcConnector(resolved.connection()), resolved.connection().getType());
        }
    }

    private static SemanticPackagePlanner.Target plannerTarget(Resolved resolved, Map<TableName, List<String>> catalog) {
        return new SemanticPackagePlanner.Target(resolved.dataSourceId(), resolved.name(),
            resolved.connection().getType(), catalog);
    }

    // ── report ──

    /** Binds a preview to the package, the target (without its secret) and every planned outcome. */
    private static String token(SemanticPackage semanticPackage, Resolved resolved, Plan plan) {
        var target = new LinkedHashMap<String, Object>();
        target.put("mode", resolved.mode());
        target.put("data_source_id", resolved.dataSourceId());
        target.put("name", resolved.connection().getName());
        target.put("description", resolved.connection().getDescription());
        target.put("jdbc_url", resolved.connection().getJdbcUrl());
        target.put("username", resolved.connection().getUsername());
        return HashUtils.sha256Hex(JsonUtils.toJson(semanticPackage) + '\u0000' + JsonUtils.toJson(target) + '\u0000'
            + JsonUtils.toJson(plan.decisions()) + '\u0000' + JsonUtils.toJson(plan.warnings()));
    }

    private static List<CategoryCount> categories(List<Decision> decisions) {
        Map<Category, int[]> counts = new EnumMap<>(Category.class);
        for (Category category : Category.values()) {
            counts.put(category, new int[Action.values().length]);
        }
        decisions.forEach(decision -> counts.get(decision.category())[decision.action().ordinal()]++);
        return counts.entrySet().stream().map(entry -> new CategoryCount(entry.getKey().key(),
            entry.getValue()[Action.CREATE.ordinal()], entry.getValue()[Action.UPDATE.ordinal()],
            entry.getValue()[Action.UNCHANGED.ordinal()], entry.getValue()[Action.SKIP.ordinal()])).toList();
    }

    private static List<SkippedItem> skipped(List<Decision> decisions) {
        return decisions.stream()
            .filter(decision -> decision.action() == Action.SKIP)
            .sorted(Comparator.comparing(Decision::category))
            .map(decision -> new SkippedItem(decision.category().key(), decision.key(), decision.reason().name(),
                ErrorMessages.formatLocalized(decision.reason().message(), decision.args().toArray(),
                    LocaleContextHolder.getLocale())))
            .toList();
    }

    private static List<Warning> warnings(Plan plan) {
        return plan.warnings().stream()
            .map(warning -> new Warning(warning.code().name(), ErrorMessages.formatLocalized(warning.code().message(),
                warning.args().toArray(), LocaleContextHolder.getLocale())))
            .toList();
    }

    // ── rollback ──

    /**
     * Undoes what a rolled-back apply left outside the metadata database. Table, field and subject documents are
     * written to the search index immediately, so documents of created objects are removed and documents of updated
     * ones are rewritten from the restored rows; term, metric and value documents are written only after commit.
     * The pool opened for a new data source is closed unless a saved data source shares the connection.
     */
    private void restoreAfterRollback(Resolved resolved, IndexedChanges indexed, RuntimeException failure) {
        try {
            if (!indexed.createdTables.isEmpty()) {
                search.deleteByEntityTableIds(List.copyOf(indexed.createdTables));
            }
            indexed.createdSubjects.forEach(search::deleteBySubjectId);
            for (String tableId : indexed.updatedTables) {
                tables.findById(tableId).ifPresent(table -> {
                    search.save(SemanticDocumentMapper.fromTable(table));
                    search.saveBatch(columns.findByTableId(tableId).stream()
                        .map(column -> SemanticDocumentMapper.fromField(table, column)).toList());
                });
            }
            indexed.updatedColumns.forEach(columnValueIndex::refresh);
            for (String subjectId : indexed.updatedSubjects) {
                subjects.findById(subjectId).ifPresent(subject -> search.save(SemanticDocumentMapper.fromSubject(subject)));
            }
        } catch (RuntimeException e) {
            log.warn("Failed to restore search documents after a rolled-back semantic package import", e);
            failure.addSuppressed(e);
        }
        DataSource connection = resolved.connection();
        if (resolved.mode() == Mode.NEW
            && !dataSources.existsByJdbcUrlAndUserName(connection.getJdbcUrl(), connection.getUsername())) {
            HikariPoolManager.close(new JdbcConnector(connection));
        }
    }

    // ── package checks ──

    /** Rejects files that are not semantic packages, newer versions, and entries without their natural keys. */
    private static void validate(SemanticPackage semanticPackage) {
        if (semanticPackage == null) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "package is required");
        }
        if (!SemanticPackage.FORMAT.equals(semanticPackage.format())) {
            throw new DatiException(ErrorCode.SM_PACKAGE_FORMAT_UNSUPPORTED, semanticPackage.format());
        }
        Integer version = semanticPackage.version();
        if (version == null || version < 1) {
            throw invalid("version");
        }
        if (version > SemanticPackage.VERSION) {
            throw new DatiException(ErrorCode.SM_PACKAGE_VERSION_UNSUPPORTED, version, SemanticPackage.VERSION);
        }
        if (semanticPackage.dataSource() == null || semanticPackage.dataSource().type() == null) {
            throw invalid("data_source.type");
        }
        Set<String> problems = new LinkedHashSet<>();
        for (var table : semanticPackage.tables()) {
            require(problems, !blank(table.schema()) && !blank(table.name()), "tables[].schema/name");
            table.columns().forEach(column -> {
                require(problems, !blank(column.name()), "tables[].columns[].name");
                column.values().forEach(value -> require(problems, value.value() != null,
                    "tables[].columns[].values[].value"));
            });
        }
        for (var subject : semanticPackage.subjects()) {
            require(problems, !blank(subject.name()), "subjects[].name");
            subject.tables().forEach(table -> require(problems, tableRef(table), "subjects[].tables[]"));
            subject.terms().forEach(term -> {
                require(problems, !blank(term.name()), "subjects[].terms[].name");
                term.links().forEach(link -> require(problems, !blank(link.schema()) && !blank(link.table())
                    && link.entityType() != null
                    && (link.entityType() == TermRelationType.TABLE) == (link.fieldName() == null),
                    "subjects[].terms[].links[]"));
            });
            subject.relations().forEach(relation -> require(problems, columnRef(relation.fact())
                && columnRef(relation.dimension()), "subjects[].relations[].fact/dimension"));
            subject.concepts().forEach(concept -> require(problems, !blank(concept.code())
                && tableRef(concept.table()) && !blank(concept.primaryKeyColumn()), "subjects[].concepts[]"));
            subject.conceptRelations().forEach(relation -> require(problems, !blank(relation.from())
                && !blank(relation.to()) && !blank(relation.name()) && relation.relation() != null
                && columnRef(relation.relation().fact()) && columnRef(relation.relation().dimension()),
                "subjects[].concept_relations[]"));
            subject.metrics().forEach(metric -> require(problems, !blank(metric.code()), "subjects[].metrics[].code"));
            subject.validationCases().forEach(item -> require(problems, !blank(item.name()) && !blank(item.metric()),
                "subjects[].validation_cases[].name/metric"));
        }
        for (var service : semanticPackage.mcpServices()) {
            require(problems, !blank(service.code()), "mcp_services[].code");
            service.scopes().forEach(scope -> require(problems, scope.type() != null
                && (scope.type() == McpDataScopeType.DATA_SOURCE) == (scope.subject() == null),
                "mcp_services[].scopes[]"));
            service.prebuiltTools().forEach(tool -> require(problems, tool.toolType() != null
                && tool.toolType().isPrebuilt(), "mcp_services[].prebuilt_tools[].tool_type"));
            service.customTools().forEach(tool -> require(problems, !blank(tool.name()) && tool.config() != null,
                "mcp_services[].custom_tools[]"));
            service.prompts().forEach(prompt -> require(problems, !blank(prompt.name()), "mcp_services[].prompts[].name"));
        }
        if (!problems.isEmpty()) {
            throw invalid(String.join(", ", problems));
        }
    }

    private static boolean tableRef(TableRef ref) {
        return ref != null && !blank(ref.schema()) && !blank(ref.name());
    }

    private static boolean columnRef(ColumnRef ref) {
        return ref != null && !blank(ref.schema()) && !blank(ref.table()) && !blank(ref.column());
    }

    private static void require(Set<String> problems, boolean valid, String field) {
        if (!valid) {
            problems.add(field);
        }
    }

    private static DatiException invalid(String detail) {
        return new DatiException(ErrorCode.SM_PACKAGE_INVALID, detail);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
