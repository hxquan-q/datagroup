package com.dati.semantic.domain.service;

import com.dati.datasource.domain.model.ColumnInfo;
import com.dati.datasource.domain.model.TableInfo;
import com.dati.datasource.domain.service.ColumnService;
import com.dati.datasource.domain.service.ColumnValueService;
import com.dati.datasource.domain.service.TableService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.mapper.TableMapper;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.semantic.domain.TermRelationType;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import com.dati.semantic.domain.model.Term;
import com.dati.semantic.domain.service.SemanticWorkbookExportService.Projection;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Change;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.ChangeKind;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Plan;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class SemanticWorkbookWriter {

    private static final Map<Sheet, Set<String>> EDITABLE_FIELDS = Map.of(
        Sheet.TABLE, Set.of("description", "aliases"),
        Sheet.COLUMN, Set.of("description", "aliases"),
        Sheet.VALUE, Set.of("synonyms"),
        Sheet.TERM, Set.of("description", "aliases", "links"),
        Sheet.METRIC, Set.of("name", "description", "aliases", "owner")
    );

    private final TableInfoDAO tables;
    private final ColumnInfoDAO columns;
    private final ColumnValueDAO values;
    private final TableService tableService;
    private final ColumnService columnService;
    private final ColumnValueService columnValueService;
    private final TermService termService;
    private final MetricService metricService;

    public void write(String subjectId, Projection current, Plan plan, String actor) {
        if (current == null || plan == null || plan.changes().isEmpty()) {
            return;
        }
        ProjectionIndex index = new ProjectionIndex(current.rows());
        Map<String, Map<String, String>> tableFields = new LinkedHashMap<>();
        Map<String, Map<String, String>> columnFields = new LinkedHashMap<>();
        Map<String, Map<String, String>> valueFields = new LinkedHashMap<>();
        Map<String, Map<String, String>> termFields = new LinkedHashMap<>();
        Map<String, Set<String>> termLinkAdditions = new LinkedHashMap<>();
        Map<String, Map<String, String>> metricFields = new LinkedHashMap<>();
        List<Map<String, String>> newValues = new ArrayList<>();
        List<Map<String, String>> newTerms = new ArrayList<>();

        for (Change change : plan.changes()) {
            if (change == null || change.kind() == null) {
                continue;
            }
            if (change.kind() == ChangeKind.METRIC_REQUIREMENT) {
                continue;
            }
            if (change.kind() == ChangeKind.NEW_VALUE) {
                if (change.sheet() == Sheet.VALUE) {
                    newValues.add(change.cells());
                }
                continue;
            }
            if (change.kind() == ChangeKind.NEW_TERM) {
                if (change.sheet() == Sheet.TERM) {
                    newTerms.add(change.cells());
                }
                continue;
            }
            if (change.kind() != ChangeKind.FIELD
                || change.sheet() == null
                || change.field() == null
                || change.newValue() == null
                || !EDITABLE_FIELDS.getOrDefault(change.sheet(), Set.of()).contains(change.field())
                || index.row(change.sheet(), change.rowId()) == null) {
                continue;
            }
            if (change.sheet() == Sheet.TERM && "links".equals(change.field())) {
                collectLinkAdditions(termLinkAdditions, change);
                continue;
            }
            Map<String, Map<String, String>> target = switch (change.sheet()) {
                case TABLE -> tableFields;
                case COLUMN -> columnFields;
                case VALUE -> valueFields;
                case TERM -> termFields;
                case METRIC -> metricFields;
            };
            target.computeIfAbsent(change.rowId(), ignored -> new LinkedHashMap<>())
                .put(change.field(), change.newValue());
        }

        if (current.canEditDatasource()) {
            applyTables(current, index, tableFields, actor);
            applyColumns(current, index, columnFields, actor);
            applyValues(current, index, valueFields, newValues);
        }
        applyTerms(subjectId, index, termFields, termLinkAdditions, newTerms, actor);
        applyMetrics(index, metricFields, actor);
    }

    private void applyTables(Projection current, ProjectionIndex index,
                             Map<String, Map<String, String>> tableFields, String actor) {
        for (Map.Entry<String, Map<String, String>> entry : tableFields.entrySet()) {
            if (entry.getValue().isEmpty() || index.row(Sheet.TABLE, entry.getKey()) == null) {
                continue;
            }
            TableInfoPO stored = tables.findById(entry.getKey()).orElse(null);
            if (stored == null || (stored.getDataSourceId() != null
                && !Objects.equals(stored.getDataSourceId(), current.datasourceId()))) {
                continue;
            }
            TableInfo info = TableMapper.toTableInfo(stored);
            info.setAliases(stored.getAliases() == null ? new ArrayList<>()
                : new ArrayList<>(stored.getAliases()));
            Map<String, String> fields = entry.getValue();
            if (fields.containsKey("description")) {
                info.setDescription(fields.get("description"));
            }
            if (fields.containsKey("aliases")) {
                info.setAliases(splitList(fields.get("aliases")));
            }
            info.setUpdatedBy(actor);
            tableService.updateTable(current.datasourceId(), entry.getKey(), info);
        }
    }

    private void applyColumns(Projection current, ProjectionIndex index,
                              Map<String, Map<String, String>> columnFields, String actor) {
        for (Map.Entry<String, Map<String, String>> entry : columnFields.entrySet()) {
            if (entry.getValue().isEmpty()) {
                continue;
            }
            Row row = index.row(Sheet.COLUMN, entry.getKey());
            if (row == null) {
                continue;
            }
            ColumnTarget target = index.column(row);
            if (target == null) {
                continue;
            }
            ColumnInfoPO stored = columns.findById(entry.getKey()).orElse(null);
            if (stored == null
                || (stored.getTableId() != null && !Objects.equals(stored.getTableId(), target.tableId()))) {
                continue;
            }
            Map<String, String> fields = entry.getValue();
            ColumnInfo patch = new ColumnInfo();
            if (fields.containsKey("description")) {
                patch.setDescription(fields.get("description"));
            }
            if (fields.containsKey("aliases")) {
                patch.setAliases(splitList(fields.get("aliases")));
            }
            patch.setUpdatedBy(actor);
            columnService.updateColumn(current.datasourceId(), target.tableId(), entry.getKey(), patch);
        }
    }

    private void applyValues(Projection current, ProjectionIndex index,
                             Map<String, Map<String, String>> valueFields,
                             List<Map<String, String>> newValues) {
        Map<ColumnTarget, List<ColumnValueService.ValueItem>> itemsByColumn = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, String>> entry : valueFields.entrySet()) {
            Map<String, String> fields = entry.getValue();
            if (!fields.containsKey("synonyms")) {
                continue;
            }
            Row row = index.row(Sheet.VALUE, entry.getKey());
            ColumnTarget target = row == null ? null : index.column(row);
            if (target == null) {
                continue;
            }
            ColumnValuePO stored = values.findById(entry.getKey()).orElse(null);
            if (stored == null
                || (stored.getColumnId() != null && !Objects.equals(stored.getColumnId(), target.columnId()))) {
                continue;
            }
            ColumnValueService.ValueItem item = new ColumnValueService.ValueItem();
            item.setId(stored.getId() == null ? entry.getKey() : stored.getId());
            item.setValue(stored.getValue() == null ? cell(row, "value") : stored.getValue());
            item.setSynonyms(splitList(fields.get("synonyms")));
            itemsByColumn.computeIfAbsent(target, ignored -> new ArrayList<>()).add(item);
        }
        for (Map<String, String> cells : newValues) {
            String table = normalize(cells.get("table"));
            String column = normalize(cells.get("column"));
            String value = cells.get("value");
            if (table.isEmpty() || column.isEmpty() || value == null || value.trim().isEmpty()) {
                continue;
            }
            ColumnTarget target = index.column(
                normalize(cells.get("schema")), table, column);
            if (target == null) {
                continue;
            }
            ColumnValueService.ValueItem item = new ColumnValueService.ValueItem();
            item.setValue(value);
            item.setSynonyms(splitList(cells.get("synonyms")));
            itemsByColumn.computeIfAbsent(target, ignored -> new ArrayList<>()).add(item);
        }
        for (Map.Entry<ColumnTarget, List<ColumnValueService.ValueItem>> entry : itemsByColumn.entrySet()) {
            ColumnTarget target = entry.getKey();
            columnValueService.saveValues(current.datasourceId(), target.tableId(), target.columnId(),
                entry.getValue(), null);
        }
    }

    private void applyTerms(String subjectId, ProjectionIndex index,
                            Map<String, Map<String, String>> termFields,
                            Map<String, Set<String>> termLinkAdditions,
                            List<Map<String, String>> newTerms, String actor) {
        for (Map.Entry<String, Map<String, String>> entry : termFields.entrySet()) {
            Map<String, String> fields = entry.getValue();
            if (fields.isEmpty() || index.row(Sheet.TERM, entry.getKey()) == null) {
                continue;
            }
            Term patch = new Term();
            patch.setAliases(null);
            patch.setRelations(null);
            if (fields.containsKey("description")) {
                patch.setDescription(fields.get("description"));
            }
            if (fields.containsKey("aliases")) {
                patch.setAliases(splitList(fields.get("aliases")));
            }
            patch.setUpdatedBy(actor);
            termService.updateTerm(entry.getKey(), patch);
        }
        for (Map.Entry<String, Set<String>> entry : termLinkAdditions.entrySet()) {
            if (index.row(Sheet.TERM, entry.getKey()) == null) {
                continue;
            }
            linkResolved(index, entry.getKey(), entry.getValue());
        }
        for (Map<String, String> cells : newTerms) {
            String name = cells.get("name");
            if (name == null || name.isBlank()) {
                continue;
            }
            Term term = new Term();
            term.setSubjectId(subjectId);
            term.setName(name);
            term.setDescription(cells.getOrDefault("description", ""));
            term.setAliases(splitList(cells.get("aliases")));
            term.setCreatedBy(actor);
            term.setUpdatedBy(actor);
            Term created = termService.createTerm(term);
            if (created != null && created.getId() != null) {
                linkResolved(index, created.getId(), splitList(cells.get("links")));
            }
        }
    }

    private void linkResolved(ProjectionIndex index, String termId, Iterable<String> links) {
        Set<LinkTarget> targets = new LinkedHashSet<>();
        for (String link : links) {
            LinkTarget target = index.link(link);
            if (target != null) {
                targets.add(target);
            }
        }
        for (LinkTarget target : targets) {
            termService.linkEntity(termId, target.type(), target.tableId(), target.fieldName());
        }
    }

    private void applyMetrics(ProjectionIndex index, Map<String, Map<String, String>> metricFields, String actor) {
        for (Map.Entry<String, Map<String, String>> entry : metricFields.entrySet()) {
            Map<String, String> fields = entry.getValue();
            if (fields.isEmpty() || index.row(Sheet.METRIC, entry.getKey()) == null) {
                continue;
            }
            Metric patch = new Metric();
            patch.setAliases(null);
            patch.setAllowedDimensions(null);
            patch.setDimensionMappings(null);
            patch.setParameters(null);
            patch.setTimeout(null);
            patch.setMaxRows(null);
            patch.setRevision(null);
            if (fields.containsKey("name")) {
                patch.setName(fields.get("name"));
            }
            if (fields.containsKey("description")) {
                patch.setDescription(fields.get("description"));
            }
            if (fields.containsKey("aliases")) {
                patch.setAliases(splitList(fields.get("aliases")));
            }
            if (fields.containsKey("owner")) {
                patch.setOwner(fields.get("owner"));
            }
            patch.setUpdatedBy(actor);
            metricService.updateMetric(entry.getKey(), patch);
        }
    }

    private static void collectLinkAdditions(Map<String, Set<String>> additions, Change change) {
        Set<String> existing = new LinkedHashSet<>(splitList(change.oldValue()));
        for (String link : splitList(change.newValue())) {
            if (existing.add(link)) {
                additions.computeIfAbsent(change.rowId(), ignored -> new LinkedHashSet<>()).add(link);
            }
        }
    }

    private static List<String> splitList(String raw) {
        if (raw == null || raw.isBlank()) {
            return new ArrayList<>();
        }
        Set<String> result = new LinkedHashSet<>();
        for (String part : raw.split("[,，、]")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return new ArrayList<>(result);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    private static String cell(Row row, String field) {
        String value = row.cells().get(field);
        return value == null ? "" : value;
    }

    private static String tableKey(String schema, String table) {
        return schema.isEmpty() ? table : schema + "." + table;
    }

    private record TableKey(String schema, String table) {
    }

    private record TableTarget(String tableId, String schema, String table) {
    }

    private record ColumnKey(String schema, String table, String column) {
    }

    private record ColumnTarget(String tableId, String columnId, String schema, String table, String column) {
    }

    private record LinkTarget(TermRelationType type, String tableId, String fieldName) {
    }

    private static final class ProjectionIndex {

        private final Map<String, Row> rowsByIdentity = new LinkedHashMap<>();
        private final Set<String> duplicateIdentities = new LinkedHashSet<>();
        private final Map<ColumnKey, List<ColumnTarget>> columnsByKey = new LinkedHashMap<>();
        private final Map<String, Set<LinkTarget>> linksByPath = new LinkedHashMap<>();

        private ProjectionIndex(List<Row> rows) {
            if (rows == null) {
                return;
            }
            for (Row row : rows) {
                if (row == null || row.sheet() == null || row.rowId() == null || row.rowId().isBlank()) {
                    continue;
                }
                String identity = identity(row.sheet(), row.rowId());
                if (duplicateIdentities.contains(identity) || rowsByIdentity.containsKey(identity)) {
                    rowsByIdentity.remove(identity);
                    duplicateIdentities.add(identity);
                } else {
                    rowsByIdentity.put(identity, row);
                }
            }
            Map<TableKey, List<TableTarget>> tablesByKey = new LinkedHashMap<>();
            for (Row row : rows) {
                if (row == null || row.sheet() != Sheet.TABLE || row.rowId() == null || row.rowId().isBlank()) {
                    continue;
                }
                String table = normalize(cell(row, "table"));
                if (table.isEmpty()) {
                    continue;
                }
                String schema = normalize(cell(row, "schema"));
                tablesByKey.computeIfAbsent(new TableKey(schema, table), ignored -> new ArrayList<>())
                    .add(new TableTarget(row.rowId(), schema, table));
            }
            for (Map.Entry<TableKey, List<TableTarget>> entry : tablesByKey.entrySet()) {
                if (entry.getValue().size() != 1) {
                    continue;
                }
                TableTarget table = entry.getValue().getFirst();
                String path = tableKey(table.schema(), table.table());
                LinkTarget target = new LinkTarget(TermRelationType.TABLE, table.tableId(), null);
                addLink(path, target);
                if (table.schema().isEmpty()) {
                    addLink("." + path, target);
                }
            }
            for (Row row : rows) {
                if (row == null || row.sheet() != Sheet.COLUMN || row.rowId() == null || row.rowId().isBlank()) {
                    continue;
                }
                String column = normalize(cell(row, "column"));
                String table = normalize(cell(row, "table"));
                String schema = normalize(cell(row, "schema"));
                if (column.isEmpty() || table.isEmpty()) {
                    continue;
                }
                List<TableTarget> tablesForKey = tablesByKey.get(new TableKey(schema, table));
                if (tablesForKey == null || tablesForKey.size() != 1) {
                    continue;
                }
                TableTarget tableTarget = tablesForKey.getFirst();
                ColumnTarget target = new ColumnTarget(
                    tableTarget.tableId(), row.rowId(), schema, table, column);
                ColumnKey key = new ColumnKey(schema, table, column);
                columnsByKey.computeIfAbsent(key, ignored -> new ArrayList<>()).add(target);
                LinkTarget link = new LinkTarget(
                    TermRelationType.FIELD, tableTarget.tableId(), column);
                String path = tableKey(schema, table) + "." + column;
                addLink(path, link);
                if (schema.isEmpty()) {
                    addLink("." + path, link);
                }
            }
        }

        private Row row(Sheet sheet, String rowId) {
            if (sheet == null || rowId == null) {
                return null;
            }
            return rowsByIdentity.get(identity(sheet, rowId));
        }

        private ColumnTarget column(Row row) {
            if (row == null) {
                return null;
            }
            return column(normalize(cell(row, "schema")), normalize(cell(row, "table")),
                normalize(cell(row, "column")));
        }

        private ColumnTarget column(String schema, String table, String column) {
            List<ColumnTarget> matches = columnsByKey.get(new ColumnKey(schema, table, column));
            return matches == null || matches.size() != 1 ? null : matches.getFirst();
        }

        private LinkTarget link(String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            Set<LinkTarget> targets = linksByPath.get(raw.trim());
            return targets == null || targets.size() != 1 ? null : targets.iterator().next();
        }

        private void addLink(String path, LinkTarget target) {
            linksByPath.computeIfAbsent(path, ignored -> new LinkedHashSet<>()).add(target);
        }

        private static String identity(Sheet sheet, String rowId) {
            return sheet.name() + '\u0000' + rowId;
        }
    }
}
