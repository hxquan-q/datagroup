package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.QueryMetricArgs;
import com.dati.mcp.server.pojo.SemanticCatalog;
import com.dati.semantic.domain.model.MetricParameter;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.dati.mcp.domain.service.StructuredMetricSqlBuilder.END_TIME;
import static com.dati.mcp.domain.service.StructuredMetricSqlBuilder.START_TIME;

public final class SemanticMetricSearch {

    private SemanticMetricSearch() {
    }

    public static List<SemanticCatalog.SemanticMetric> search(List<McpServiceSnapshot.MetricDraft> metrics,
                                                              List<String> rawKeywords, int maxResults) {
        return search(metrics, rawKeywords, maxResults, true);
    }

    public static List<SemanticCatalog.SemanticMetric> search(List<McpServiceSnapshot.MetricDraft> metrics,
                                                              List<String> rawKeywords, int maxResults,
                                                              boolean metricQueryAvailable) {
        List<String> keywords = rawKeywords == null ? List.of() : rawKeywords.stream()
            .map(keyword -> keyword == null ? "" : keyword.toLowerCase(Locale.ROOT).trim())
            .filter(keyword -> !keyword.isEmpty())
            .toList();
        return metrics.stream()
            .filter(metric -> keywords.isEmpty() || keywords.stream().anyMatch(keyword -> matches(metric, keyword)))
            .map(metric -> new RankedMetric(metric, keywords.stream().anyMatch(keyword -> exactMatch(metric, keyword))))
            .sorted(Comparator.comparing(RankedMetric::exact).reversed().thenComparing(hit -> hit.metric().code()))
            .limit(maxResults)
            .map(hit -> toSemanticMetric(hit.metric(), metricQueryAvailable))
            .toList();
    }

    private record RankedMetric(McpServiceSnapshot.MetricDraft metric, boolean exact) {}

    private static boolean exactMatch(McpServiceSnapshot.MetricDraft metric, String keyword) {
        return equalsKeyword(metric.code(), keyword)
            || equalsKeyword(metric.name(), keyword)
            || metric.aliases().stream().anyMatch(alias -> equalsKeyword(alias, keyword));
    }

    private static boolean equalsKeyword(String value, String keyword) {
        return value != null && value.toLowerCase(Locale.ROOT).trim().equals(keyword);
    }

    private static boolean matches(McpServiceSnapshot.MetricDraft metric, String keyword) {
        return contains(metric.code(), keyword)
            || contains(metric.name(), keyword)
            || contains(metric.description(), keyword)
            || metric.aliases().stream().anyMatch(alias -> contains(alias, keyword));
    }

    private static boolean contains(String value, String keyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(keyword);
    }

    private static SemanticCatalog.SemanticMetric toSemanticMetric(McpServiceSnapshot.MetricDraft metric,
                                                                    boolean metricQueryAvailable) {
        return new SemanticCatalog.SemanticMetric(
            metric.metricId(), metric.subjectId(), metric.code(), metric.name(), metric.description(),
            metric.aliases(), metric.owner(), metric.grain(), metric.timeField(), metric.timeZone(),
            metric.allowedDimensions(), metric.parameters(), metric.revision(), metricQueryAvailable ? callExample(metric) : null);
    }

