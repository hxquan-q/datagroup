package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.ToolError;
import com.dati.semantic.domain.model.MetricDimension;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

final class StructuredMetricSqlBuilder {

    private StructuredMetricSqlBuilder() {
    }

    static boolean isStructured(McpServiceSnapshot.MetricDraft metric) {
        return hasMeasure(metric) && metric.factTableName() != null && !metric.factTableName().isBlank();
    }

    /** A metric has a measure either as a plain expression or as a numerator/denominator ratio pair. */
    static boolean hasMeasure(McpServiceSnapshot.MetricDraft metric) {
        if (metric.measureExpression() != null && !metric.measureExpression().isBlank()) {
            return true;
        }
        return metric.numeratorExpression() != null && !metric.numeratorExpression().isBlank()
            && metric.denominatorExpression() != null && !metric.denominatorExpression().isBlank();
    }

    static String build(McpServiceSnapshot.MetricDraft metric, List<String> requestedDimensions,
                        List<McpServiceSnapshot.TableRelationDraft> relations, Map<String, Object> arguments) {
        String measureExpression = effectiveMeasure(metric);
        for (String expression : new String[]{metric.measureExpression(), metric.numeratorExpression(), metric.denominatorExpression()}) {
            if (expression != null && (expression.contains(";") || expression.contains("--")
                || expression.contains("/*") || expression.contains("*/"))) {
                throw new ToolExecuteException(ToolError.PARAM_INVALID, "measure expressions must be single SQL expressions");
            }
        }
        Map<String, MetricDimension> mappings = new LinkedHashMap<>();
        for (MetricDimension dimension : metric.dimensionMappings()) {
            if (dimension != null && dimension.getName() != null) {
                mappings.put(dimension.getName(), dimension);
            }
        }

        Set<String> activeDimensionNames = new LinkedHashSet<>();
        for (String dimension : requestedDimensions) {
            MetricDimension mapping = mappings.get(dimension);
            if (mapping == null) {
                throw new ToolExecuteException(ToolError.PARAM_INVALID,
                    "No structured table/column mapping for dimension " + dimension + " in metric " + metric.code());
            }
            activeDimensionNames.add(dimension);
        }
        for (Map.Entry<String, MetricDimension> entry : mappings.entrySet()) {
            Object filter = arguments.get(entry.getKey());
            if (filter != null && !(filter instanceof String text && text.isEmpty())) {
                activeDimensionNames.add(entry.getKey());
            }
        }

        Endpoint fact = new Endpoint(metric.dataSourceId(), metric.factSchema(), metric.factTableName());
        Map<String, String> aliases = new LinkedHashMap<>();
        aliases.put(fact.key(), "f");
        List<String> joins = new ArrayList<>();
        Map<String, String> dimensionAliases = new LinkedHashMap<>();
        int joinIndex = 1;
        for (String dimensionName : activeDimensionNames) {
            MetricDimension dimension = mappings.get(dimensionName);
            validateIdentifier(dimension.getSchema(), "dimension schema");
            validateIdentifier(dimension.getTableName(), "dimension table");
            validateIdentifier(dimension.getColumn(), "dimension column");
            String schema = dimension.getSchema() == null || dimension.getSchema().isBlank()
                ? metric.factSchema() : dimension.getSchema();
            Endpoint endpoint = new Endpoint(metric.dataSourceId(), schema, dimension.getTableName());
            String key = endpoint.key();
            String alias = aliases.get(key);
            if (alias == null) {
                alias = "d" + joinIndex++;
                aliases.put(key, alias);
                joins.add(buildJoin(metric, fact, endpoint, alias, relations));
            }
            dimensionAliases.put(dimensionName, alias);
        }

        List<String> selectedDimensions = requestedDimensions.stream().distinct().toList();
        StringBuilder sql = new StringBuilder("SELECT ");
        if (selectedDimensions.isEmpty()) {
            sql.append(measureExpression).append(" AS metric_value");
        } else {
            for (int i = 0; i < selectedDimensions.size(); i++) {
                if (i > 0) sql.append(", ");
                String name = selectedDimensions.get(i);
                validateIdentifier(name, "dimension name");
                MetricDimension dimension = mappings.get(name);
                sql.append(dimensionAliases.get(name)).append('.').append(dimension.getColumn())
                    .append(" AS ").append(name);
            }
            sql.append(", ").append(measureExpression).append(" AS metric_value");
        }
        sql.append("\nFROM ").append(qualified(metric.factSchema(), metric.factTableName())).append(" f");
        for (String join : joins) {
            sql.append('\n').append(join);
        }

        boolean hasTimeFilter = metric.timeField() != null && !metric.timeField().isBlank();
        boolean hasDimensionFilter = mappings.keySet().stream().anyMatch(name -> arguments.get(name) != null);
        if (hasTimeFilter || hasDimensionFilter) {
            validateIdentifier(metric.timeField(), "time field");
            sql.append("\n{{#where}}\n");
            if (hasTimeFilter) {
                sql.append("{{#if start_time}}AND f.").append(metric.timeField()).append(" >= {{start_time}}{{/if}}\n");
                sql.append("{{#if end_time}}AND f.").append(metric.timeField()).append(" <= {{end_time}}{{/if}}\n");
            }
            for (Map.Entry<String, MetricDimension> entry : mappings.entrySet()) {
                if (arguments.get(entry.getKey()) == null) continue;
                String alias = dimensionAliases.get(entry.getKey());
                if (alias == null) continue;
                sql.append("{{#if ").append(entry.getKey()).append("}}AND ").append(alias).append('.')
                    .append(entry.getValue().getColumn()).append(" IN ({{").append(entry.getKey()).append("}}){{/if}}\n");
            }
            sql.append("{{/where}}");
        }
        if (!selectedDimensions.isEmpty()) {
            sql.append("\nGROUP BY ");
            for (int i = 0; i < selectedDimensions.size(); i++) {
                if (i > 0) sql.append(", ");
                String name = selectedDimensions.get(i);
                sql.append(dimensionAliases.get(name)).append('.').append(mappings.get(name).getColumn());
            }
        }
        return sql.toString();
    }

