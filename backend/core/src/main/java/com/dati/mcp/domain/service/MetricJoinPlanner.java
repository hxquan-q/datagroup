package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.TableRelationDraft;
import com.dati.mcp.server.pojo.MetricInspection.JoinPath;
import com.dati.mcp.server.pojo.MetricInspection.JoinPlan;
import com.dati.mcp.server.pojo.MetricInspection.JoinRejection;
import com.dati.mcp.server.pojo.MetricInspection.JoinRejectionCode;
import com.dati.mcp.server.pojo.MetricInspection.JoinStep;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.OntologyGraph;
import com.dati.semantic.domain.model.OntologyGraph.Edge;
import com.dati.semantic.domain.model.OntologyGraph.Node;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static com.dati.mcp.domain.service.StructuredMetricSqlBuilder.isIdentifier;
import static com.dati.mcp.server.pojo.MetricInspection.JoinRejectionCode.*;

final class MetricJoinPlanner {
    private static final int MAX_HOPS = 3;
    private static final int MAX_VISITS = 1000;
    private final MetricDraft metric;
    private final McpResolvedTable fact;
    private final List<TableRelationDraft> relations;
    private final Map<String, Node> nodes = new HashMap<>();
    private final Map<String, List<Arc>> neighbors = new HashMap<>();
    private final Map<String, McpResolvedTable> coordinates = new HashMap<>();
    private final List<OntologyGraph.MetricTag> tags;
    private final boolean ambiguousTables;
    private final Set<McpResolvedTable> scope;

    MetricJoinPlanner(MetricDraft metric, List<TableRelationDraft> relations, OntologyGraph graph,
                      Set<McpResolvedTable> scope) {
        this.metric = metric;
        this.fact = new McpResolvedTable(metric.dataSourceId(), metric.factSchema(), metric.factTableName());
        this.relations = relations.stream().filter(r -> Objects.equals(metric.subjectId(), r.subjectId())
            && Objects.equals(metric.dataSourceId(), r.factDataSourceId())
            && Objects.equals(metric.dataSourceId(), r.dimensionDataSourceId())).toList();
        this.scope = scope;
        tags = graph.metricTags().stream().filter(tag -> Objects.equals(metric.subjectId(), tag.subjectId())
            && Objects.equals(metric.metricId(), tag.metricId())).toList();
        ambiguousTables = !indexGraph(graph);
    }

    static Set<McpResolvedTable> scope(MetricDraft metric, List<McpServiceDataScope> items) {
        return items.stream().filter(item -> item.getScopeType() == McpDataScopeType.SUBJECT
                && Objects.equals(item.getReferenceId(), metric.subjectId()))
            .flatMap(item -> item.getResolvedTables().stream()).collect(Collectors.toSet());
    }

    record Resolution(JoinPath path, JoinRejection rejection) {}
    private record Arc(Node from, Node to, Edge edge, boolean reversedEdge, TableRelationDraft relation,
                       boolean reversedRelation) {}
    private record Failure(JoinRejectionCode code, int step) {}
    private record Visit(Node node, Set<String> visited, List<JoinStep> steps, Failure failure) {}

    Optional<InspectMetricExecutor.PermissionBinding> permissionBinding() {
        if (!StructuredMetricSqlBuilder.isStructured(metric) || !isIdentifier(metric.permissionDimension())) {
            return Optional.empty();
        }
        var mapping = StructuredMetricSqlBuilder.dimensionMappings(metric).get(metric.permissionDimension());
        if (mapping == null) return Optional.empty();
        var resolution = resolve(mapping);
        if (resolution.rejection() != null) return Optional.empty();
        return Optional.of(new InspectMetricExecutor.PermissionBinding(
            fact, target(mapping), mapping.getColumn(), resolution.path().steps()));
    }

    JoinPlan inspect() {
        var paths = new ArrayList<JoinPath>();
        var rejections = new ArrayList<JoinRejection>();
        if (StructuredMetricSqlBuilder.isStructured(metric)) {
            for (var dimension : StructuredMetricSqlBuilder.dimensionMappings(metric).values()) {
                var result = resolve(dimension);
                if (result.rejection() != null) rejections.add(result.rejection());
                else if (!result.path().steps().isEmpty()) paths.add(result.path());
            }
        }
        return new JoinPlan(List.copyOf(paths), List.copyOf(rejections));
    }

    private McpResolvedTable target(MetricDimension mapping) {
        String schema = mapping.getSchema();
        return new McpResolvedTable(metric.dataSourceId(), schema == null || schema.isBlank() ? metric.factSchema() : schema,
            mapping.getTableName());
    }

