package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.model.ColumnInfo;
import com.dati.datasource.domain.model.TableInfo;
import com.dati.datasource.domain.service.ColumnService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.service.AssistantDictionaryParser.DictionaryRow;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.po.SubjectTablePO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Semantic configuration assistant: turns table schemas plus an optional field
 * dictionary into reviewable draft items, and applies confirmed items through the
 * existing domain services. Preview is read-only; nothing is persisted until the
 * user applies an item.
 */
@Slf4j
@Service
public class SemanticAssistantService {

    /** One reviewable draft item. Values are simple maps so the wire format stays flexible. */
    public record DraftItem(String type, String targetKey, Map<String, Object> target,
                            String field, String currentValue, String suggestedValue,
                            String evidence, String question, String status, List<String> issues) {
    }

    /** A dictionary row that has no certain target column, with the reason to show the user. */
    public record UnmatchedRow(String sheet, int rowNumber, String tableName, String columnName, Reason reason) {
        public enum Reason { NAME_MISSING, TABLE_NOT_FOUND, COLUMN_NOT_FOUND, COLUMN_AMBIGUOUS }
    }

    /** Draft items plus the dictionary rows that match no column by name. */
    public record DictionaryPreview(List<DraftItem> items, List<UnmatchedRow> unmatchedRows) {
    }

    private final SubjectTableDAO subjectTableDAO;
    private final TableInfoDAO tableInfoDAO;
    private final ColumnInfoDAO columnInfoDAO;
    private final ColumnService columnService;
    private final AssistantDictionaryParser dictionaryParser;
    private final AssistantLlmClient llmClient;
    private final PermissionService permissionService;

    public SemanticAssistantService(SubjectTableDAO subjectTableDAO, TableInfoDAO tableInfoDAO,
                                    ColumnInfoDAO columnInfoDAO, ColumnService columnService,
                                    AssistantDictionaryParser dictionaryParser, AssistantLlmClient llmClient,
                                    PermissionService permissionService) {
        this.subjectTableDAO = subjectTableDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.columnInfoDAO = columnInfoDAO;
        this.columnService = columnService;
        this.dictionaryParser = dictionaryParser;
        this.llmClient = llmClient;
        this.permissionService = permissionService;
    }

    private record ColumnRef(ColumnInfoPO po, TableInfoPO table) {
        String key() {
            return table.getName() + "." + po.getName();
        }
    }

    /**
     * Subject columns keyed by "table.column", with the names of the subject's tables, all lowercased.
     * Keys shared by more than one physical column are ambiguous and left out of the columns: a
     * deterministic match must never write to a column the dictionary row did not certainly mean.
     */
    private record Scope(Map<String, ColumnRef> columns, Set<String> tables, Set<String> ambiguous) {

        ColumnRef match(DictionaryRow row) {
            return columns.get(key(row));
        }

        /** Why a row that {@link #match} cannot place has no column. */
        UnmatchedRow.Reason reason(DictionaryRow row) {
            if (row.tableName().isBlank() || row.columnName().isBlank()) {
                return UnmatchedRow.Reason.NAME_MISSING;
            }
            if (ambiguous.contains(key(row))) {
                return UnmatchedRow.Reason.COLUMN_AMBIGUOUS;
            }
            return tables.contains(row.tableName().toLowerCase())
                ? UnmatchedRow.Reason.COLUMN_NOT_FOUND : UnmatchedRow.Reason.TABLE_NOT_FOUND;
        }

        private static String key(DictionaryRow row) {
            return (row.tableName() + "." + row.columnName()).toLowerCase();
        }
    }

    private Scope loadScope(String subjectId) {
        List<SubjectTablePO> links = subjectTableDAO.findBySubjectId(subjectId);
        Map<String, ColumnRef> columns = new LinkedHashMap<>();
        Set<String> tables = new HashSet<>();
        Set<String> ambiguous = new HashSet<>();
        for (SubjectTablePO link : links) {
            TableInfoPO table = tableInfoDAO.findById(link.getTableId()).orElse(null);
            if (table == null) {
                continue;
            }
            tables.add(table.getName().toLowerCase());
            for (ColumnInfoPO column : columnInfoDAO.findByTableId(table.getId())) {
                String key = (table.getName() + "." + column.getName()).toLowerCase();
                if (columns.containsKey(key)) {
                    ambiguous.add(key);
                    columns.remove(key);
                } else if (!ambiguous.contains(key)) {
                    columns.put(key, new ColumnRef(column, table));
                }
            }
        }
        return new Scope(columns, tables, ambiguous);
    }

