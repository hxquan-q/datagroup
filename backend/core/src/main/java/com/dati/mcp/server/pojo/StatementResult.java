package com.dati.mcp.server.pojo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public interface StatementResult {
    @JsonProperty("type")
    String type();
    boolean success();
    String errorMessage();

    /**
     * Builds a successful SELECT result with the executor's truncation flag.
     */
    static SelectResult select(List<String> columns, List<List<Object>> rows, boolean truncated) {
        return new SelectResult(true, columns, rows, rows.size(), truncated,
            truncated ? truncationNotice(rows.size()) : null, null, false);
    }

    private static String truncationNotice(int returnedRows) {
        if (returnedRows == 0) {
            return "No complete rows were returned within the result byte limit. Select fewer or smaller columns, "
                + "or use an aggregate such as COUNT for an exact count.";
        }
        return "Truncated to the first " + returnedRows
            + " rows (result limit). More rows match this query: add LIMIT/OFFSET, filters,"
            + " or aggregate in SQL (COUNT/SUM) for exact results.";
    }

    static SelectResult selectFailure(String errorMessage) {
        return new SelectResult(false, null, null, 0, false, null, errorMessage, false);
    }

    static WriteResult write(int affectedRows) {
        return new WriteResult(true, affectedRows, null);
    }

    static WriteResult writeFailure(String errorMessage) {
        return new WriteResult(false, 0, errorMessage);
    }

    /**
     * @param returnedRows number of rows actually returned
     * @param truncated    true when the result exceeded a row or byte limit
     * @param notice       LLM-facing explanation, present only when truncated
     * @param rowFiltered  true when the caller's data permissions narrowed the rows this query could read
     */
    record SelectResult(boolean success, List<String> columns, List<List<Object>> rows,
                        int returnedRows, boolean truncated, String notice,
                        String errorMessage, @JsonIgnore boolean rowFiltered) implements StatementResult {
        public String type() { return "SELECT"; }

        public SelectResult withRowFiltered(boolean filtered) {
            return new SelectResult(success, columns, rows, returnedRows, truncated, notice, errorMessage, filtered);
        }
    }

    record WriteResult(boolean success, int affectedRows,
                       String errorMessage) implements StatementResult {
        public String type() { return "WRITE"; }
    }
}
