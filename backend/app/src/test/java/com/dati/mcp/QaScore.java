package com.dati.mcp;

import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.*;

final class QaScore {
    private QaScore() {}

    static boolean rows(JsonNode expected, JsonNode result, BigDecimal tolerance) {
        var rows = result.path("rows");
        if (!rows.isArray() || rows.size() != expected.size() || !result.path("truncated").isBoolean()
            || result.path("truncated").asBoolean() || !result.path("success").asBoolean(true)
            || result.path("returned_rows").asInt(rows.size()) != rows.size()) return false;
        var columns = new ArrayList<String>();
        result.path("columns").forEach(c -> columns.add(c.asText().toLowerCase(Locale.ROOT)));
        int value = columns.indexOf("metric_value");
        if (value < 0 || new HashSet<>(columns).size() != columns.size()) return false;
        var groups = new HashMap<List<JsonNode>, BigDecimal>();
        for (var row : expected) {
            if (!row.propertyNames().equals(new HashSet<>(columns))) return false;
            var key = columns.stream().filter(c -> !c.equals("metric_value")).map(row::path).toList();
            if (row.path("metric_value").isNull()) return false;
            if (groups.put(key, new BigDecimal(row.path("metric_value").asText())) != null) return false;
        }
        for (var row : rows) {
            if (!row.isArray() || row.size() != columns.size()) return false;
            var key = new ArrayList<JsonNode>();
            for (int i = 0; i < columns.size(); i++) {
                if (i != value) key.add(row.get(i));
            }
            var want = groups.remove(key);
            try {
                if (want == null || row.get(value).isNull()
                    || new BigDecimal(row.get(value).asText()).subtract(want).abs().compareTo(tolerance) > 0)
                    return false;
            } catch (NumberFormatException invalidCell) {
                return false;
            }
        }
        return groups.isEmpty();
    }

    static boolean denied(String expectedActor, String actor, String expectedCode, String error, int results) {
        return expectedActor.equals(actor) && expectedCode.equals(error) && results == 0;
    }

    static double recall(List<String> candidates, Set<String> relevant) {
        return (double) candidates.stream().limit(5).distinct().filter(relevant::contains).count() / relevant.size();
    }

    static double reciprocalRank(List<String> candidates, Set<String> relevant) {
        for (int i = 0; i < Math.min(5, candidates.size()); i++) {
            if (relevant.contains(candidates.get(i))) return 1.0 / (i + 1);
        }
        return 0;
    }
}