    /** Blank xlsx field dictionary to fill in and upload to {@link #preview}. */
    public byte[] dictionaryTemplate(String subjectId) {
        permissionService.requireSubject(subjectId, Permission.VIEW);
        return AssistantDictionaryTemplate.write();
    }

    /**
     * Builds draft items for the selected scope. Dictionary rows that match a column exactly
     * become deterministic suggestions; the LLM handles whatever remains unmatched plus
     * inference from schema context. A dictionary that matches completely and comes without
     * instructions leaves the LLM nothing to do and is previewed without it. Every item carries
     * its evidence and open question; every row without a certain column is reported, whether or
     * not the LLM proposes one.
     */
    public DictionaryPreview preview(String subjectId, byte[] dictionaryXlsx, String instructions) {
        permissionService.requireSubject(subjectId, Permission.VIEW);
        Scope scope = loadScope(subjectId);
        if (scope.columns().isEmpty()) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "subject has no tables");
        }

        List<DictionaryRow> rows = dictionaryXlsx == null ? List.of() : dictionaryParser.parse(dictionaryXlsx);
        List<DraftItem> items = new ArrayList<>();
        List<DictionaryRow> unmatched = new ArrayList<>();

        for (DictionaryRow row : rows) {
            ColumnRef ref = scope.match(row);
            if (ref == null) {
                unmatched.add(row);
                continue;
            }
            String evidence = row.sheet() + " row " + row.rowNumber();
            if (!row.description().isBlank()) {
                items.add(columnItem(ref, "description", row.description(), evidence));
            }
            String aliases = aliasesOf(row);
            if (!aliases.isEmpty()) {
                items.add(columnItem(ref, "aliases", aliases, evidence));
            }
        }

        boolean fullyMatched = !rows.isEmpty() && unmatched.isEmpty()
            && (instructions == null || instructions.isBlank());
        if (fullyMatched) {
            return new DictionaryPreview(items, List.of());
        }
        if (llmClient.configured()) {
            items.addAll(llmSuggestions(scope.columns(), rows, unmatched, instructions));
        } else if (!unmatched.isEmpty()) {
            log.info("Assistant LLM not configured; {} unmatched dictionary rows skipped", unmatched.size());
        }
        return new DictionaryPreview(items, unmatched.stream()
            .map(row -> new UnmatchedRow(row.sheet(), row.rowNumber(), row.tableName(), row.columnName(),
                scope.reason(row)))
            .toList());
    }

    /**
     * The business name followed by the listed aliases, as the comma-separated value {@link #applyItem} merges.
     * A comma inside the business name becomes full-width, so the name stays one alias.
     */
    private static String aliasesOf(DictionaryRow row) {
        LinkedHashSet<String> aliases = new LinkedHashSet<>();
        if (!row.businessName().isBlank()) {
            aliases.add(row.businessName().replace(',', '，'));
        }
        aliases.addAll(SemanticWorkbookPlanner.splitList(row.aliases()));
        return String.join(",", aliases);
    }

    private DraftItem columnItem(ColumnRef ref, String field, String suggested, String evidence) {
        List<String> aliases = ref.po().getAliases() == null ? List.of() : ref.po().getAliases();
        String current = switch (field) {
            case "description" -> ref.po().getDescription() == null ? "" : ref.po().getDescription();
            case "aliases" -> String.join(",", aliases);
            default -> "";
        };
        boolean applied = field.equals("aliases")
            ? Arrays.stream(suggested.split(",")).map(String::trim).allMatch(aliases::contains)
            : Objects.equals(current, suggested);
        String status = applied ? "already_applied" : "ready";
        List<String> issues = new ArrayList<>();
        if (field.equals("description") && !current.isBlank() && !applied) {
            issues.add("overwrites existing value");
            status = "needs_confirmation";
        }
        Map<String, Object> target = new LinkedHashMap<>();
        target.put("datasource_id", ref.table().getDataSourceId());
        target.put("table_id", ref.table().getId());
        target.put("table_name", ref.table().getName());
        target.put("column_id", ref.po().getId());
        target.put("column_name", ref.po().getName());
        return new DraftItem("column_" + field, ref.key(), target, field, current, suggested,
            evidence, null, status, issues);
    }

    private List<DraftItem> llmSuggestions(Map<String, ColumnRef> scope, List<DictionaryRow> rows,
                                           List<DictionaryRow> unmatched, String instructions) {
        StringBuilder schema = new StringBuilder();
        for (ColumnRef ref : scope.values()) {
            schema.append(ref.table().getName()).append('.').append(ref.po().getName())
                .append(" type=").append(ref.po().getColumnType())
                .append(" comment=").append(ref.po().getDescription() == null ? "" : ref.po().getDescription())
                .append('\n');
        }
        StringBuilder unmatchedText = new StringBuilder();
        for (DictionaryRow row : unmatched) {
            unmatchedText.append(row.sheet()).append(" row ").append(row.rowNumber()).append(": ")
                .append(row.tableName()).append('.').append(row.columnName())
                .append(" business=").append(row.businessName())
                .append(" description=").append(row.description())
                .append(" aliases=").append(row.aliases()).append('\n');
        }
        String system = """
            You are a semantic modeling assistant for a data governance platform. You receive
            database columns (with types and existing comments) and optionally unmatched dictionary
            rows plus user instructions. Reply with a JSON object {"suggestions": [...]} where each
            suggestion has: table (exact table name), column (exact column name), field
            ("description" or "aliases"), suggested_value, evidence (why), question (what the user
            must confirm, or null). Only reference tables and columns that appear in the schema
            listing, with exact names. Aliases are comma-separated. Be conservative: skip columns
            you cannot match with confidence.
            """;
        String user = "SCHEMA:\n" + schema + "\nUNMATCHED DICTIONARY ROWS:\n" + unmatchedText
            + "\nUSER INSTRUCTIONS:\n" + (instructions == null ? "" : instructions);
        try {
            String content = llmClient.complete(system, user);
            return parseLlmSuggestions(content, scope);
        } catch (DatiException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Assistant LLM suggestions failed to parse: {}", e.getMessage());
            return List.of();
        }
    }

    private List<DraftItem> parseLlmSuggestions(String content, Map<String, ColumnRef> scope) {
        JsonNode root = JsonUtils.parseJson(content);
        List<DraftItem> items = new ArrayList<>();
        for (JsonNode node : root.path("suggestions")) {
            String key = (node.path("table").asText("") + "." + node.path("column").asText("")).toLowerCase();
            ColumnRef ref = scope.get(key);
            if (ref == null) {
                continue;
            }
            String field = node.path("field").asText("description");
            if (!field.equals("description") && !field.equals("aliases")) {
                continue;
            }
            String suggested = node.path("suggested_value").asText("");
            if (suggested.isBlank()) {
                continue;
            }
            DraftItem item = columnItem(ref, field, suggested,
                node.path("evidence").asText("llm"));
            items.add(new DraftItem(item.type(), item.targetKey(), item.target(), item.field(),
                item.currentValue(), item.suggestedValue(), item.evidence(),
                node.path("question").isTextual() ? node.path("question").asText() : null,
                item.status().equals("ready") && item.issues().isEmpty() ? "needs_confirmation" : item.status(),
                item.issues()));
        }
        return items;
    }

    /**
     * Applies one confirmed item through the existing column service. Column writes merge into
     * the current state: aliases are unioned, descriptions replace only when changed. Repeated
     * application of the same value is a no-op reported as already_applied.
     */
    public String applyItem(String subjectId, DraftItem item) {
        permissionService.requireSubject(subjectId, Permission.EDIT);
        Map<String, Object> target = item.target();
        String datasourceId = (String) target.get("datasource_id");
        String tableId = (String) target.get("table_id");
        String columnId = (String) target.get("column_id");
        if (datasourceId == null || tableId == null || columnId == null) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "missing target reference");
        }
        if (subjectTableDAO.findBySubjectIdAndTableId(subjectId, tableId).isEmpty()) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "target table outside subject scope");
        }
        if (!item.type().equals("column_description") && !item.type().equals("column_aliases")) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "unsupported type " + item.type());
        }

        ColumnInfoPO po = columnInfoDAO.findById(columnId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "column not found"));
        ColumnInfo update = new ColumnInfo();
        if (item.type().equals("column_description")) {
            if (Objects.equals(po.getDescription() == null ? "" : po.getDescription(), item.suggestedValue())) {
                return "already_applied";
            }
            update.setDescription(item.suggestedValue());
            update.setAliases(po.getAliases());
        } else {
            List<String> merged = new ArrayList<>(po.getAliases() == null ? List.of() : po.getAliases());
            boolean changed = false;
            for (String alias : item.suggestedValue().split(",")) {
                String trimmed = alias.trim();
                if (!trimmed.isEmpty() && !merged.contains(trimmed)) {
                    merged.add(trimmed);
                    changed = true;
                }
            }
            if (!changed) {
                return "already_applied";
            }
            update.setAliases(merged);
            update.setDescription(po.getDescription());
        }
        columnService.updateColumn(datasourceId, tableId, columnId, update);
        return "applied";
    }
}