    private static SemanticCatalog.MetricCallExample callExample(McpServiceSnapshot.MetricDraft metric) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        for (MetricParameter parameter : metric.parameters()) {
            if (parameter != null && parameter.isRequired()) {
                if (!supportsCopyableExample(parameter)) {
                    return null;
                }
                arguments.put(parameter.getName(), exampleValue(parameter));
            }
        }
        return completeExampleWindow(metric, arguments)
            ? new SemanticCatalog.MetricCallExample(metric.metricId(), arguments, List.of()) : null;
    }

    /** Keeps a copyable date window, accounting for defaults without making them explicit arguments. */
    static boolean completeExampleWindow(McpServiceSnapshot.MetricDraft metric, Map<String, Object> arguments) {
        if (!StructuredMetricSqlBuilder.isStructured(metric)) return true;
        var effective = new LinkedHashMap<>(arguments);
        for (MetricParameter parameter : metric.parameters()) {
            String name = parameter.getName();
            if ((START_TIME.equals(name) || END_TIME.equals(name)) && !name.equals(metric.permissionDimension())
                && !parameter.isRequired() && parameter.getDefaultValue() != null
                && StructuredMetricSqlBuilder.hasImplicitTimeBound(metric, name)) {
                effective.putIfAbsent(name, parameter.getDefaultValue());
            }
        }
        if (!StructuredMetricSqlBuilder.hasTimeWindow(metric, effective)
            || effective.get(START_TIME) == null || effective.get(END_TIME) == null
            || validExampleWindow(metric, effective)) {
            return true;
        }
        boolean hasStart = hasSuggestedValue(metric, START_TIME);
        boolean hasEnd = hasSuggestedValue(metric, END_TIME);
        String generatedBound = hasStart ? END_TIME : START_TIME;
        if (hasStart == hasEnd || !arguments.containsKey(generatedBound)
            || !(effective.get(hasStart ? START_TIME : END_TIME) instanceof String anchor)) {
            return false;
        }
        try {
            String adjacentDate = LocalDate.parse(anchor.strip()).plusDays(hasStart ? 1 : -1).toString();
            effective.put(generatedBound, adjacentDate);
            if (!validExampleWindow(metric, effective)) return false;
            arguments.put(generatedBound, adjacentDate);
            return true;
        } catch (DateTimeException invalidCalendarDate) {
            return false;
        }
    }

    private static boolean hasSuggestedValue(McpServiceSnapshot.MetricDraft metric, String bound) {
        return metric.parameters().stream().anyMatch(parameter -> parameter != null && bound.equals(parameter.getName())
            && parameter.getDefaultValue() != null && !parameter.getDefaultValue().isBlank());
    }

    private static boolean validExampleWindow(McpServiceSnapshot.MetricDraft metric, Map<String, Object> arguments) {
        try {
            var query = new QueryMetricArgs(metric.metricId(), arguments, List.of());
            StructuredMetricSqlBuilder.applyTimeWindow(metric, query, new LinkedHashMap<>(arguments), false);
            return true;
        } catch (ToolExecuteException invalidWindow) {
            if (invalidWindow.getToolError() != ToolError.PARAM_INVALID) throw invalidWindow;
            return false;
        }
    }

    private static boolean supportsCopyableExample(MetricParameter parameter) {
        String type = parameter.getType() == null ? "String" : parameter.getType().toLowerCase(Locale.ROOT);
        return type.equals("string") || type.equals("number") || type.equals("integer")
            || type.equals("boolean") || type.equals("datetime");
    }

    /**
     * Example value shared by search_semantics and inspect_metric: the parameter default, else a typed sample.
     * Date-like parameters (by type, or a start/end/begin/date/time word in the name) get the bounds of a
     * half-open window, so "end" samples are exclusive.
     */
    static Object exampleValue(MetricParameter parameter) {
        if (parameter.getDefaultValue() != null && !parameter.getDefaultValue().isBlank()) {
            return parameter.getDefaultValue();
        }
        String type = parameter.getType() == null ? "" : parameter.getType().toLowerCase(Locale.ROOT);
        List<String> words = parameter.getName() == null ? List.of() : List.of(parameter.getName()
            .replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT).split("[^a-z0-9]+"));
        if (type.contains("bool")) return true;
        if (type.contains("int") || type.contains("number") || type.contains("decimal") || type.contains("double")) return 1;
        if (type.contains("date") || type.contains("time")
            || words.stream().anyMatch(List.of("start", "begin", "end", "date", "time")::contains)) {
            return words.contains("end") ? "2026-02-01" : "2026-01-01";
        }
        return "value";
    }
}
