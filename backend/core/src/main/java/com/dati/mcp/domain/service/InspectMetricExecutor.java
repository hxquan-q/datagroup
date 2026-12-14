package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.param.InspectMetricArgs;
import com.dati.mcp.server.pojo.MetricInspection;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.semantic.domain.model.MetricParameter;
import com.dati.semantic.domain.model.OntologyGraph;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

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

        var mappings = StructuredMetricSqlBuilder.dimensionMappings(metric);
        List<MetricInspection.DimensionDetail> dimensions = mappings.values().stream()
            .map(dimension -> new MetricInspection.DimensionDetail(
                dimension.getName(), dimension.getSchema(), dimension.getTableName(),
                dimension.getColumn(), dimension.getDescription()))
            .toList();

        List<MetricInspection.ParameterDetail> parameters = metric.parameters().stream()
            .map(this::toDetail)
            .toList();

        var joins = inspectJoins(metric, ctx.relations(), ctx.ontology(), ctx.scopeItems());
        var rejectedDimensions = joins.joinRejections().stream().map(MetricInspection.JoinRejection::dimension).toList();
        var groupable = detail.structured() ? metric.allowedDimensions().stream()
            .filter(mappings::containsKey)
            .filter(name -> !StructuredMetricSqlBuilder.conflictsWithOutputColumn(name, false))
            .filter(name -> !rejectedDimensions.contains(name))
            .distinct().toList() : List.<String>of();

        List<String> grains = StructuredMetricSqlBuilder.availableGrains(metric);
        if (!grains.isEmpty() && !trendTime.supports(metric)) {
            grains = List.of();
        }
        var filters = new LinkedHashSet<String>();
        if (detail.structured()) {
            mappings.keySet().stream().filter(name -> !rejectedDimensions.contains(name)).forEach(filters::add);
            if (StructuredMetricSqlBuilder.hasImplicitTimeBound(metric, StructuredMetricSqlBuilder.START_TIME)) {
                filters.add(StructuredMetricSqlBuilder.START_TIME);
            }
            if (StructuredMetricSqlBuilder.hasImplicitTimeBound(metric, StructuredMetricSqlBuilder.END_TIME)) {
                filters.add(StructuredMetricSqlBuilder.END_TIME);
            }
        } else {
            metric.parameters().stream().map(MetricParameter::getName).forEach(filters::add);
        }
        String permission = metric.permissionDimension();
        boolean executable = ctx.metricQueryAvailable()
            && (permission == null || permission.isBlank() || filters.contains(permission))
            && metric.parameters().stream().noneMatch(p -> p.isRequired() && rejectedDimensions.contains(p.getName()));
        return new MetricInspection(detail, dimensions, parameters, joins.joinPaths(), joins.joinRejections(),
            grains, List.copyOf(filters), groupable, executable ? example(metric, grains, groupable) : null,
            ctx.ontology().forMetric(metric.subjectId(), metric.metricId(), OntologyGraph.TOOL_LIMIT));
    }

    public static MetricInspection.MetricDetail describe(McpServiceSnapshot.MetricDraft metric) {
        return new MetricInspection.MetricDetail(
            metric.metricId(), metric.subjectId(), metric.code(), metric.name(), metric.description(),
            metric.aliases(), metric.owner(), metric.grain(), metric.timeField(), metric.timeZone(),
            StructuredMetricSqlBuilder.isStructured(metric), metric.measureExpression(), metric.numeratorExpression(),
            metric.denominatorExpression(), metric.permissionDimension(), metric.factSchema(), metric.factTableName(),
            metric.revision(), metric.firstPassDedup());
    }

    public record PermissionBinding(McpResolvedTable fact, McpResolvedTable dimension, String column,
                                    List<MetricInspection.JoinStep> steps) {}

    public static Optional<PermissionBinding> resolvePermissionBinding(McpServiceSnapshot.MetricDraft metric,
            List<McpServiceSnapshot.TableRelationDraft> relations, OntologyGraph graph, Set<McpResolvedTable> scope) {
        return new MetricJoinPlanner(metric, relations, graph, scope).permissionBinding();
    }

    public static MetricInspection.JoinPlan inspectJoins(McpServiceSnapshot.MetricDraft metric,
            List<McpServiceSnapshot.TableRelationDraft> relations, OntologyGraph graph, List<McpServiceDataScope> scopes) {
        return new MetricJoinPlanner(metric, relations, graph, MetricJoinPlanner.scope(metric, scopes)).inspect();
    }

    private MetricInspection.ParameterDetail toDetail(MetricParameter parameter) {
        return new MetricInspection.ParameterDetail(parameter.getName(), parameter.getType(),
            parameter.isRequired(), parameter.getDefaultValue(), parameter.getDescription());
    }

    private MetricInspection.ExampleCall example(McpServiceSnapshot.MetricDraft metric, List<String> grains,
                                                 List<String> groupableDimensions) {
        Map<String, Object> invocation = new LinkedHashMap<>();
        invocation.put("metric", metric.metricId());
        groupableDimensions.stream()
            .filter(name -> !StructuredMetricSqlBuilder.conflictsWithOutputColumn(name, !grains.isEmpty()))
            .findFirst().ifPresent(name -> invocation.put("dimensions", List.of(name)));
        Map<String, Object> arguments = new LinkedHashMap<>();
        for (MetricParameter parameter : metric.parameters()) {
            if (parameter.isRequired()) {
                if (parameter.getName().equals(metric.permissionDimension())) continue;
                arguments.put(parameter.getName(), SemanticMetricSearch.exampleValue(parameter));
            }
        }
        if (!grains.isEmpty()) {
            invocation.put("time_grain", grains.getFirst());
            invocation.put("order_by", Map.of("field", "bucket_start", "direction", "asc"));
            invocation.put("limit", 100);
            arguments.put(StructuredMetricSqlBuilder.START_TIME, "2026-01-05");
            arguments.put(StructuredMetricSqlBuilder.END_TIME, "2026-02-09");
        } else if (!SemanticMetricSearch.completeExampleWindow(metric, arguments)) {
            return null;
        }
        if (!arguments.isEmpty()) {
            invocation.put("arguments", arguments);
        }
        return new MetricInspection.ExampleCall("query_metric", invocation);
    }
}
