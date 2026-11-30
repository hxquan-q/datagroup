package com.dati.mcp.server.pojo;

import com.dati.common.template.PreparedSql.ParameterUse;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.annotation.Nullable;

import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record SqlExecution(String executedSql, List<StatementResult> results,
                           @Nullable List<Object> bindings,
                           @JsonIgnore Map<String, ParameterUse> usedParameters) implements ToolTestData {
    public SqlExecution(String executedSql, List<StatementResult> results, @Nullable List<Object> bindings) {
        this(executedSql, results, bindings, Map.of());
    }
}
