package com.dati.mcp.server.pojo;

import com.dati.mcp.domain.model.param.QueryMetricArgs;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record MetricExecution(MetricInfo metric, Map<String, Object> parameters,
                              List<String> dimensions, SqlExecution execution,
                              @JsonInclude(JsonInclude.Include.ALWAYS) String timeGrain,
                              @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, String> appliedDefaults,
                              @JsonIgnore QueryMetricArgs replayArguments) implements ToolTestData {
    public MetricExecution(MetricInfo metric, Map<String, Object> parameters,
                           List<String> dimensions, SqlExecution execution) {
        this(metric, parameters, dimensions, execution, null, Map.of(), null);
    }

    public MetricExecution(MetricInfo metric, Map<String, Object> parameters,
                           List<String> dimensions, SqlExecution execution, QueryMetricArgs replayArguments) {
        this(metric, parameters, dimensions, execution, null, Map.of(), replayArguments);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MetricInfo(String metricId, String subjectId, String code, String name, String description,
                             String owner, String grain, String timeField, String timeZone,
                             List<String> allowedDimensions, Integer revision) {
    }
}