    Resolution resolve(MetricDimension mapping) {
        String name = mapping.getName();
        var target = target(mapping);
        if (!valid(fact) || !valid(target) || !isIdentifier(mapping.getColumn())) {
            return rejected(name, INVALID_JOIN_COLUMN, List.of());
        }
        if (matches(fact, target)) return new Resolution(new JoinPath(name, List.of()), null);
        var direct = new ArrayList<JoinPath>();
        for (var row : relations) {
            boolean reverse = matches(fact, right(row)) && matches(target, left(row));
            if (reverse || matches(fact, left(row)) && matches(target, right(row))) {
                direct.add(new JoinPath(name, List.of(step(row, reverse, directArc(row, reverse)))));
            }
        }
        if (direct.size() > 1) return rejected(name, AMBIGUOUS_ONE_HOP, direct);
        if (!direct.isEmpty()) {
            var path = direct.getFirst();
            var problem = issue(path.steps().getFirst(), null);
            return problem == null ? new Resolution(path, null) : rejected(name, problem, direct, 1);
        }
        return traverse(name, target);
    }

    private Arc directArc(TableRelationDraft row, boolean reverse) {
        if (tags.size() != 1 || ambiguousTables) return null;
        var arcs = neighbors.getOrDefault(tags.getFirst().conceptId(), List.of()).stream()
            .filter(arc -> row.equals(arc.relation()) && arc.reversedRelation() == reverse).toList();
        return arcs.size() == 1 ? arcs.getFirst() : null;
    }

    private boolean indexGraph(OntologyGraph graph) {
        if (tags.isEmpty()) return true;
        for (var node : graph.concepts()) {
            if (Objects.equals(metric.subjectId(), node.subjectId()) && node.tableId() != null) nodes.put(node.id(), node);
        }
        var byId = new HashMap<String, TableRelationDraft>();
        for (var row : relations) {
            if (row.tableRelationId() == null || row.tableRelationId().isBlank()) continue;
            if (byId.put(row.tableRelationId(), row) != null
                || !bind(coordinates, row.factTableId(), left(row))
                || !bind(coordinates, row.dimensionTableId(), right(row))) {
                return false;
            }
        }
        if (new HashSet<>(coordinates.values()).size() != coordinates.size()) return false;
        graph.relations().stream().filter(e -> Objects.equals(metric.subjectId(), e.subjectId())
                && byId.containsKey(e.tableRelationId()))
            .sorted(Comparator.comparing(Edge::tableRelationId).thenComparing(Edge::id))
            .forEach(e -> {
                var from = nodes.get(e.fromConceptId());
                var to = nodes.get(e.toConceptId());
                var row = byId.get(e.tableRelationId());
                if (from == null || to == null) return;
                boolean reversed = from.tableId().equals(row.dimensionTableId()) && to.tableId().equals(row.factTableId());
                if (!reversed && !(from.tableId().equals(row.factTableId()) && to.tableId().equals(row.dimensionTableId()))) return;
                neighbors.computeIfAbsent(from.id(), key -> new ArrayList<>()).add(new Arc(from, to, e, false, row, reversed));
                neighbors.computeIfAbsent(to.id(), key -> new ArrayList<>()).add(new Arc(to, from, e, true, row, !reversed));
            });
        return true;
    }

    private Resolution traverse(String name, McpResolvedTable target) {
        if (tags.isEmpty()) return rejected(name, MISSING_ONE_HOP, List.of());
        if (tags.size() != 1 || ambiguousTables) return rejected(name, AMBIGUOUS_PATH, List.of());
        if (!scope.contains(fact) || !scope.contains(target)) return rejected(name, OUT_OF_SCOPE, List.of());
        Node start = nodes.get(tags.getFirst().conceptId());
        if (start == null || !matches(fact, coordinates.get(start.tableId()))) {
            return rejected(name, MISSING_PATH, List.of());
        }
        var queue = new ArrayDeque<Visit>();
        queue.add(new Visit(start, Set.of(start.tableId()), List.of(), null));
        var candidates = new LinkedHashMap<List<String>, JoinPath>();
        Resolution unsafe = null;
        int visits = 0;
        while (!queue.isEmpty()) {
            Visit visit = queue.remove();
            for (Arc arc : neighbors.getOrDefault(visit.node().id(), List.of())) {
                if (++visits > MAX_VISITS) return rejected(name, SEARCH_LIMIT, List.of());
                String id = arc.to().tableId();
                if (visit.visited().contains(id)) continue;
                var table = coordinates.get(id);
                if (!scope.contains(table)) {
                    if (unsafe == null) unsafe = rejected(name, OUT_OF_SCOPE, List.of());
                    continue;
                }
                JoinStep step = step(arc.relation(), arc.reversedRelation(), arc);
                var steps = new ArrayList<>(visit.steps());
                steps.add(step);
                var failure = visit.failure();
                if (failure == null) {
                    var problem = issue(step, arc);
                    if (problem != null) failure = new Failure(problem, steps.size());
                }
                if (matches(target, table)) {
                    var path = new JoinPath(name, List.copyOf(steps));
                    if (failure != null) {
                        if (unsafe == null) unsafe = rejected(name, failure.code(), List.of(path), failure.step());
                    } else {
                        candidates.putIfAbsent(steps.stream().map(JoinStep::tableRelationId).toList(), path);
                        if (candidates.size() > 1) return rejected(name, AMBIGUOUS_PATH, List.copyOf(candidates.values()));
                    }
                } else if (steps.size() < MAX_HOPS) {
                    var visited = new HashSet<>(visit.visited());
                    visited.add(id);
                    queue.add(new Visit(arc.to(), visited, steps, failure));
                }
            }
        }
        if (!candidates.isEmpty()) return new Resolution(candidates.firstEntry().getValue(), null);
        return unsafe != null ? unsafe : rejected(name, MISSING_PATH, List.of());
    }

