package com.dati.semantic.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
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
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.semantic.domain.TermRelationType;
import com.dati.semantic.domain.model.SemanticWorkbook;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.dao.TermRelationDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TermPO;
import com.dati.semantic.repository.po.TermRelationPO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import javax.crypto.SecretKey;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SemanticWorkbookExportService {

    private static final Comparator<String> TEXT = Comparator.nullsFirst(Comparator.naturalOrder());
    private static final Comparator<TableInfoPO> TABLE_ORDER =
        Comparator.comparing(TableInfoPO::getSchema, TEXT)
            .thenComparing(TableInfoPO::getName, TEXT)
            .thenComparing(TableInfoPO::getId, TEXT);
    private static final Comparator<ColumnInfoPO> COLUMN_ORDER =
        Comparator.comparing(ColumnInfoPO::getName, TEXT)
            .thenComparing(ColumnInfoPO::getId, TEXT);
    private static final Comparator<ColumnValuePO> VALUE_ORDER =
        Comparator.comparing(ColumnValuePO::getValue, TEXT)
            .thenComparing(ColumnValuePO::getId, TEXT);
    private static final Comparator<TermPO> TERM_ORDER =
        Comparator.comparing(TermPO::getName, TEXT)
            .thenComparing(TermPO::getId, TEXT);
    private static final Comparator<MetricPO> METRIC_ORDER =
        Comparator.comparing(MetricPO::getCode, TEXT)
            .thenComparing(MetricPO::getId, TEXT);

    private final DataSourceDAO dataSources;
    private final TableInfoDAO tables;
    private final ColumnInfoDAO columns;
    private final ColumnValueDAO values;
    private final SubjectDAO subjects;
    private final SubjectTableDAO subjectTables;
    private final TermDAO terms;
    private final TermRelationDAO termRelations;
    private final MetricDAO metrics;
    private final PermissionService permissions;
    private final RowPolicyService rowPolicies;
    private final SemanticWorkbookCodec codec;
    private final AdminAuditService adminAuditService;
    private final PlatformTransactionManager transactionManager;

    public record Projection(String datasourceId, List<Row> rows, boolean canEditDatasource) {
        public Projection {
            rows = rows == null ? List.of() : List.copyOf(rows);
        }
    }

    private record Exported(byte[] workbook, String subjectId, String subjectName) {
    }

    /** Builds the workbook inside a read-only transaction that ends before the audit entry opens its own. */
    public byte[] export(String subjectId, SecretKey key) {
        var readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        Exported exported = readOnly.execute(status -> exportInTransaction(subjectId, key));
        adminAuditService.recordInNewTransaction(AuditTargetType.SUBJECT, exported.subjectId(),
            exported.subjectName(), AuditAction.EXPORT, null, Map.of("format", "semantic-workbook"));
        return exported.workbook();
    }

    private Exported exportInTransaction(String subjectId, SecretKey key) {
        SubjectPO subject = requireSubject(subjectId);
        permissions.requireSubject(subject, Permission.VIEW);
        DataSourcePO dataSource = requireDataSource(subject);
        permissions.requireDataSource(dataSource, Permission.VIEW);

        boolean canEditDatasource = canDataSource(dataSource, Permission.EDIT);
        Projection projection = project(subject, dataSource, true, canEditDatasource);
        String metadata = SemanticWorkbookBaseline.issue(
            subject.getId(), dataSource.getId(), projection.rows(), key);
        byte[] workbook = codec.write(new SemanticWorkbook(projection.rows(), metadata));
        return new Exported(workbook, subject.getId(), subject.getName());
    }

    @Transactional(readOnly = true)
    public Projection current(String subjectId) {
        SubjectPO subject = requireSubject(subjectId);
        permissions.requireSubject(subject, Permission.VIEW);
        DataSourcePO dataSource = requireDataSource(subject);

        boolean canViewDatasource = canDataSource(dataSource, Permission.VIEW);
        boolean canEditDatasource = canViewDatasource && canDataSource(dataSource, Permission.EDIT);
        return project(subject, dataSource, canViewDatasource, canEditDatasource);
    }

    private Projection project(SubjectPO subject, DataSourcePO dataSource,
                               boolean canViewDatasource, boolean canEditDatasource) {
        String subjectId = subject.getId();
        String datasourceId = dataSource.getId();
        List<TermPO> subjectTerms = terms.findBySubjectId(subjectId).stream()
            .sorted(TERM_ORDER)
            .toList();
        List<MetricPO> subjectMetrics = metrics.findBySubjectId(subjectId).stream()
            .sorted(METRIC_ORDER)
            .toList();
        if (!canViewDatasource) {
            List<Row> rows = new ArrayList<>();
            int rowNumber = 2;
            for (TermPO term : subjectTerms) {
                rows.add(new Row(Sheet.TERM, rowNumber++, term.getId(), termCells(term, "")));
            }
            rowNumber = 2;
            for (MetricPO metric : subjectMetrics) {
                rows.add(new Row(Sheet.METRIC, rowNumber++, metric.getId(), metricCells(metric, "")));
            }
            return new Projection(datasourceId, rows, canEditDatasource);
        }

        Set<String> linkedTableIds = subjectTables.findBySubjectId(subjectId).stream()
            .map(SubjectTablePO::getTableId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        List<TableInfoPO> subjectTablesList = linkedTableIds.isEmpty() ? List.of()
            : tables.findByDataSourceId(datasourceId).stream()
                .filter(table -> linkedTableIds.contains(table.getId()))
                .sorted(TABLE_ORDER)
                .toList();
        Set<String> subjectTableIds = subjectTablesList.stream()
            .map(BasePO::getId)
            .collect(Collectors.toSet());
        Map<String, TableInfoPO> tablesById = subjectTablesList.stream()
            .collect(Collectors.toMap(BasePO::getId, Function.identity()));

        Map<String, List<ColumnInfoPO>> columnsByTable = new HashMap<>();
        if (!subjectTableIds.isEmpty()) {
            columnsByTable = columns.findByTableIdIn(subjectTableIds).stream()
                .filter(column -> subjectTableIds.contains(column.getTableId()))
                .sorted(COLUMN_ORDER)
                .collect(Collectors.groupingBy(ColumnInfoPO::getTableId));
        }

        Set<String> protectedTableIds = rowPolicies.tableIdsWithEnabledPolicy(datasourceId, subjectTablesList);
        Set<String> valueTableIds = subjectTablesList.stream()
            .filter(table -> !protectedTableIds.contains(table.getId()))
            .map(BasePO::getId)
            .collect(Collectors.toSet());
        Set<String> valueColumnIds = columnsByTable.entrySet().stream()
            .filter(entry -> valueTableIds.contains(entry.getKey()))
            .flatMap(entry -> entry.getValue().stream().map(BasePO::getId))
            .collect(Collectors.toSet());
        Map<String, List<ColumnValuePO>> valuesByColumn = valueColumnIds.isEmpty() ? Map.of()
            : values.findByDataSourceId(datasourceId).stream()
                .filter(value -> valueColumnIds.contains(value.getColumnId()))
                .sorted(VALUE_ORDER)
                .collect(Collectors.groupingBy(ColumnValuePO::getColumnId));

        List<String> termIds = subjectTerms.stream().map(BasePO::getId).toList();
        Map<String, List<TermRelationPO>> relationsByTerm = subjectTableIds.isEmpty() || termIds.isEmpty()
            ? Map.of()
            : termRelations.findByTermIdIn(termIds).stream()
                .collect(Collectors.groupingBy(TermRelationPO::getTermId));

        List<Row> rows = new ArrayList<>();
        int rowNumber = 2;
        for (TableInfoPO table : subjectTablesList) {
            rows.add(new Row(Sheet.TABLE, rowNumber++, table.getId(), tableCells(table)));
        }
        rowNumber = 2;
        for (TableInfoPO table : subjectTablesList) {
            for (ColumnInfoPO column : columnsByTable.getOrDefault(table.getId(), List.of())) {
                rows.add(new Row(Sheet.COLUMN, rowNumber++, column.getId(), columnCells(table, column)));
            }
        }
        rowNumber = 2;
        for (TableInfoPO table : subjectTablesList) {
            if (!valueTableIds.contains(table.getId())) {
                continue;
            }
            for (ColumnInfoPO column : columnsByTable.getOrDefault(table.getId(), List.of())) {
                for (ColumnValuePO value : valuesByColumn.getOrDefault(column.getId(), List.of())) {
                    rows.add(new Row(Sheet.VALUE, rowNumber++, value.getId(), valueCells(table, column, value)));
                }
            }
        }
        rowNumber = 2;
        for (TermPO term : subjectTerms) {
            String links = termLinks(relationsByTerm.getOrDefault(term.getId(), List.of()), tablesById);
            rows.add(new Row(Sheet.TERM, rowNumber++, term.getId(), termCells(term, links)));
        }
        rowNumber = 2;
        for (MetricPO metric : subjectMetrics) {
            String factTable = tableName(metric.getFactSchema(), metric.getFactTableName());
            rows.add(new Row(Sheet.METRIC, rowNumber++, metric.getId(), metricCells(metric, factTable)));
        }
        return new Projection(datasourceId, rows, canEditDatasource);
    }

    private SubjectPO requireSubject(String subjectId) {
        return subjects.findById(subjectId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, subjectId));
    }

    private DataSourcePO requireDataSource(SubjectPO subject) {
        return dataSources.findById(subject.getDatasourceId())
            .orElseThrow(() -> new DatiException(ErrorCode.DS_NOT_FOUND, subject.getDatasourceId()));
    }

    private boolean canDataSource(DataSourcePO dataSource, Permission permission) {
        User user = RequestContext.getUser();
        return user != null && permissions.can(user, ResourceType.DATA_SOURCE,
            dataSource.getId(), permission);
    }

    private static Map<String, String> tableCells(TableInfoPO table) {
        return cells(
            "schema", text(table.getSchema()),
            "table", text(table.getName()),
            "description", text(table.getDescription()),
            "aliases", listText(table.getAliases())
        );
    }

    private static Map<String, String> columnCells(TableInfoPO table, ColumnInfoPO column) {
        return cells(
            "schema", text(table.getSchema()),
            "table", text(table.getName()),
            "column", text(column.getName()),
            "data_type", text(column.getColumnType()),
            "description", text(column.getDescription()),
            "aliases", listText(column.getAliases()),
            "extract_value_enabled", String.valueOf(column.isExtractValueEnabled())
        );
    }

    private static Map<String, String> valueCells(TableInfoPO table, ColumnInfoPO column, ColumnValuePO value) {
        return cells(
            "schema", text(table.getSchema()),
            "table", text(table.getName()),
            "column", text(column.getName()),
            "value", text(value.getValue()),
            "synonyms", listText(value.getSynonyms())
        );
    }

    private static Map<String, String> termCells(TermPO term, String links) {
        return cells(
            "name", text(term.getName()),
            "description", text(term.getDescription()),
            "aliases", listText(term.getAliases()),
            "links", links
        );
    }

    private static Map<String, String> metricCells(MetricPO metric, String factTable) {
        return cells(
            "code", text(metric.getCode()),
            "name", text(metric.getName()),
            "description", text(metric.getDescription()),
            "aliases", listText(metric.getAliases()),
            "owner", text(metric.getOwner()),
            "grain", text(metric.getGrain()),
            "fact_table", factTable
        );
    }

    private static String termLinks(List<TermRelationPO> relations, Map<String, TableInfoPO> tablesById) {
        Set<String> links = new TreeSet<>();
        for (TermRelationPO relation : relations) {
            TableInfoPO table = tablesById.get(relation.getTableId());
            if (table == null || relation.getEntityType() == null) {
                continue;
            }
            String base = tableName(table.getSchema(), table.getName());
            if (base.isEmpty()) {
                continue;
            }
            if (relation.getEntityType() == TermRelationType.TABLE) {
                links.add(base);
            } else if (relation.getEntityType() == TermRelationType.FIELD
                && relation.getFieldName() != null && !relation.getFieldName().isBlank()) {
                links.add(base + "." + relation.getFieldName().trim());
            }
        }
        return String.join(",", links);
    }

    private static String tableName(String schema, String table) {
        String tableText = text(table);
        if (tableText.isBlank()) {
            return "";
        }
        String schemaText = text(schema);
        return schemaText.isBlank() ? tableText : schemaText + "." + tableText;
    }

    private static String listText(List<String> items) {
        if (items == null || items.isEmpty()) {
            return "";
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String item : items) {
            if (item != null && !item.isBlank()) {
                normalized.add(item.trim());
            }
        }
        return String.join(",", normalized);
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static Map<String, String> cells(String... pairs) {
        Map<String, String> cells = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            cells.put(pairs[i], pairs[i + 1]);
        }
        return Collections.unmodifiableMap(cells);
    }
}
