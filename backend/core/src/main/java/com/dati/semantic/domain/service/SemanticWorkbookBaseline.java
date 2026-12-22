package com.dati.semantic.domain.service;

import com.dati.common.JsonUtils;
import com.dati.semantic.domain.model.SemanticWorkbook;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Issues and verifies the signed baseline embedded in a semantic workbook. The signature binds the subject,
 * datasource, format version and every visible row's stable identity, natural key and cell baseline.
 */
public final class SemanticWorkbookBaseline {

    public static final String FORMAT_VERSION = "semantic-workbook-v1";

    private static final String ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private SemanticWorkbookBaseline() {
    }

    public enum Reason {
        MISSING,
        UNTRUSTED,
        UNSUPPORTED_VERSION,
        SUBJECT_MISMATCH,
        DATASOURCE_MISMATCH,
        INVALID_BASELINE,
        INVALID_KEY
    }

    public static final class BaselineException extends RuntimeException {

        private final Reason reason;

        public BaselineException(Reason reason, String message) {
            super(message);
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    public record RowBaseline(Sheet sheet, String rowId, String naturalKey, Map<String, String> cells) {
        public RowBaseline {
            cells = cells == null ? null
                : Collections.unmodifiableMap(new LinkedHashMap<>(cells));
        }
    }

    public record Baseline(String subjectId, String datasourceId, String formatVersion,
                           List<RowBaseline> rows) {
        public Baseline {
            rows = rows == null ? List.of() : List.copyOf(rows);
        }

        public Optional<RowBaseline> find(Sheet sheet, String rowId) {
            return rows.stream()
                .filter(row -> row.sheet() == sheet && row.rowId().equals(rowId))
                .findFirst();
        }
    }

    private record Payload(String formatVersion, String subjectId, String datasourceId,
                           List<RowBaseline> rows) {
    }

    public static String issue(String subjectId, String datasourceId, List<Row> rows, SecretKey key) {
        requireKey(key);
        if (subjectId == null || subjectId.isBlank() || datasourceId == null || datasourceId.isBlank()) {
            throw new BaselineException(Reason.INVALID_BASELINE, "Baseline subject and datasource are required");
        }
        if (rows == null) {
            throw new BaselineException(Reason.INVALID_BASELINE, "Baseline rows are required");
        }
        List<RowBaseline> baselineRows = new ArrayList<>();
        Set<String> identities = new HashSet<>();
        for (Row row : rows) {
            if (row == null || row.sheet() == null) {
                throw new BaselineException(Reason.INVALID_BASELINE, "Baseline row and sheet are required");
            }
            String rowId = row.rowId() == null ? "" : row.rowId().trim();
            if (rowId.isEmpty()) {
                throw new BaselineException(Reason.INVALID_BASELINE, "Baseline rows require stable row ids");
            }
            if (!identities.add(rowIdentity(row.sheet(), rowId))) {
                throw new BaselineException(Reason.INVALID_BASELINE,
                    "Duplicate baseline row identity: " + row.sheet() + "/" + rowId);
            }
            Map<String, String> cells = baselineCells(row.cells());
            for (String field : cells.keySet()) {
                if (!allowedFields(row.sheet()).contains(field)) {
                    throw new BaselineException(Reason.INVALID_BASELINE,
                        "Unsupported baseline field: " + field);
                }
            }
            String naturalKey = naturalKey(row.sheet(), cells);
            if (naturalKey == null) {
                throw new BaselineException(Reason.INVALID_BASELINE,
                    "Missing natural key for baseline row: " + row.sheet() + "/" + rowId);
            }
            baselineRows.add(new RowBaseline(row.sheet(), rowId, naturalKey, cells));
        }
        Payload payload = new Payload(FORMAT_VERSION, subjectId.trim(), datasourceId.trim(), baselineRows);
        byte[] bytes = JsonUtils.toJson(payload).getBytes(StandardCharsets.UTF_8);
        return ENCODER.encodeToString(bytes) + "." + ENCODER.encodeToString(sign(bytes, key));
    }

    public static String issue(String subjectId, String datasourceId, SemanticWorkbook workbook, SecretKey key) {
        if (workbook == null) {
            throw new BaselineException(Reason.INVALID_BASELINE, "Workbook is required");
        }
        return issue(subjectId, datasourceId, workbook.rows(), key);
    }

    public static Baseline verify(SemanticWorkbook workbook, String expectedSubjectId,
                                  String expectedDatasourceId, SecretKey key) {
        if (workbook == null || workbook.metadata() == null || workbook.metadata().isBlank()) {
            throw new BaselineException(Reason.MISSING, "Workbook metadata is missing");
        }
        return verify(workbook.metadata(), expectedSubjectId, expectedDatasourceId, key);
    }

    public static Baseline verify(String metadata, String expectedSubjectId,
                                  String expectedDatasourceId, SecretKey key) {
        requireKey(key);
        if (expectedSubjectId == null || expectedSubjectId.isBlank()) {
            throw new BaselineException(Reason.SUBJECT_MISMATCH, "Expected subject is required");
        }
        if (expectedDatasourceId == null || expectedDatasourceId.isBlank()) {
            throw new BaselineException(Reason.DATASOURCE_MISMATCH, "Expected datasource is required");
        }
        if (metadata == null || metadata.isBlank()) {
            throw new BaselineException(Reason.MISSING, "Workbook metadata is missing");
        }
        String[] parts = metadata.trim().split("\\.", -1);
        if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
            throw new BaselineException(Reason.UNTRUSTED, "Workbook metadata is malformed");
        }
        byte[] payloadBytes;
        byte[] signature;
        try {
            payloadBytes = DECODER.decode(parts[0]);
            signature = DECODER.decode(parts[1]);
        } catch (IllegalArgumentException error) {
            throw new BaselineException(Reason.UNTRUSTED, "Workbook metadata is malformed");
        }
        if (!MessageDigest.isEqual(sign(payloadBytes, key), signature)) {
            throw new BaselineException(Reason.UNTRUSTED, "Workbook metadata signature is invalid");
        }
        Payload payload;
        try {
            payload = JsonUtils.fromJson(new String(payloadBytes, StandardCharsets.UTF_8), Payload.class);
        } catch (RuntimeException error) {
            throw new BaselineException(Reason.UNTRUSTED, "Workbook metadata is malformed");
        }
        if (payload == null) {
            throw new BaselineException(Reason.UNTRUSTED, "Workbook metadata is malformed");
        }
        if (!FORMAT_VERSION.equals(payload.formatVersion())) {
            throw new BaselineException(Reason.UNSUPPORTED_VERSION, "Unsupported workbook baseline version");
        }
        if (payload.subjectId() == null || payload.subjectId().isBlank()
            || payload.datasourceId() == null || payload.datasourceId().isBlank()) {
            throw new BaselineException(Reason.INVALID_BASELINE, "Baseline scope is incomplete");
        }
        if (!expectedSubjectId.trim().equals(payload.subjectId())) {
            throw new BaselineException(Reason.SUBJECT_MISMATCH,
                "Workbook metadata belongs to another subject");
        }
        if (!expectedDatasourceId.trim().equals(payload.datasourceId())) {
            throw new BaselineException(Reason.DATASOURCE_MISMATCH,
                "Workbook metadata belongs to another datasource");
        }
        if (payload.rows() == null) {
            throw new BaselineException(Reason.INVALID_BASELINE, "Baseline rows are missing");
        }
        List<RowBaseline> validated = new ArrayList<>();
        Set<String> identities = new HashSet<>();
        for (RowBaseline row : payload.rows()) {
            if (row == null || row.sheet() == null || row.rowId() == null || row.rowId().isBlank()
                || row.cells() == null) {
                throw new BaselineException(Reason.INVALID_BASELINE, "Baseline row is incomplete");
            }
            if (!identities.add(rowIdentity(row.sheet(), row.rowId()))) {
                throw new BaselineException(Reason.INVALID_BASELINE,
                    "Duplicate baseline row identity: " + row.sheet() + "/" + row.rowId());
            }
            for (Map.Entry<String, String> cell : row.cells().entrySet()) {
                if (cell.getKey() == null || cell.getValue() == null) {
                    throw new BaselineException(Reason.INVALID_BASELINE, "Baseline cells are incomplete");
                }
            }
            String naturalKey = naturalKey(row.sheet(), row.cells());
            if (naturalKey == null || !naturalKey.equals(row.naturalKey())) {
                throw new BaselineException(Reason.INVALID_BASELINE, "Baseline natural key is invalid");
            }
            validated.add(new RowBaseline(row.sheet(), row.rowId(), naturalKey, row.cells()));
        }
        return new Baseline(payload.subjectId(), payload.datasourceId(), payload.formatVersion(), validated);
    }

