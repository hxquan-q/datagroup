package com.dati.semantic.domain.service;

import com.dati.semantic.domain.model.SemanticWorkbook;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import com.dati.semantic.domain.service.SemanticWorkbookBaseline.Baseline;
import com.dati.semantic.domain.service.SemanticWorkbookBaseline.BaselineException;
import com.dati.semantic.domain.service.SemanticWorkbookBaseline.RowBaseline;

import javax.crypto.SecretKey;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.dati.semantic.domain.service.SemanticWorkbookBaseline.allowedFields;
import static com.dati.semantic.domain.service.SemanticWorkbookBaseline.cellText;
import static com.dati.semantic.domain.service.SemanticWorkbookBaseline.naturalKey;
import static com.dati.semantic.domain.service.SemanticWorkbookBaseline.rowIdentity;

/**
 * Plans per-field changes from a read-back semantic workbook without writing anything. Rows are matched by
 * stable identity; editable fields use a three-way merge between the signed baseline, current rows and Excel.
 */
public final class SemanticWorkbookPlanner {

    private static final String CLEAR = "[CLEAR]";

    private SemanticWorkbookPlanner() {
    }

    public enum Reason {
        AMBIGUOUS_ROW,
        AMBIGUOUS_MATCH,
        UNKNOWN_ROW,
        ROW_MISSING,
        KEY_CHANGED,
        INVALID_ROW,
        UNKNOWN_FIELD,
        NEW_ROW_NOT_ALLOWED,
        BLANK_KEY,
        DUPLICATE_KEY,
        TARGET_COLUMN_NOT_FOUND,
        LINK_TARGET_NOT_FOUND,
        LINK_REMOVAL_NOT_ALLOWED,
        READ_ONLY_FIELD,
        CLEAR_NOT_ALLOWED,
        INVALID_LINK,
        CONFLICT,
        ROW_DELETED_IGNORED,
        NOT_PERMITTED
    }

    public enum ChangeKind {
        FIELD,
        NEW_VALUE,
        NEW_TERM,
        METRIC_REQUIREMENT
    }

