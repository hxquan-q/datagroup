package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.param.InspectMetricArgs;
import com.dati.mcp.server.pojo.MetricInspection;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.MetricParameter;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Component
public class InspectMetricExecutor implements ToolExecutor {

    private final MetricTrendTime trendTime;

    public InspectMetricExecutor(MetricTrendTime trendTime) {
        this.trendTime = trendTime;
    }

    @Override
    public McpToolType getToolType() {
        return McpToolType.INSPECT_METRIC;
    }

    @Override
    public ToolTestData execute(ToolExecutionContext ctx) {
        InspectMetricArgs args = ctx.args(InspectMetricArgs.class);
        McpServiceSnapshot.MetricDraft metric = PublishedMetricResolver.resolve(ctx.metrics(), args.metric());
        var detail = describe(metric);

        List<MetricInspection.DimensionDetail> dimensions = metric.dimensionMappings().stream()
            .map(dimension -> new MetricInspection.DimensionDetail(
                dimension.getName(), dimension.getSchema(), dimension.getTableName(),
                dimension.getColumn(), dimension.getDescription()))
            .toList();

        List<MetricInspection.ParameterDetail> parameters = metric.parameters().stream()
            .map(this::toDetail)
            .toList();

        List<MetricInspection.JoinPath> joinPaths = ctx.relations().stream()
            .filter(relation -> touchesFactTable(relation, metric))
            .map(relation -> new MetricInspection.JoinPath(
                relation.factSchema(), relation.factTableName(), relation.factColumn(),
                relation.dimensionSchema(), relation.dimensionTableName(), relation.dimensionColumn(),
                relation.cardinality()))
            .toList();

        List<String> grains = StructuredMetricSqlBuilder.availableGrains(metric);
        if (!grains.isEmpty() && !trendTime.supports(metric)) {
            grains = List.of();
        }
        var filters = new LinkedHashSet<String>();
        if (detail.structured()) {
            metric.dimensionMappings().stream().filter(Objects::nonNull).map(MetricDimension::getName)
                .filter(Objects::nonNull).forEach(filters::add);
            if (metric.timeField() != null && !metric.timeField().isBlank()) {
                filters.add(StructuredMetricSqlBuilder.START_TIME);
                filters.add(StructuredMetricSqlBuilder.END_TIME);
            }
        } else {
            metric.parameters().stream().map(MetricParameter::getName).forEach(filters::add);
        }
        return new MetricInspection(detail, dimensions, parameters, joinPaths, grains, List.copyOf(filters), example(metric, grains));
    }

    public static MetricInspection.MetricDetail describe(McpServiceSnapshot.MetricDraft metric) {
        return new MetricInspection.MetricDetail(
            metric.metricId(), metric.subjectId(), metric.code(), metric.name(), metric.description(),
            metric.aliases(), metric.owner(), metric.grain(), metric.timeField(), metric.timeZone(),
            StructuredMetricSqlBuilder.isStructured(metric), metric.measureExpression(), metric.numeratorExpression(),
            metric.denominatorExpression(), metric.permissionDimension(), metric.factSchema(), metric.factTableName(),
            metric.revision());
    }

    private boolean touchesFactTable(McpServiceSnapshot.TableRelationDraft relation, McpServiceSnapshot.MetricDraft metric) {
        if (metric.factTableName() == null) {
            return false;
        }
        boolean tableMatches = metric.factTableName().equalsIgnoreCase(relation.factTableName());
        boolean schemaMatches = metric.factSchema() == null || relation.factSchema() == null
            || metric.factSchema().equalsIgnoreCase(relation.factSchema());
        return tableMatches && schemaMatches;
    }

    private MetricInspection.ParameterDetail toDetail(MetricParameter parameter) {
        return new MetricInspection.ParameterDetail(parameter.getName(), parameter.getType(),
            parameter.isRequired(), parameter.getDefaultValue(), parameter.getDescription());
    }

    private MetricInspection.ExampleCall example(McpServiceSnapshot.MetricDraft metric, List<String> grains) {
        Map<String, Object> invocation = new LinkedHashMap<>();
        invocation.put("metric", metric.metricId());
        if (!metric.allowedDimensions().isEmpty()) {
            invocation.put("dimensions", List.of(metric.allowedDimensions().getFirst()));
        }
        Map<String, Object> arguments = new LinkedHashMap<>();
        for (MetricParameter parameter : metric.parameters()) {
            if (parameter.isRequired()) {
                if (parameter.getName().equals(metric.permissionDimension())) continue;
                arguments.put(parameter.getName(), exampleValue(parameter));
            }
        }
        if (!grains.isEmpty()) {
            invocation.put("time_grain", grains.getFirst());
            invocation.put("order_by", Map.of("field", "bucket_start", "direction", "asc"));
            invocation.put("limit", 100);
            arguments.put(StructuredMetricSqlBuilder.START_TIME, "2026-01-05");
            arguments.put(StructuredMetricSqlBuilder.END_TIME, "2026-02-09");
        }
        if (!arguments.isEmpty()) {
            invocation.put("arguments", arguments);
        }
        return new MetricInspection.ExampleCall("query_metric", invocation);
    }

    private Object exampleValue(MetricParameter parameter) {
        if (parameter.getDefaultValue() != null) return parameter.getDefaultValue();
        return switch (Objects.toString(parameter.getType(), "").toLowerCase(Locale.ROOT)) {
            case "number" -> 1;
            case "datetime" -> "2026-01-05T00:00:00";
            case "boolean" -> true;
            default -> "example";
        };
    }
}
