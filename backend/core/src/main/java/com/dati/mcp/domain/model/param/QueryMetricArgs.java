package com.dati.mcp.domain.model.param;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public record QueryMetricArgs(
    @NotNull(message = "is required") @NotBlank(message = "must not be blank")
    @JsonPropertyDescription("Metric ID, stable code, business name, or alias from search_semantics")
    String metric,

    @JsonPropertyDescription("Metric-specific parameter and filter values keyed by name. Only the parameters and filterable_fields returned by inspect_metric are accepted; copy inspect_metric's example. Structured time windows use start_time inclusive and end_time exclusive. For an open-ended window omit the unused bound instead of passing a blank string.")
    Map<String, Object> arguments,

    @Size(max = 20, message = "must contain at most 20 items")
    @JsonPropertyDescription("Optional grouping dimensions. For structured metrics use inspect_metric.groupable_dimensions; metric_value is a fixed output column, and bucket_start is reserved when time_grain is set. Select at most one grouping name among variants that differ only by case. Omit dimensions for an aggregate without dimension grouping.")
    List<String> dimensions,

    @JsonProperty("time_grain")
    @Pattern(regexp = "day|week|month")
    @JsonPropertyDescription("Optional MySQL time bucket: day, ISO week (Monday start), or month. Requires arguments.start_time (inclusive) and arguments.end_time (exclusive). Bounds without offsets are in the metric time zone (UTC if unset). MySQL DATETIME is treated as local time; TIMESTAMP is bucketed in the metric time zone independently of the session zone. Buckets without rows are omitted; unless the result is truncated, treat a bucket of an additive metric missing inside the window as 0.")
    String timeGrain,

    @JsonProperty("order_by")
    @Valid
    @JsonPropertyDescription("Optional structured metric sort. Only bucket_start (with time_grain), metric_value, or a selected dimension is allowed.")
    OrderBy orderBy,

    @Min(1) @Max(MAX_LIMIT)
    @JsonPropertyDescription("Optional structured metric row limit (1–1000, capped by the metric's maximum).")
    Integer limit
) {
    public static final int MAX_LIMIT = 1000;

    public record OrderBy(@NotBlank String field, @NotNull @Pattern(regexp = "asc|desc") String direction) {
        public OrderBy {
            direction = direction == null ? null : direction.toLowerCase(Locale.ROOT);
        }
    }

    public QueryMetricArgs(String metric, Map<String, Object> arguments, List<String> dimensions) {
        this(metric, arguments, dimensions, null, null, null);
    }

    public QueryMetricArgs {
        arguments = arguments == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
        dimensions = dimensions == null ? List.of() : List.copyOf(dimensions);
    }
}