    static String rowIdentity(Sheet sheet, String rowId) {
        return sheet.name() + '\u0000' + rowId;
    }

    static String naturalKey(Sheet sheet, Map<String, String> cells) {
        if (sheet == null || cells == null) {
            return null;
        }
        return switch (sheet) {
            case TABLE -> tableKey(cells);
            case COLUMN -> columnKey(cells);
            case VALUE -> {
                String column = columnKey(cells);
                String value = cellText(cells, "value");
                yield column == null || value == null ? null : column + "=" + value;
            }
            case TERM -> cellText(cells, "name");
            case METRIC -> cellText(cells, "code");
        };
    }

    private static String tableKey(Map<String, String> cells) {
        String table = cellText(cells, "table");
        if (table == null) {
            return null;
        }
        String schema = cellText(cells, "schema");
        return schema == null ? table : schema + "." + table;
    }

    private static String columnKey(Map<String, String> cells) {
        String table = tableKey(cells);
        String column = cellText(cells, "column");
        return table == null || column == null ? null : table + "." + column;
    }

    static String cellText(Map<String, String> cells, String field) {
        if (cells == null) {
            return null;
        }
        String value = cells.get(field);
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static List<String> allowedFields(Sheet sheet) {
        return switch (sheet) {
            case TABLE -> List.of("schema", "table", "description", "aliases");
            case COLUMN -> List.of("schema", "table", "column", "data_type", "description", "aliases",
                "extract_value_enabled");
            case VALUE -> List.of("schema", "table", "column", "value", "synonyms");
            case TERM -> List.of("name", "description", "aliases", "links");
            case METRIC -> List.of("code", "name", "description", "aliases", "owner", "grain", "fact_table");
        };
    }

    private static Map<String, String> baselineCells(Map<String, String> cells) {
        if (cells == null) {
            throw new BaselineException(Reason.INVALID_BASELINE, "Baseline cells are required");
        }
        Map<String, String> copy = new LinkedHashMap<>();
        for (Map.Entry<String, String> cell : cells.entrySet()) {
            if (cell.getKey() == null) {
                throw new BaselineException(Reason.INVALID_BASELINE, "Baseline cell keys are required");
            }
            copy.put(cell.getKey(), cell.getValue() == null ? "" : cell.getValue());
        }
        return copy;
    }

    private static void requireKey(SecretKey key) {
        if (key == null) {
            throw new BaselineException(Reason.INVALID_KEY, "A signing key is required");
        }
        sign(new byte[0], key);
    }

    private static byte[] sign(byte[] bytes, SecretKey key) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return mac.doFinal(bytes);
        } catch (GeneralSecurityException | RuntimeException error) {
            throw new BaselineException(Reason.INVALID_KEY, "The baseline key cannot sign with HmacSHA256");
        }
    }
}
