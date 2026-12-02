package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.ToolError;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Resolves a user-supplied metric reference against the published snapshot catalog. */
public final class PublishedMetricResolver {

    private static final int MAX_LISTED_METRICS = 10;

    private PublishedMetricResolver() {
    }

    public static McpServiceSnapshot.MetricDraft resolve(List<McpServiceSnapshot.MetricDraft> metrics, String key) {
        List<McpServiceSnapshot.MetricDraft> exact = metrics.stream()
            .filter(metric -> key.equals(metric.metricId()) || key.equals(metric.code()))
            .toList();
        if (exact.size() == 1) {
            return exact.getFirst();
        }
        if (exact.size() > 1) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID,
                "Metric reference is ambiguous: " + key + "; use the metric ID");
        }
        String normalized = key.toLowerCase(Locale.ROOT);
        List<McpServiceSnapshot.MetricDraft> matches = metrics.stream()
            .filter(metric -> normalized.equals(lower(metric.name()))
                || metric.aliases().stream().anyMatch(alias -> normalized.equals(lower(alias))))
            .toList();
        if (matches.size() == 1) {
            return matches.getFirst();
        }
        if (matches.size() > 1) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID,
                "Metric reference is ambiguous: " + key + "; use the stable metric code");
        }
        throw new ToolExecuteException(ToolError.PARAM_INVALID, notFoundMessage(metrics, key, normalized));
    }

    private static String notFoundMessage(List<McpServiceSnapshot.MetricDraft> metrics, String key, String normalized) {
        String message = "Metric not found: " + key + ". ";
        if (metrics.isEmpty()) {
            return message + "This service has no metrics.";
        }
        List<McpServiceSnapshot.MetricDraft> similar = metrics.stream()
            .filter(metric -> resembles(metric, normalized))
            .toList();
        String hint = "Pass the exact metric_id or code returned by search_semantics.";
        if (!similar.isEmpty()) {
            return message + "Did you mean: " + describe(similar) + "? " + hint;
        }
        return message + "Available metrics: " + describe(metrics) + ". " + hint;
    }

    private static boolean resembles(McpServiceSnapshot.MetricDraft metric, String normalized) {
        String code = lower(metric.code());
        if (code != null && !code.isEmpty() && normalized.contains(code)) {
            return true;
        }
        return Stream.concat(Stream.of(metric.code(), metric.name()), metric.aliases().stream())
            .map(PublishedMetricResolver::lower)
            .anyMatch(text -> text != null && text.contains(normalized));
    }

    private static String describe(List<McpServiceSnapshot.MetricDraft> metrics) {
        String listed = metrics.stream()
            .limit(MAX_LISTED_METRICS)
            .map(metric -> metric.code() + " (" + metric.name() + ")")
            .collect(Collectors.joining(", "));
        int remaining = metrics.size() - MAX_LISTED_METRICS;
        return remaining > 0 ? listed + " and " + remaining + " more" : listed;
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }
}
