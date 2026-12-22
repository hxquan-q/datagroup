package com.dati.semantic.domain.model;

import java.util.List;
import java.util.Map;

public record SemanticWorkbook(List<Row> rows, String metadata) {

    public enum Sheet {
        TABLE,
        COLUMN,
        VALUE,
        TERM,
        METRIC
    }

    public record Row(Sheet sheet, int rowNumber, String rowId, Map<String, String> cells) {
    }
}