    private static boolean bind(Map<String, McpResolvedTable> coordinates, String id, McpResolvedTable table) {
        var existing = coordinates.putIfAbsent(id, table);
        return existing == null || existing.equals(table);
    }

    private static McpResolvedTable left(TableRelationDraft r) {
        return new McpResolvedTable(r.factDataSourceId(), r.factSchema(), r.factTableName());
    }

    private static McpResolvedTable right(TableRelationDraft r) {
        return new McpResolvedTable(r.dimensionDataSourceId(), r.dimensionSchema(), r.dimensionTableName());
    }

    private static boolean valid(McpResolvedTable table) {
        return isIdentifier(table.tableName()) && (table.schema() == null || table.schema().isBlank() || isIdentifier(table.schema()));
    }

    private static boolean matches(McpResolvedTable a, McpResolvedTable b) {
        return b != null && Objects.equals(a.dataSourceId(), b.dataSourceId())
            && Objects.toString(a.schema(), "").equalsIgnoreCase(Objects.toString(b.schema(), ""))
            && a.tableName().equalsIgnoreCase(b.tableName());
    }

    private static String oriented(String cardinality, boolean reverse) {
        if (reverse && "MANY_TO_ONE".equals(cardinality)) return "ONE_TO_MANY";
        if (reverse && "ONE_TO_MANY".equals(cardinality)) return "MANY_TO_ONE";
        return cardinality;
    }

    private static JoinStep step(TableRelationDraft row, boolean reverse, Arc arc) {
        var from = reverse ? right(row) : left(row);
        var to = reverse ? left(row) : right(row);
        return new JoinStep(row.tableRelationId(), arc == null ? null : arc.edge().name(),
            arc == null ? null : arc.from().name(), arc == null ? null : arc.to().name(),
            from.schema(), from.tableName(), reverse ? row.dimensionColumn() : row.factColumn(),
            to.schema(), to.tableName(), reverse ? row.factColumn() : row.dimensionColumn(),
            oriented(row.cardinality(), reverse));
    }

    private static JoinRejectionCode issue(JoinStep step, Arc arc) {
        if ("ONE_TO_MANY".equals(step.cardinality()) || "MANY_TO_MANY".equals(step.cardinality())) return FAN_OUT;
        if (!"ONE_TO_ONE".equals(step.cardinality()) && !"MANY_TO_ONE".equals(step.cardinality())) return UNKNOWN_CARDINALITY;
        if (!isIdentifier(step.factColumn()) || !isIdentifier(step.dimensionColumn())) return INVALID_JOIN_COLUMN;
        if (arc == null) return null;
        if (!valid(left(arc.relation())) || !valid(right(arc.relation()))) return INVALID_JOIN_COLUMN;
        if (arc.edge().cardinality() == null) return UNKNOWN_CARDINALITY;
        if (!step.cardinality().equals(oriented(arc.edge().cardinality().name(), arc.reversedEdge()))) return CARDINALITY_CONFLICT;
        if (!(arc.reversedRelation() ? arc.relation().factKeyUnique() : arc.relation().dimensionKeyUnique())) {
            return UNPROVEN_UNIQUENESS;
        }
        return null;
    }

    private static Resolution rejected(String dimension, JoinRejectionCode code, List<JoinPath> paths) {
        return rejected(dimension, code, paths, null);
    }

    private static Resolution rejected(String dimension, JoinRejectionCode code, List<JoinPath> paths, Integer failedStep) {
        String message = switch (code) {
            case MISSING_ONE_HOP -> "No confirmed one-hop table relation or tagged fact concept";
            case AMBIGUOUS_ONE_HOP -> "Multiple confirmed relations connect the tables; keep one governed join path";
            case FAN_OUT -> "Relation can duplicate fact rows and cannot be used for metric aggregation";
            case INVALID_JOIN_COLUMN -> "The fact join column, target column and table names must be SQL identifiers";
            case MISSING_PATH -> "No confirmed path within three joins";
            case AMBIGUOUS_PATH -> "Multiple governed join paths are available";
            case UNPROVEN_UNIQUENESS -> "The target join key has no single-column uniqueness evidence";
            case UNKNOWN_CARDINALITY -> "The join cardinality is unknown";
            case CARDINALITY_CONFLICT -> "The concept and physical join cardinalities disagree";
            case SEARCH_LIMIT -> "The join search exceeded its edge budget";
            case OUT_OF_SCOPE -> "The join path is unavailable in this scope";
        };
        return new Resolution(null, new JoinRejection(dimension, code, message, paths, failedStep));
    }
}
