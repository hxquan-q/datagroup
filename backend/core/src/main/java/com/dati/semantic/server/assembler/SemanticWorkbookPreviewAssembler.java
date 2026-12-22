package com.dati.semantic.server.assembler;

import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Change;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.ChangeKind;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Plan;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Reason;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Skip;
import com.dati.semantic.server.pojo.SemanticWorkbookPreview;
import com.dati.semantic.server.pojo.SemanticWorkbookPreview.NewMetricRequest;
import com.dati.semantic.server.pojo.SemanticWorkbookPreview.RowPreview;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Converts a semantic workbook plan and its uploaded rows into the deterministic preview response consumed by
 * the workbook panel. It performs no persistence, authorization or token generation.
 */
@Component
public class SemanticWorkbookPreviewAssembler {

    public SemanticWorkbookPreview toPreview(String previewToken, List<Row> uploadedRows,
                                             SemanticWorkbookPlanner.Plan plan, List<String> warnings) {
        List<Row> uploaded = uploadedRows == null ? List.of() : uploadedRows;
        Plan effectivePlan = plan == null ? new Plan(List.of(), List.of()) : plan;
        Map<String, Row> uploadedByKey = indexUploaded(uploaded);
        List<PreviewEntry> entries = new ArrayList<>();
        Set<RowPreview> seenRows = new HashSet<>();
        Set<String> consumed = new HashSet<>();
        List<NewMetricRequest> metricRequests = new ArrayList<>();
        Set<NewMetricRequest> seenRequests = new HashSet<>();

        for (Change change : effectivePlan.changes()) {
            if (change == null || change.sheet() == null) {
                continue;
            }
            String key = rowKey(change.sheet(), change.rowId(), change.rowNumber());
            consumed.add(key);
            if (change.kind() == ChangeKind.METRIC_REQUIREMENT) {
                NewMetricRequest request = metricRequest(change);
                if (seenRequests.add(request)) {
                    metricRequests.add(request);
                }
                continue;
            }
            RowPreview previewRow = switch (change.kind()) {
                case FIELD -> new RowPreview(change.sheet().name(), change.rowNumber(),
                    objectName(change.sheet(), change.naturalKey(), uploadedByKey.get(key)),
                    "UPDATE", change.field(), change.oldValue(), change.newValue(), null);
                case NEW_VALUE, NEW_TERM -> new RowPreview(change.sheet().name(), change.rowNumber(),
                    objectName(change.sheet(), change.naturalKey(), uploadedByKey.get(key)),
                    "CREATE", null, null, businessSummary(change.sheet(), change.cells()), null);
                case METRIC_REQUIREMENT -> null;
            };
            addEntry(entries, seenRows, previewRow, change.sheet());
        }

        for (Skip skip : effectivePlan.skips()) {
            if (skip == null || skip.sheet() == null) {
                continue;
            }
            String key = rowKey(skip.sheet(), skip.rowId(), skip.rowNumber());
            consumed.add(key);
            RowPreview previewRow = new RowPreview(skip.sheet().name(), skip.rowNumber(),
                objectName(skip.sheet(), skip.naturalKey(), uploadedByKey.get(key)),
                skip.reason() == Reason.CONFLICT ? "CONFLICT" : "SKIP",
                skip.field(), skip.oldValue(), skip.newValue(),
                skip.reason() == null ? null : skip.reason().name());
            addEntry(entries, seenRows, previewRow, skip.sheet());
        }

        Set<String> unchangedSeen = new HashSet<>();
        for (Row row : uploaded) {
            if (row == null || row.sheet() == null) {
                continue;
            }
            String key = rowKey(row.sheet(), row.rowId(), row.rowNumber());
            if (consumed.contains(key)) {
                continue;
            }
            String unchangedKey = row.sheet().name() + '\u0000' + row.rowNumber();
            if (!unchangedSeen.add(unchangedKey)) {
                continue;
            }
            RowPreview previewRow = new RowPreview(row.sheet().name(), row.rowNumber(),
                objectName(row.sheet(), null, row), "UNCHANGED", null, null, null, null);
            addEntry(entries, seenRows, previewRow, row.sheet());
        }

        entries.sort(Comparator.comparingInt(PreviewEntry::sheetOrder)
            .thenComparingInt(entry -> entry.row().rowNumber())
            .thenComparingInt(PreviewEntry::sequence));
        List<RowPreview> rows = entries.stream().map(PreviewEntry::row).toList();
        List<String> normalizedWarnings = warnings == null ? List.of()
            : warnings.stream().filter(Objects::nonNull).toList();
        return new SemanticWorkbookPreview(previewToken, rows, normalizedWarnings, metricRequests);
    }

