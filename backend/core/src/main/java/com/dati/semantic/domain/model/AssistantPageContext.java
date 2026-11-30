package com.dati.semantic.domain.model;

import com.fasterxml.jackson.annotation.JsonProperty;

public record AssistantPageContext(@JsonProperty("subject_id") String subjectId,
                                   @JsonProperty("mcp_service_id") String mcpServiceId,
                                   @JsonProperty("datasource_id") String datasourceId,
                                   @JsonProperty("table_id") String tableId,
                                   @JsonProperty("metric_id") String metricId) {
}