    /** Ratio metrics compile to numerator over NULLIF-guarded denominator; plain metrics use measureExpression. */
    static String effectiveMeasure(McpServiceSnapshot.MetricDraft metric) {
        if (metric.numeratorExpression() != null && !metric.numeratorExpression().isBlank()
            && metric.denominatorExpression() != null && !metric.denominatorExpression().isBlank()) {
            return "(1.0 * (" + metric.numeratorExpression() + ")) / NULLIF((" + metric.denominatorExpression() + "), 0)";
        }
        return metric.measureExpression();
    }

    private static String buildJoin(McpServiceSnapshot.MetricDraft metric, Endpoint fact, Endpoint dimension,
                                    String dimensionAlias, List<McpServiceSnapshot.TableRelationDraft> relations) {
        List<JoinMatch> matches = relations.stream()
            .filter(relation -> Objects.equals(metric.subjectId(), relation.subjectId()))
            .map(relation -> joinMatch(relation, fact, dimension))
            .filter(Objects::nonNull)
            .toList();
        if (matches.isEmpty()) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID,
                "No confirmed one-hop table relation from " + metric.factTableName() + " to " + dimension.tableName()
                    + " for metric " + metric.code());
        }
        if (matches.size() > 1) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID,
                "Multiple confirmed relations connect " + metric.factTableName() + " to " + dimension.tableName()
                    + " for metric " + metric.code() + "; keep one governed join path");
        }
        JoinMatch match = matches.getFirst();
        McpServiceSnapshot.TableRelationDraft relation = match.relation();
        boolean duplicatesFactRows = match.reverse()
            ? "MANY_TO_ONE".equals(relation.cardinality()) || "MANY_TO_MANY".equals(relation.cardinality())
            : "ONE_TO_MANY".equals(relation.cardinality()) || "MANY_TO_MANY".equals(relation.cardinality());
        if (duplicatesFactRows) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID,
                "Relation " + metric.factTableName() + " to " + dimension.tableName()
                    + " can duplicate fact rows and cannot be used for metric aggregation");
        }
        String factJoinColumn = match.reverse() ? relation.dimensionColumn() : relation.factColumn();
        String dimensionJoinColumn = match.reverse() ? relation.factColumn() : relation.dimensionColumn();
        validateIdentifier(factJoinColumn, "fact join column");
        validateIdentifier(dimensionJoinColumn, "dimension join column");
        return "LEFT JOIN " + qualified(dimension.schema(), dimension.tableName()) + " " + dimensionAlias
            + " ON f." + factJoinColumn + " = " + dimensionAlias + "." + dimensionJoinColumn;
    }

    private static JoinMatch joinMatch(McpServiceSnapshot.TableRelationDraft relation, Endpoint fact, Endpoint dimension) {
        Endpoint relationFact = new Endpoint(relation.factDataSourceId(), relation.factSchema(), relation.factTableName());
        Endpoint relationDimension = new Endpoint(relation.dimensionDataSourceId(), relation.dimensionSchema(), relation.dimensionTableName());
        if (fact.matches(relationFact) && dimension.matches(relationDimension)) {
            return new JoinMatch(relation, false);
        }
        if (fact.matches(relationDimension) && dimension.matches(relationFact)) {
            return new JoinMatch(relation, true);
        }
        return null;
    }

    private record JoinMatch(McpServiceSnapshot.TableRelationDraft relation, boolean reverse) {
    }

    private static String qualified(String schema, String table) {
        validateIdentifier(schema, "schema");
        validateIdentifier(table, "table");
        return schema == null || schema.isBlank() ? table : schema + "." + table;
    }

    private static void validateIdentifier(String value, String label) {
        if (value == null || value.isBlank()) {
            return;
        }
        if (!value.matches("[\\p{L}_][\\p{L}\\p{N}_]*")) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, label + " must be an unquoted SQL identifier");
        }
    }

    private record Endpoint(String dataSourceId, String schema, String tableName) {
        String key() {
            return lower(schema) + "|" + lower(tableName);
        }

        boolean matches(Endpoint other) {
            return Objects.equals(dataSourceId, other.dataSourceId)
                && Objects.equals(lower(schema), lower(other.schema))
                && Objects.equals(lower(tableName), lower(other.tableName));
        }

        private static String lower(String value) {
            return value == null ? null : value.toLowerCase(Locale.ROOT);
        }
    }
}