    public record Change(ChangeKind kind, Sheet sheet, int rowNumber, String rowId, String naturalKey,
                         String field, String oldValue, String newValue, Map<String, String> cells) {
        public Change {
            cells = cells == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(cells));
        }
    }

    public record Skip(Sheet sheet, int rowNumber, String rowId, String naturalKey, String field,
                       Reason reason, String oldValue, String newValue) {
    }

    public record Plan(List<Change> changes, List<Skip> skips) {
        public Plan {
            changes = changes == null ? List.of() : List.copyOf(changes);
            skips = skips == null ? List.of() : List.copyOf(skips);
        }
    }

    public static Plan plan(List<Row> current, SemanticWorkbook readback, String subjectId,
                            String datasourceId, SecretKey key) {
        Baseline baseline = SemanticWorkbookBaseline.verify(readback, subjectId, datasourceId, key);
        return plan(current, readback, baseline);
    }

    public static Plan plan(List<Row> current, SemanticWorkbook readback, Baseline baseline) {
        if (readback == null) {
            throw new BaselineException(SemanticWorkbookBaseline.Reason.MISSING, "Workbook metadata is missing");
        }
        if (baseline == null) {
            throw new BaselineException(SemanticWorkbookBaseline.Reason.MISSING, "Workbook baseline is missing");
        }
        return new Run(current, readback.rows(), baseline).run();
    }

    private static final class Run {

        private final List<Row> currentRows;
        private final List<Row> readbackRows;
        private final Baseline baseline;
        private final List<Change> changes = new ArrayList<>();
        private final List<Skip> skips = new ArrayList<>();
        private final Map<String, RowBaseline> baselineById = new HashMap<>();
        private final Map<String, List<Row>> currentById = new HashMap<>();
        private final Map<String, Row> currentByNaturalKey = new HashMap<>();
        private final Map<String, Integer> workbookIdentityCounts = new HashMap<>();
        private final Map<String, Integer> newKeyCounts = new HashMap<>();
        private final Map<String, Integer> baselineNaturalKeyCounts = new HashMap<>();
        private final Map<String, Integer> currentNaturalKeyCounts = new HashMap<>();
        private final Map<String, Integer> workbookNaturalKeyCounts = new HashMap<>();
        private final Set<String> workbookIdentities = new HashSet<>();
        private final Map<Sheet, Set<String>> existingKeys = new HashMap<>();
        private final Map<Sheet, Set<String>> baselineKeys = new HashMap<>();
        private final Map<String, Integer> currentTableCounts = new HashMap<>();
        private final Map<String, Integer> currentColumnCounts = new HashMap<>();

        Run(List<Row> current, List<Row> readbackRows, Baseline baseline) {
            this.currentRows = current == null ? List.of() : current;
            this.readbackRows = readbackRows == null ? List.of() : readbackRows;
            this.baseline = baseline;
            indexBaseline();
            indexCurrent();
            indexReadback();
        }

        Plan run() {
            for (Row row : readbackRows) {
                planRow(row);
            }
            reportDeletedBaselineRows();
            return new Plan(changes, skips);
        }

        private void indexBaseline() {
            for (RowBaseline row : baseline.rows()) {
                baselineById.put(rowIdentity(row.sheet(), row.rowId()), row);
                baselineNaturalKeyCounts.merge(rowIdentity(row.sheet(), row.naturalKey()), 1, Integer::sum);
                existingKeys.computeIfAbsent(row.sheet(), key -> new HashSet<>()).add(row.naturalKey());
                baselineKeys.computeIfAbsent(row.sheet(), key -> new HashSet<>()).add(row.naturalKey());
            }
        }

        private void indexCurrent() {
            for (Row row : currentRows) {
                if (row == null || row.sheet() == null) {
                    continue;
                }
                String rowId = row.rowId() == null ? "" : row.rowId().trim();
                if (!rowId.isEmpty()) {
                    currentById.computeIfAbsent(rowIdentity(row.sheet(), rowId),
                        key -> new ArrayList<>()).add(row);
                }
                String naturalKey = naturalKey(row.sheet(), row.cells());
                if (naturalKey == null) {
                    continue;
                }
                existingKeys.computeIfAbsent(row.sheet(), key -> new HashSet<>()).add(naturalKey);
                String identity = rowIdentity(row.sheet(), naturalKey);
                int count = currentNaturalKeyCounts.merge(identity, 1, Integer::sum);
                if (count == 1) {
                    currentByNaturalKey.put(identity, row);
                } else {
                    currentByNaturalKey.remove(identity);
                }
                if (row.sheet() == Sheet.TABLE) {
                    currentTableCounts.merge(naturalKey, 1, Integer::sum);
                } else if (row.sheet() == Sheet.COLUMN) {
                    currentColumnCounts.merge(naturalKey, 1, Integer::sum);
                }
            }
        }

        private void indexReadback() {
            for (Row row : readbackRows) {
                if (row == null || row.sheet() == null) {
                    continue;
                }
                String rowId = row.rowId() == null ? "" : row.rowId().trim();
                if (!rowId.isEmpty()) {
                    String identity = rowIdentity(row.sheet(), rowId);
                    workbookIdentities.add(identity);
                    workbookIdentityCounts.merge(identity, 1, Integer::sum);
                }
                String naturalKey = naturalKey(row.sheet(), row.cells());
                if (naturalKey != null) {
                    if (!rowId.isEmpty()) {
                        workbookNaturalKeyCounts.merge(rowIdentity(row.sheet(), naturalKey), 1, Integer::sum);
                    } else if (isNewRowSheet(row.sheet())) {
                        newKeyCounts.merge(rowIdentity(row.sheet(), naturalKey), 1, Integer::sum);
                    }
                }
            }
        }

        private void planRow(Row row) {
            if (row == null || row.sheet() == null) {
                skips.add(new Skip(row == null ? null : row.sheet(), row == null ? 0 : row.rowNumber(),
                    row == null ? null : row.rowId(), null, null, Reason.INVALID_ROW, null, null));
                return;
            }
            int rowNumber = row.rowNumber();
            String rowId = row.rowId() == null ? "" : row.rowId().trim();
            Map<String, String> cells = row.cells() == null ? Map.of() : row.cells();
            if (rowId.isEmpty()) {
                planNewRow(row.sheet(), rowNumber, cells);
                return;
            }
            String identity = rowIdentity(row.sheet(), rowId);
            if (workbookIdentityCounts.getOrDefault(identity, 0) > 1) {
                skipRow(row.sheet(), rowNumber, rowId, naturalKey(row.sheet(), cells),
                    Reason.AMBIGUOUS_ROW, null, null);
                return;
            }
            if (hasUnknownFields(row.sheet(), rowNumber, rowId, cells)) {
                return;
            }
            RowBaseline baselineRow = baselineById.get(identity);
            if (baselineRow == null) {
                skipRow(row.sheet(), rowNumber, rowId, naturalKey(row.sheet(), cells),
                    Reason.UNKNOWN_ROW, null, naturalKey(row.sheet(), cells));
                return;
            }
            List<Row> matches = currentById.getOrDefault(identity, List.of());
            if (matches.isEmpty()) {
                skipRow(row.sheet(), rowNumber, rowId, baselineRow.naturalKey(),
                    Reason.ROW_MISSING, baselineRow.naturalKey(), naturalKey(row.sheet(), cells));
                return;
            }
            if (matches.size() > 1) {
                skipRow(row.sheet(), rowNumber, rowId, baselineRow.naturalKey(),
                    Reason.AMBIGUOUS_ROW, null, null);
                return;
            }
            Row currentRow = matches.getFirst();
            String baselineKey = baselineRow.naturalKey();
            String currentKey = naturalKey(row.sheet(), currentRow.cells());
            String editedKey = naturalKey(row.sheet(), cells);
            if (editedKey == null || !editedKey.equals(baselineKey) || !baselineKey.equals(currentKey)) {
                skipRow(row.sheet(), rowNumber, rowId, baselineKey, Reason.KEY_CHANGED,
                    currentKey == null ? baselineKey : currentKey, editedKey);
                return;
            }
            if (isAmbiguousNaturalKey(row.sheet(), baselineKey)) {
                skipRow(row.sheet(), rowNumber, rowId, baselineKey, Reason.AMBIGUOUS_MATCH, null, null);
                return;
            }
            mergeExisting(row.sheet(), rowNumber, rowId, baselineKey, cells,
                baselineRow.cells() == null ? Map.of() : baselineRow.cells(),
                currentRow.cells() == null ? Map.of() : currentRow.cells());
        }

        private void mergeExisting(Sheet sheet, int rowNumber, String rowId, String key,
                                   Map<String, String> editedCells, Map<String, String> baselineCells,
                                   Map<String, String> currentCells) {
            for (String field : allowedFields(sheet)) {
                String raw = editedCells.get(field);
                if (isBlank(raw)) {
                    continue;
                }
                if (!editableFields(sheet).contains(field)) {
                    String currentValue = canonicalValue(field, currentCells.get(field));
                    String baselineValue = canonicalValue(field, baselineCells.get(field));
                    String editedValue = isClear(raw) ? "" : canonicalValue(field, raw);
                    if (editedValue.equals(currentValue) || editedValue.equals(baselineValue)) {
                        continue;
                    }
                    skips.add(new Skip(sheet, rowNumber, rowId, key, field, Reason.READ_ONLY_FIELD,
                        currentValue, editedValue));
                    continue;
                }
                if ("links".equals(field)) {
                    mergeLinks(sheet, rowNumber, rowId, key, raw, baselineCells, currentCells);
                    continue;
                }
                boolean clear = isClear(raw);
                String editedValue = clear ? "" : canonicalValue(field, raw);
                if (!clear && isListField(field) && editedValue.isEmpty()) {
                    continue;
                }
                String currentValue = canonicalValue(field, currentCells.get(field));
                String baselineValue = canonicalValue(field, baselineCells.get(field));
                if (editedValue.equals(currentValue) || editedValue.equals(baselineValue)) {
                    continue;
                }
                if (clear && !clearableFields(sheet).contains(field)) {
                    skips.add(new Skip(sheet, rowNumber, rowId, key, field, Reason.CLEAR_NOT_ALLOWED,
                        currentValue, editedValue));
                    continue;
                }
                if (currentValue.equals(baselineValue)) {
                    changes.add(new Change(ChangeKind.FIELD, sheet, rowNumber, rowId, key, field,
                        currentValue, editedValue, Map.of()));
                } else {
                    skips.add(new Skip(sheet, rowNumber, rowId, key, field, Reason.CONFLICT,
                        currentValue, editedValue));
                }
            }
        }

        private void mergeLinks(Sheet sheet, int rowNumber, String rowId, String key, String raw,
                                Map<String, String> baselineCells, Map<String, String> currentCells) {
            String currentValue = canonicalValue("links", currentCells.get("links"));
            String baselineValue = canonicalValue("links", baselineCells.get("links"));
            if (isClear(raw)) {
                skips.add(new Skip(sheet, rowNumber, rowId, key, "links", Reason.CLEAR_NOT_ALLOWED,
                    currentValue, ""));
                return;
            }
            String editedValue = canonicalValue("links", raw);
            if (editedValue.isEmpty()) {
                return;
            }
            List<String> currentLinks = splitLinks(currentValue);
            List<String> baselineLinks = splitLinks(baselineValue);
            List<String> editedLinks = splitLinks(editedValue);
            List<String> additions = new ArrayList<>();
            for (String link : editedLinks) {
                if (baselineLinks.contains(link) || currentLinks.contains(link)) {
                    continue;
                }
                LinkStatus status = resolveLink(link);
                if (status == LinkStatus.OK) {
                    additions.add(link);
                } else {
                    skips.add(new Skip(sheet, rowNumber, rowId, key, "links", reasonFor(status),
                        currentValue, link));
                }
            }
            if (!additions.isEmpty()) {
                LinkedHashSet<String> merged = new LinkedHashSet<>(currentLinks);
                merged.addAll(additions);
                String newValue = String.join(",", merged);
                if (!newValue.equals(currentValue)) {
                    changes.add(new Change(ChangeKind.FIELD, sheet, rowNumber, rowId, key, "links",
                        currentValue, newValue, Map.of()));
                }
            }
            List<String> removed = baselineLinks.stream()
                .filter(link -> !editedLinks.contains(link))
                .toList();
            if (!removed.isEmpty()) {
                skips.add(new Skip(sheet, rowNumber, rowId, key, "links", Reason.LINK_REMOVAL_NOT_ALLOWED,
                    currentValue, editedValue));
            }
        }

        private void planNewRow(Sheet sheet, int rowNumber, Map<String, String> cells) {
            if (hasUnknownFields(sheet, rowNumber, "", cells)) {
                return;
            }
            String key = naturalKey(sheet, cells);
            if (!isNewRowSheet(sheet)) {
                skipRow(sheet, rowNumber, "", key, Reason.NEW_ROW_NOT_ALLOWED, null, key);
                return;
            }
            for (String field : allowedFields(sheet)) {
                String raw = cells.get(field);
                if (!isBlank(raw) && isClear(raw)) {
                    skips.add(new Skip(sheet, rowNumber, "", key, field, Reason.CLEAR_NOT_ALLOWED, null, ""));
                    return;
                }
            }
            if (key == null) {
                skipRow(sheet, rowNumber, "", null, Reason.BLANK_KEY, null, null);
                return;
            }
            if (newKeyCounts.getOrDefault(rowIdentity(sheet, key), 0) > 1) {
                skipRow(sheet, rowNumber, "", key, Reason.DUPLICATE_KEY, null, key);
                return;
            }
            Map<String, String> canonicalCells = new LinkedHashMap<>();
            for (String field : allowedFields(sheet)) {
                String raw = cells.get(field);
                if (isBlank(raw)) {
                    continue;
                }
                String value = canonicalValue(field, raw);
                if (!value.isEmpty()) {
                    canonicalCells.put(field, value);
                }
            }
            if (sheet == Sheet.TERM && isAlreadyAppliedNewRow(sheet, key, cells)) {
                return;
            }
            if (sheet == Sheet.TERM && canonicalCells.containsKey("links")) {
                String linksValue = canonicalCells.get("links");
                List<String> validLinks = new ArrayList<>();
                for (String link : splitLinks(linksValue)) {
                    LinkStatus status = resolveLink(link);
                    if (status == LinkStatus.OK) {
                        validLinks.add(link);
                    } else {
                        skips.add(new Skip(sheet, rowNumber, "", key, "links", reasonFor(status), null, link));
                    }
                }
                if (validLinks.isEmpty()) {
                    canonicalCells.remove("links");
                } else {
                    canonicalCells.put("links", String.join(",", validLinks));
                }
            }
            Set<String> existing = existingKeys.getOrDefault(sheet, Set.of());
            if (sheet == Sheet.VALUE) {
                String columnKey = naturalKey(Sheet.COLUMN, cells);
                int columnCount = columnKey == null ? 0 : currentColumnCounts.getOrDefault(columnKey, 0);
                if (columnCount == 0) {
                    skipRow(sheet, rowNumber, "", key, Reason.TARGET_COLUMN_NOT_FOUND, null, key);
                    return;
                }
                if (columnCount > 1) {
                    skipRow(sheet, rowNumber, "", key, Reason.DUPLICATE_KEY, null, key);
                    return;
                }
                if (isAlreadyAppliedNewRow(sheet, key, cells)) {
                    return;
                }
                if (existing.contains(key)) {
                    skipRow(sheet, rowNumber, "", key, Reason.DUPLICATE_KEY, null, key);
                    return;
                }
                changes.add(new Change(ChangeKind.NEW_VALUE, sheet, rowNumber, "", key, null,
                    null, null, canonicalCells));
                return;
            }
            if (sheet == Sheet.TERM) {
                if (existing.contains(key)) {
                    skipRow(sheet, rowNumber, "", key, Reason.DUPLICATE_KEY, null, key);
                    return;
                }
                changes.add(new Change(ChangeKind.NEW_TERM, sheet, rowNumber, "", key, null,
                    null, null, canonicalCells));
                return;
            }
            if (cellText(cells, "name") == null) {
                skips.add(new Skip(sheet, rowNumber, "", key, "name", Reason.BLANK_KEY, null, null));
                return;
            }
            if (existing.contains(key)) {
                skipRow(sheet, rowNumber, "", key, Reason.DUPLICATE_KEY, null, key);
                return;
            }
            changes.add(new Change(ChangeKind.METRIC_REQUIREMENT, sheet, rowNumber, "", key, null,
                null, null, canonicalCells));
        }

        private boolean isAlreadyAppliedNewRow(Sheet sheet, String key, Map<String, String> cells) {
            if (sheet != Sheet.VALUE && sheet != Sheet.TERM) {
                return false;
            }
            if (baselineKeys.getOrDefault(sheet, Set.of()).contains(key)) {
                return false;
            }
            String identity = rowIdentity(sheet, key);
            if (currentNaturalKeyCounts.getOrDefault(identity, 0) != 1) {
                return false;
            }
            Row currentRow = currentByNaturalKey.get(identity);
            if (currentRow == null) {
                return false;
            }
            Map<String, String> currentCells = currentRow.cells() == null ? Map.of() : currentRow.cells();
            for (String field : allowedFields(sheet)) {
                if (!normalizeForMatch(field, cells.get(field))
                    .equals(normalizeForMatch(field, currentCells.get(field)))) {
                    return false;
                }
            }
            return true;
        }

        private boolean hasUnknownFields(Sheet sheet, int rowNumber, String rowId, Map<String, String> cells) {
            List<String> allowed = allowedFields(sheet);
            boolean unknown = false;
            String key = naturalKey(sheet, cells);
            for (Map.Entry<String, String> cell : cells.entrySet()) {
                if (cell.getKey() == null || !allowed.contains(cell.getKey())) {
                    skips.add(new Skip(sheet, rowNumber, rowId, key, cell.getKey(), Reason.UNKNOWN_FIELD,
                        null, cell.getValue()));
                    unknown = true;
                }
            }
            return unknown;
        }

        private void reportDeletedBaselineRows() {
            for (RowBaseline row : baseline.rows()) {
                String identity = rowIdentity(row.sheet(), row.rowId());
                if (workbookIdentities.contains(identity)) {
                    continue;
                }
                List<Row> matches = currentById.getOrDefault(identity, List.of());
                int rowNumber = matches.size() == 1 ? matches.getFirst().rowNumber() : 0;
                skips.add(new Skip(row.sheet(), rowNumber, row.rowId(), row.naturalKey(), null,
                    Reason.ROW_DELETED_IGNORED, row.naturalKey(), null));
            }
        }

        private void skipRow(Sheet sheet, int rowNumber, String rowId, String key, Reason reason,
                             String oldValue, String newValue) {
            skips.add(new Skip(sheet, rowNumber, rowId, key, null, reason, oldValue, newValue));
        }

        private boolean isAmbiguousNaturalKey(Sheet sheet, String key) {
            String identity = rowIdentity(sheet, key);
            return baselineNaturalKeyCounts.getOrDefault(identity, 0) > 1
                || currentNaturalKeyCounts.getOrDefault(identity, 0) > 1
                || workbookNaturalKeyCounts.getOrDefault(identity, 0) > 1;
        }

        private LinkStatus resolveLink(String link) {
            if (link == null || link.isBlank()) {
                return LinkStatus.INVALID;
            }
            String[] parts = link.split("\\.", -1);
            int candidates;
            if (parts.length == 1) {
                if (parts[0].isBlank()) {
                    return LinkStatus.INVALID;
                }
                candidates = currentTableCounts.getOrDefault(parts[0], 0);
            } else if (parts.length == 2) {
                if (parts[0].isEmpty()) {
                    if (parts[1].isBlank()) {
                        return LinkStatus.INVALID;
                    }
                    candidates = currentTableCounts.getOrDefault(parts[1], 0);
                } else if (parts[1].isBlank()) {
                    return LinkStatus.INVALID;
                } else {
                    String key = parts[0] + "." + parts[1];
                    candidates = currentTableCounts.getOrDefault(key, 0)
                        + currentColumnCounts.getOrDefault(key, 0);
                }
            } else if (parts.length == 3) {
                if (parts[0].isEmpty()) {
                    if (parts[1].isBlank() || parts[2].isBlank()) {
                        return LinkStatus.INVALID;
                    }
                    candidates = currentColumnCounts.getOrDefault(parts[1] + "." + parts[2], 0);
                } else {
                    if (parts[1].isBlank() || parts[2].isBlank()) {
                        return LinkStatus.INVALID;
                    }
                    candidates = currentColumnCounts.getOrDefault(link, 0);
                }
            } else {
                return LinkStatus.INVALID;
            }
            if (candidates == 0) {
                return LinkStatus.MISSING;
            }
            return candidates > 1 ? LinkStatus.AMBIGUOUS : LinkStatus.OK;
        }

        private static Reason reasonFor(LinkStatus status) {
            return switch (status) {
                case INVALID -> Reason.INVALID_LINK;
                case MISSING -> Reason.LINK_TARGET_NOT_FOUND;
                case AMBIGUOUS -> Reason.AMBIGUOUS_MATCH;
                case OK -> throw new IllegalArgumentException("Resolved link has no skip reason");
            };
        }

        private enum LinkStatus {
            OK,
            INVALID,
            MISSING,
            AMBIGUOUS
        }
    }

    private static boolean isNewRowSheet(Sheet sheet) {
        return sheet == Sheet.VALUE || sheet == Sheet.TERM || sheet == Sheet.METRIC;
    }

    private static List<String> editableFields(Sheet sheet) {
        return switch (sheet) {
            case TABLE -> List.of("description", "aliases");
            case COLUMN -> List.of("description", "aliases");
            case VALUE -> List.of("synonyms");
            case TERM -> List.of("description", "aliases", "links");
            case METRIC -> List.of("name", "description", "aliases", "owner");
        };
    }

    private static List<String> clearableFields(Sheet sheet) {
        return switch (sheet) {
            case TABLE -> List.of("description", "aliases");
            case COLUMN -> List.of("description", "aliases");
            case VALUE -> List.of("synonyms");
            case TERM -> List.of("description", "aliases");
            case METRIC -> List.of("description", "aliases", "owner");
        };
    }

    private static boolean isBlank(String raw) {
        return raw == null || raw.trim().isEmpty();
    }

    private static boolean isClear(String raw) {
        return raw != null && raw.trim().equals(CLEAR);
    }

    private static String canonicalValue(String field, String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (isListField(field)) {
            return String.join(",", splitList(trimmed));
        }
        if ("extract_value_enabled".equals(field)) {
            if (trimmed.equalsIgnoreCase("true")) {
                return "true";
            }
            if (trimmed.equalsIgnoreCase("false")) {
                return "false";
            }
        }
        return trimmed;
    }

    private static boolean isListField(String field) {
        return "aliases".equals(field) || "synonyms".equals(field) || "links".equals(field);
    }

    private static String normalizeForMatch(String field, String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (isListField(field)) {
            return String.join(",", splitList(trimmed).stream().sorted().toList());
        }
        return canonicalValue(field, trimmed);
    }

    /** Trimmed, distinct entries of a list cell separated by commas (either width) or enumeration commas. */
    static List<String> splitList(String raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String part : raw.split("[,，、]")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return new ArrayList<>(result);
    }

    private static List<String> splitLinks(String canonical) {
        return splitList(canonical);
    }

}
