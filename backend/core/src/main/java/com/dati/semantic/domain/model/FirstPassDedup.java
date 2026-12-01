package com.dati.semantic.domain.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.dati.db.DbType;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;

public record FirstPassDedup(List<String> partitionColumns, List<String> orderColumns,
                             List<Eligibility> eligibility) {
    public static final String UNSUPPORTED_DIALECT = "first_pass_dedup requires MySQL 8+ or Doris";

    public static boolean supports(DbType type) {
        return type == DbType.MYSQL || type == DbType.DORIS;
    }

    public record Eligibility(String column, Integer value, boolean includeNull) {}

    @JsonIgnore
    public boolean isEmpty() {
        return partitionColumns == null && orderColumns == null && eligibility == null;
    }

    public void validate() {
        validateColumns(partitionColumns, 1, "partition_columns");
        validateColumns(orderColumns, 2, "order_columns (including a unique tie-break column)");
        if (eligibility != null) {
            for (var condition : eligibility) {
                if (condition == null || !identifier(condition.column()) || condition.value() == null) {
                    throw new IllegalArgumentException("first_pass_dedup eligibility requires a column and integer value");
                }
            }
        }
    }

    private static void validateColumns(List<String> columns, int minimum, String field) {
        var seen = new HashSet<String>();
        if (columns == null || columns.size() < minimum
            || columns.stream().anyMatch(column -> !identifier(column) || !seen.add(column.toLowerCase(Locale.ROOT)))) {
            throw new IllegalArgumentException("first_pass_dedup requires distinct SQL column identifiers in " + field);
        }
    }

    private static boolean identifier(String column) {
        return column != null && column.matches("[\\p{L}_][\\p{L}\\p{N}_]*");
    }
}
