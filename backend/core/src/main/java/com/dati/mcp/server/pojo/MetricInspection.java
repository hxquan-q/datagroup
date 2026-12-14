package com.dati.mcp.server.pojo;

import com.dati.semantic.domain.model.FirstPassDedup;
import com.dati.semantic.domain.model.OntologyGraph;

import java.util.List;
import java.util.Map;

public record MetricInspection(
    MetricDetail metric,
    List<DimensionDetail> dimensions,
    List<ParameterDetail> parameters,
    List<JoinPath> joinPaths,
    List<JoinRejection> joinRejections,
    List<String> availableGrains,
    List<String> filterableFields,
    List<String> groupableDimensions,
    ExampleCall example,
    OntologyGraph ontology
) implements ToolTestData {
    public MetricInspection(MetricDetail metric, List<DimensionDetail> dimensions, List<ParameterDetail> parameters,
                            List<JoinPath> joinPaths, List<JoinRejection> joinRejections,
                            List<String> availableGrains, List<String> filterableFields, ExampleCall example) {
        this(metric, dimensions, parameters, joinPaths, joinRejections, availableGrains,
            filterableFields, List.of(), example, OntologyGraph.EMPTY);
    }

    public record MetricDetail(
        String metricId,
        String subjectId,
        String code,
        String name,
        String description,
        List<String> aliases,
        String owner,
        String grain,
        String timeField,
        String timeZone,
        boolean structured,
        String measureExpression,
        String numeratorExpression,
        String denominatorExpression,
        String permissionDimension,
        String factSchema,
        String factTableName,
        Integer revision,
        FirstPassDedup firstPassDedup
    ) {
    }

    public record DimensionDetail(String name, String schema, String tableName, String column, String description) {
    }

    public record ParameterDetail(String name, String type, boolean required, String defaultValue, String description) {
    }

    public record JoinStep(String tableRelationId, String relationName, String fromConcept, String toConcept,
                           String factSchema, String factTable, String factColumn,
                           String dimensionSchema, String dimensionTable, String dimensionColumn,
                           String cardinality) {}

    public record JoinPath(String dimension, List<JoinStep> steps) {}

    public record JoinPlan(List<JoinPath> joinPaths, List<JoinRejection> joinRejections) {}

    /** failedStep is the first unsafe step (one-based) of a rejected candidate. */
    public record JoinRejection(String dimension, JoinRejectionCode code, String message,
                                List<JoinPath> candidates, Integer failedStep) {}

    public enum JoinRejectionCode {
        MISSING_ONE_HOP, AMBIGUOUS_ONE_HOP, FAN_OUT, INVALID_JOIN_COLUMN,
        MISSING_PATH, AMBIGUOUS_PATH, UNPROVEN_UNIQUENESS, UNKNOWN_CARDINALITY,
        CARDINALITY_CONFLICT, SEARCH_LIMIT, OUT_OF_SCOPE
    }

    public record ExampleCall(String tool, Map<String, Object> arguments) {
    }
}