    private static Map<String, Row> indexUploaded(List<Row> uploaded) {
        Map<String, Row> indexed = new HashMap<>();
        for (Row row : uploaded) {
            if (row != null && row.sheet() != null) {
                indexed.putIfAbsent(rowKey(row.sheet(), row.rowId(), row.rowNumber()), row);
            }
        }
        return indexed;
    }

    private static void addEntry(List<PreviewEntry> entries, Set<RowPreview> seenRows,
                                 RowPreview row, Sheet sheet) {
        if (row != null && seenRows.add(row)) {
            entries.add(new PreviewEntry(row, sheetOrder(sheet), entries.size()));
        }
    }

    private static NewMetricRequest metricRequest(Change change) {
        Map<String, String> cells = change.cells() == null ? Map.of() : change.cells();
        return new NewMetricRequest(
            firstNonBlank(text(cells.get("code")), change.naturalKey()),
            firstNonBlank(text(cells.get("name")), ""),
            blankToNull(cells.get("description")));
    }

    private static String objectName(Sheet sheet, String naturalKey, Row uploadedRow) {
        if (naturalKey != null && !naturalKey.isBlank()) {
            return naturalKey;
        }
        if (uploadedRow == null) {
            return "";
        }
        Map<String, String> cells = uploadedRow.cells() == null ? Map.of() : uploadedRow.cells();
        return switch (sheet) {
            case TABLE -> joinNonBlank(text(cells.get("schema")), text(cells.get("table")));
            case COLUMN -> joinNonBlank(text(cells.get("schema")), text(cells.get("table")),
                text(cells.get("column")));
            case VALUE -> {
                String base = joinNonBlank(text(cells.get("schema")), text(cells.get("table")),
                    text(cells.get("column")));
                String value = text(cells.get("value"));
                yield base.isEmpty() ? Objects.toString(value, "")
                    : value == null ? base : base + "=" + value;
            }
            case TERM -> Objects.toString(text(cells.get("name")), "");
            case METRIC -> firstNonBlank(text(cells.get("code")), text(cells.get("name")));
        };
    }

    private static String businessSummary(Sheet sheet, Map<String, String> cells) {
        if (cells == null || cells.isEmpty()) {
            return null;
        }
        List<String> fields = switch (sheet) {
            case VALUE -> List.of("value", "synonyms");
            case TERM -> List.of("description", "aliases", "links");
            default -> List.of();
        };
        List<String> parts = new ArrayList<>();
        for (String field : fields) {
            String value = cells.get(field);
            if (value != null && !value.isBlank()) {
                parts.add(field + "=" + value);
            }
        }
        return parts.isEmpty() ? null : String.join("; ", parts);
    }

    private static String rowKey(Sheet sheet, String rowId, int rowNumber) {
        String normalizedId = rowId == null ? "" : rowId.trim();
        return sheet.name() + '\u0000' + (normalizedId.isEmpty()
            ? "\u0001" + rowNumber : "\u0002" + normalizedId);
    }

    private static int sheetOrder(Sheet sheet) {
        return switch (sheet) {
            case TABLE -> 0;
            case COLUMN -> 1;
            case VALUE -> 2;
            case TERM -> 3;
            case METRIC -> 4;
        };
    }

    private static String joinNonBlank(String... parts) {
        List<String> values = new ArrayList<>();
        for (String part : parts) {
            if (part != null && !part.isBlank()) {
                values.add(part);
            }
        }
        return String.join(".", values);
    }

    private static String text(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String firstNonBlank(String first, String second) {
        String primary = text(first);
        if (primary != null) {
            return primary;
        }
        String fallback = text(second);
        return fallback == null ? "" : fallback;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private record PreviewEntry(RowPreview row, int sheetOrder, int sequence) {
    }
}
