package com.dati.mcp.domain.service;

import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpChangeAction;
import com.dati.mcp.domain.model.McpChangeObjectType;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceReleaseSummary;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.semantic.domain.model.OntologyGraph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Finds object-level changes between two snapshot contents and counts them into a release summary. */
final class McpServiceReleaseChanges {

    /** One changed object; {@code before} and {@code after} are snapshot records or the records below. */
    record DetectedChange(McpChangeObjectType objectType, McpChangeAction action, Object before, Object after) {
    }

    /** An added or removed table inside a scope that exists on both sides. */
    record ScopeTableChange(McpDataScopeType scopeType, String referenceId, McpResolvedTable table) {
    }

    /** A concept together with the metrics tagged to it in the same snapshot content. */
    record ConceptState(OntologyGraph.Node node, List<String> metricIds) {
    }

    private McpServiceReleaseChanges() {
    }

    static List<DetectedChange> detect(McpServiceSnapshot.SnapshotContent previous,
                                       McpServiceSnapshot.SnapshotContent next) {
        List<DetectedChange> changes = new ArrayList<>();
        detectBasicInfo(previous, next, changes);
        detectDataScopes(previous, next, changes);
        detectTools(previous, next, changes);
        detectPrompts(previous, next, changes);
        detectMetrics(previous, next, changes);
        detectTableRelations(previous, next, changes);
        detectConcepts(previous, next, changes);
        detectConceptRelations(previous, next, changes);
        return changes;
    }

    static McpServiceReleaseSummary summarize(List<DetectedChange> changes) {
        Map<McpChangeObjectType, Map<McpChangeAction, Integer>> counts = new EnumMap<>(McpChangeObjectType.class);
        for (DetectedChange change : changes) {
            counts.computeIfAbsent(change.objectType(), ignored -> new EnumMap<>(McpChangeAction.class))
                .merge(change.action(), 1, Integer::sum);
        }
        List<McpServiceReleaseSummary.Item> items = new ArrayList<>();
        for (McpChangeObjectType type : McpChangeObjectType.values()) {
            Map<McpChangeAction, Integer> actions = counts.get(type);
            if (actions == null) {
                continue;
            }
            for (McpChangeAction action : McpChangeAction.values()) {
                Integer count = actions.get(action);
                if (count != null && count > 0) {
                    items.add(new McpServiceReleaseSummary.Item(type, action, count));
                }
            }
        }
        return new McpServiceReleaseSummary(false, items);
    }

    /** Absent and blank service descriptions have the same public representation. */
    static String publicDescription(String description) {
        return description == null || description.isBlank() ? null : description;
    }

    static String tableLabel(McpResolvedTable table) {
        String schema = text(table.schema());
        return schema.isEmpty() ? text(table.tableName()) : schema + "." + text(table.tableName());
    }

    static String relationLabel(McpServiceSnapshot.TableRelationDraft relation) {
        return text(relation.factTableName()) + "." + text(relation.factColumn())
            + " → " + text(relation.dimensionTableName()) + "." + text(relation.dimensionColumn());
    }

    static String metricLabel(McpServiceSnapshot.MetricDraft metric) {
        if (!text(metric.name()).isBlank()) {
            return metric.name();
        }
        if (!text(metric.code()).isBlank()) {
            return metric.code();
        }
        return metric.metricId();
    }

    static String conceptLabel(OntologyGraph.Node node) {
        if (!text(node.name()).isBlank()) {
            return node.name();
        }
        if (!text(node.code()).isBlank()) {
            return node.code();
        }
        return node.id();
    }

    // ── basic info ──

    private static void detectBasicInfo(McpServiceSnapshot.SnapshotContent previous,
                                        McpServiceSnapshot.SnapshotContent next,
                                        List<DetectedChange> out) {
        McpServiceSnapshot.ServiceInfo before = previous == null ? null : previous.getServiceInfo();
        McpServiceSnapshot.ServiceInfo after = next == null ? null : next.getServiceInfo();
        if (before == null && after == null) {
            return;
        }
        if (before == null) {
            out.add(new DetectedChange(McpChangeObjectType.BASIC_INFO, McpChangeAction.ADDED, null, after));
            return;
        }
        if (after == null) {
            out.add(new DetectedChange(McpChangeObjectType.BASIC_INFO, McpChangeAction.DELETED, before, null));
            return;
        }
        if (!Objects.equals(before.getName(), after.getName())
            || !Objects.equals(publicDescription(before.getDescription()), publicDescription(after.getDescription()))
            || !Objects.equals(before.getCode(), after.getCode())) {
            out.add(new DetectedChange(McpChangeObjectType.BASIC_INFO, McpChangeAction.MODIFIED, before, after));
        }
    }

    // ── data scope ──

    private static void detectDataScopes(McpServiceSnapshot.SnapshotContent previous,
                                         McpServiceSnapshot.SnapshotContent next,
                                         List<DetectedChange> out) {
        Map<String, McpServiceSnapshot.DataScopeDraft> before = scopesByKey(previous);
        Map<String, McpServiceSnapshot.DataScopeDraft> after = scopesByKey(next);
        for (String key : sortedUnion(before.keySet(), after.keySet())) {
            McpServiceSnapshot.DataScopeDraft old = before.get(key);
            McpServiceSnapshot.DataScopeDraft current = after.get(key);
            if (old == null) {
                out.add(new DetectedChange(McpChangeObjectType.DATA_SCOPE, McpChangeAction.ADDED, null, current));
            } else if (current == null) {
                out.add(new DetectedChange(McpChangeObjectType.DATA_SCOPE, McpChangeAction.DELETED, old, null));
            } else if (scopeConfigChanged(old, current)) {
                out.add(new DetectedChange(McpChangeObjectType.DATA_SCOPE, McpChangeAction.MODIFIED, old, current));
            } else if (current.accessMode() != McpDataScopeAccessMode.SCHEMA_SCOPE) {
                detectScopeTables(current, old.resolvedTables(), current.resolvedTables(), out);
            }
        }
    }

    private static Map<String, McpServiceSnapshot.DataScopeDraft> scopesByKey(
            McpServiceSnapshot.SnapshotContent content) {
        Map<String, McpServiceSnapshot.DataScopeDraft> map = new LinkedHashMap<>();
        for (McpServiceSnapshot.DataScopeDraft scope : items(content == null ? null : content.getDataScopes())) {
            if (scope != null) {
                map.putIfAbsent(scope.scopeType() + "\u0000" + scope.referenceId(), scope);
            }
        }
        return map;
    }

    private static boolean scopeConfigChanged(McpServiceSnapshot.DataScopeDraft before,
                                              McpServiceSnapshot.DataScopeDraft after) {
        return before.accessMode() != after.accessMode()
            || !sortedSchemas(before.allowedSchemas()).equals(sortedSchemas(after.allowedSchemas()));
    }

    private static List<String> sortedSchemas(List<String> schemas) {
        return items(schemas).stream().filter(Objects::nonNull).sorted().toList();
    }

    private static void detectScopeTables(McpServiceSnapshot.DataScopeDraft scope,
                                          List<McpResolvedTable> previous,
                                          List<McpResolvedTable> current,
                                          List<DetectedChange> out) {
        Map<String, McpResolvedTable> before = tablesByKey(previous);
        Map<String, McpResolvedTable> after = tablesByKey(current);
        for (String key : sortedUnion(before.keySet(), after.keySet())) {
            McpResolvedTable old = before.get(key);
            McpResolvedTable now = after.get(key);
            if (old == null) {
                out.add(new DetectedChange(McpChangeObjectType.DATA_SCOPE, McpChangeAction.ADDED, null,
                    new ScopeTableChange(scope.scopeType(), scope.referenceId(), now)));
            } else if (now == null) {
                out.add(new DetectedChange(McpChangeObjectType.DATA_SCOPE, McpChangeAction.DELETED,
                    new ScopeTableChange(scope.scopeType(), scope.referenceId(), old), null));
            }
        }
    }

    private static Map<String, McpResolvedTable> tablesByKey(List<McpResolvedTable> tables) {
        Map<String, McpResolvedTable> map = new LinkedHashMap<>();
        for (McpResolvedTable table : items(tables)) {
            if (table != null) {
                map.putIfAbsent(tableKey(table), table);
            }
        }
        return map;
    }

    private static String tableKey(McpResolvedTable table) {
        return table.dataSourceId() + "\u0000" + table.schema() + "\u0000" + table.tableName();
    }

    // ── tools ──

    private static void detectTools(McpServiceSnapshot.SnapshotContent previous,
                                    McpServiceSnapshot.SnapshotContent next,
                                    List<DetectedChange> out) {
        Map<McpToolType, McpServiceSnapshot.PrebuiltToolDraft> beforePrebuilt = prebuiltByType(previous);
        Map<McpToolType, McpServiceSnapshot.PrebuiltToolDraft> afterPrebuilt = prebuiltByType(next);
        List<McpToolType> types = new ArrayList<>(sortedUnion(beforePrebuilt.keySet(), afterPrebuilt.keySet()));
        types.sort(Comparator.comparingInt(McpToolType::ordinal));
        for (McpToolType type : types) {
            McpServiceSnapshot.PrebuiltToolDraft old = beforePrebuilt.get(type);
            McpServiceSnapshot.PrebuiltToolDraft current = afterPrebuilt.get(type);
            if (old == null) {
                out.add(new DetectedChange(McpChangeObjectType.TOOL, McpChangeAction.ADDED, null, current));
            } else if (current == null) {
                out.add(new DetectedChange(McpChangeObjectType.TOOL, McpChangeAction.DELETED, old, null));
            } else if (old.enabled() != current.enabled()
                || !Objects.equals(configKey(old.config()), configKey(current.config()))) {
                out.add(new DetectedChange(McpChangeObjectType.TOOL, McpChangeAction.MODIFIED, old, current));
            }
        }

        Map<String, McpServiceSnapshot.CustomToolDraft> beforeCustom = customByName(previous);
        Map<String, McpServiceSnapshot.CustomToolDraft> afterCustom = customByName(next);
        for (String name : sortedUnion(beforeCustom.keySet(), afterCustom.keySet())) {
            McpServiceSnapshot.CustomToolDraft old = beforeCustom.get(name);
            McpServiceSnapshot.CustomToolDraft current = afterCustom.get(name);
            if (old == null) {
                out.add(new DetectedChange(McpChangeObjectType.TOOL, McpChangeAction.ADDED, null, current));
            } else if (current == null) {
                out.add(new DetectedChange(McpChangeObjectType.TOOL, McpChangeAction.DELETED, old, null));
            } else if (customToolChanged(old, current)) {
                out.add(new DetectedChange(McpChangeObjectType.TOOL, McpChangeAction.MODIFIED, old, current));
            }
        }
    }

    private static Map<McpToolType, McpServiceSnapshot.PrebuiltToolDraft> prebuiltByType(
            McpServiceSnapshot.SnapshotContent content) {
        Map<McpToolType, McpServiceSnapshot.PrebuiltToolDraft> map = new LinkedHashMap<>();
        for (McpServiceSnapshot.PrebuiltToolDraft tool : items(content == null ? null : content.getPrebuiltTools())) {
            if (tool != null && tool.toolType() != null) {
                map.putIfAbsent(tool.toolType(), tool);
            }
        }
        return map;
    }

    private static Map<String, McpServiceSnapshot.CustomToolDraft> customByName(
            McpServiceSnapshot.SnapshotContent content) {
        Map<String, McpServiceSnapshot.CustomToolDraft> map = new LinkedHashMap<>();
        for (McpServiceSnapshot.CustomToolDraft tool : items(content == null ? null : content.getCustomTools())) {
            if (tool != null && tool.name() != null) {
                map.putIfAbsent(tool.name(), tool);
            }
        }
        return map;
    }

    private static boolean customToolChanged(McpServiceSnapshot.CustomToolDraft before,
                                             McpServiceSnapshot.CustomToolDraft after) {
        return before.toolType() != after.toolType()
            || !Objects.equals(before.title(), after.title())
            || !Objects.equals(before.description(), after.description())
            || before.enabled() != after.enabled()
            || !Objects.equals(configKey(before.config()), configKey(after.config()));
    }

    private static String configKey(ToolConfig config) {
        return config == null ? null : JsonUtils.toJson(config);
    }

    // ── prompts ──

    private static void detectPrompts(McpServiceSnapshot.SnapshotContent previous,
                                      McpServiceSnapshot.SnapshotContent next,
                                      List<DetectedChange> out) {
        Map<String, McpServiceSnapshot.PromptDraft> before = promptsByName(previous);
        Map<String, McpServiceSnapshot.PromptDraft> after = promptsByName(next);
        for (String name : sortedUnion(before.keySet(), after.keySet())) {
            McpServiceSnapshot.PromptDraft old = before.get(name);
            McpServiceSnapshot.PromptDraft current = after.get(name);
            if (old == null) {
                out.add(new DetectedChange(McpChangeObjectType.PROMPT, McpChangeAction.ADDED, null, current));
            } else if (current == null) {
                out.add(new DetectedChange(McpChangeObjectType.PROMPT, McpChangeAction.DELETED, old, null));
            } else if (!Objects.equals(old.description(), current.description())
                || old.enabled() != current.enabled()
                || !Objects.equals(old.content(), current.content())
                || !Objects.equals(items(old.parameters()), items(current.parameters()))) {
                out.add(new DetectedChange(McpChangeObjectType.PROMPT, McpChangeAction.MODIFIED, old, current));
            }
        }
    }

    private static Map<String, McpServiceSnapshot.PromptDraft> promptsByName(
            McpServiceSnapshot.SnapshotContent content) {
        Map<String, McpServiceSnapshot.PromptDraft> map = new LinkedHashMap<>();
        for (McpServiceSnapshot.PromptDraft prompt : items(content == null ? null : content.getPrompts())) {
            if (prompt != null && prompt.name() != null) {
                map.putIfAbsent(prompt.name(), prompt);
            }
        }
        return map;
    }

    // ── metrics ──

    private static void detectMetrics(McpServiceSnapshot.SnapshotContent previous,
                                      McpServiceSnapshot.SnapshotContent next,
                                      List<DetectedChange> out) {
        Map<String, McpServiceSnapshot.MetricDraft> before = metricsById(previous);
        Map<String, McpServiceSnapshot.MetricDraft> after = metricsById(next);
        List<String> ids = new ArrayList<>(sortedUnion(before.keySet(), after.keySet()));
        ids.sort(Comparator.comparing((String id) -> text(metricLabel(metric(before, after, id))))
            .thenComparing(Comparator.naturalOrder()));
        for (String id : ids) {
            McpServiceSnapshot.MetricDraft old = before.get(id);
            McpServiceSnapshot.MetricDraft current = after.get(id);
            if (old == null) {
                out.add(new DetectedChange(McpChangeObjectType.METRIC, McpChangeAction.ADDED, null, current));
            } else if (current == null) {
                out.add(new DetectedChange(McpChangeObjectType.METRIC, McpChangeAction.DELETED, old, null));
            } else if (metricChanged(old, current)) {
                out.add(new DetectedChange(McpChangeObjectType.METRIC, McpChangeAction.MODIFIED, old, current));
            }
        }
    }

    private static McpServiceSnapshot.MetricDraft metric(
            Map<String, McpServiceSnapshot.MetricDraft> before,
            Map<String, McpServiceSnapshot.MetricDraft> after, String id) {
        return after.containsKey(id) ? after.get(id) : before.get(id);
    }

    private static Map<String, McpServiceSnapshot.MetricDraft> metricsById(
            McpServiceSnapshot.SnapshotContent content) {
        Map<String, McpServiceSnapshot.MetricDraft> map = new LinkedHashMap<>();
        for (McpServiceSnapshot.MetricDraft metric : items(content == null ? null : content.getMetrics())) {
            if (metric != null && metric.metricId() != null) {
                map.putIfAbsent(metric.metricId(), metric);
            }
        }
        return map;
    }

    private static boolean metricChanged(McpServiceSnapshot.MetricDraft before,
                                         McpServiceSnapshot.MetricDraft after) {
        return !Objects.equals(before.code(), after.code())
            || !Objects.equals(before.name(), after.name())
            || !Objects.equals(before.description(), after.description())
            || !Objects.equals(items(before.aliases()), items(after.aliases()))
            || !Objects.equals(before.owner(), after.owner())
            || !Objects.equals(before.grain(), after.grain())
            || !Objects.equals(before.timeField(), after.timeField())
            || !Objects.equals(before.timeZone(), after.timeZone())
            || !Objects.equals(items(before.allowedDimensions()), items(after.allowedDimensions()))
            || !Objects.equals(items(before.dimensionMappings()), items(after.dimensionMappings()))
            || !Objects.equals(before.measureExpression(), after.measureExpression())
            || !Objects.equals(before.numeratorExpression(), after.numeratorExpression())
            || !Objects.equals(before.denominatorExpression(), after.denominatorExpression())
            || !Objects.equals(before.permissionDimension(), after.permissionDimension())
            || !Objects.equals(before.factSchema(), after.factSchema())
            || !Objects.equals(before.factTableName(), after.factTableName())
            || !Objects.equals(before.sqlTemplate(), after.sqlTemplate())
            || !Objects.equals(items(before.parameters()), items(after.parameters()))
            || !Objects.equals(before.timeout(), after.timeout())
            || !Objects.equals(before.maxRows(), after.maxRows())
            || !Objects.equals(before.revision(), after.revision())
            || !Objects.equals(before.firstPassDedup(), after.firstPassDedup());
    }

    // ── table relations ──

    private static void detectTableRelations(McpServiceSnapshot.SnapshotContent previous,
                                             McpServiceSnapshot.SnapshotContent next,
                                             List<DetectedChange> out) {
        Map<String, McpServiceSnapshot.TableRelationDraft> before = relationsByKey(previous);
        Map<String, McpServiceSnapshot.TableRelationDraft> after = relationsByKey(next);
        List<String> keys = new ArrayList<>(sortedUnion(before.keySet(), after.keySet()));
        keys.sort(Comparator.comparing((String key) -> relationSortKey(relation(before, after, key))));
        for (String key : keys) {
            McpServiceSnapshot.TableRelationDraft old = before.get(key);
            McpServiceSnapshot.TableRelationDraft current = after.get(key);
            if (old == null) {
                out.add(new DetectedChange(McpChangeObjectType.TABLE_RELATION, McpChangeAction.ADDED, null, current));
            } else if (current == null) {
                out.add(new DetectedChange(McpChangeObjectType.TABLE_RELATION, McpChangeAction.DELETED, old, null));
            } else if (tableRelationChanged(old, current)) {
                out.add(new DetectedChange(McpChangeObjectType.TABLE_RELATION, McpChangeAction.MODIFIED, old, current));
            }
        }
    }

    private static McpServiceSnapshot.TableRelationDraft relation(
            Map<String, McpServiceSnapshot.TableRelationDraft> before,
            Map<String, McpServiceSnapshot.TableRelationDraft> after, String key) {
        return after.containsKey(key) ? after.get(key) : before.get(key);
    }

    private static Map<String, McpServiceSnapshot.TableRelationDraft> relationsByKey(
            McpServiceSnapshot.SnapshotContent content) {
        Map<String, McpServiceSnapshot.TableRelationDraft> map = new LinkedHashMap<>();
        for (McpServiceSnapshot.TableRelationDraft relation : items(content == null ? null : content.getRelations())) {
            if (relation != null) {
                map.putIfAbsent(relationKey(relation), relation);
            }
        }
        return map;
    }

    private static String relationKey(McpServiceSnapshot.TableRelationDraft relation) {
        if (relation.tableRelationId() != null) {
            return "id:" + relation.tableRelationId();
        }
        return "path:" + relation.subjectId() + "\u0000" + relation.factTableId() + "\u0000"
            + relation.factColumn() + "\u0000" + relation.dimensionTableId() + "\u0000"
            + relation.dimensionColumn();
    }

    private static String relationSortKey(McpServiceSnapshot.TableRelationDraft relation) {
        return text(relation.factSchema()) + "\u0000" + text(relation.factTableName()) + "\u0000"
            + text(relation.factColumn()) + "\u0000" + text(relation.dimensionSchema()) + "\u0000"
            + text(relation.dimensionTableName()) + "\u0000" + text(relation.dimensionColumn());
    }

    private static boolean tableRelationChanged(McpServiceSnapshot.TableRelationDraft before,
                                                McpServiceSnapshot.TableRelationDraft after) {
        return !Objects.equals(before.subjectId(), after.subjectId())
            || !Objects.equals(before.factDataSourceId(), after.factDataSourceId())
            || !Objects.equals(before.factSchema(), after.factSchema())
            || !Objects.equals(before.factTableName(), after.factTableName())
            || !Objects.equals(before.factColumn(), after.factColumn())
            || !Objects.equals(before.dimensionDataSourceId(), after.dimensionDataSourceId())
            || !Objects.equals(before.dimensionSchema(), after.dimensionSchema())
            || !Objects.equals(before.dimensionTableName(), after.dimensionTableName())
            || !Objects.equals(before.dimensionColumn(), after.dimensionColumn())
            || !Objects.equals(before.cardinality(), after.cardinality())
            || !Objects.equals(before.owner(), after.owner())
            || !Objects.equals(before.revision(), after.revision())
            || !Objects.equals(before.factKeyUnique(), after.factKeyUnique())
            || !Objects.equals(before.dimensionKeyUnique(), after.dimensionKeyUnique());
    }

    // ── concepts and concept relations ──

    private static void detectConcepts(McpServiceSnapshot.SnapshotContent previous,
                                       McpServiceSnapshot.SnapshotContent next,
                                       List<DetectedChange> out) {
        Map<String, ConceptState> before = conceptsById(previous);
        Map<String, ConceptState> after = conceptsById(next);
        List<String> ids = new ArrayList<>(sortedUnion(before.keySet(), after.keySet()));
        ids.sort(Comparator.comparing((String id) -> conceptSortKey(concept(before, after, id))));
        for (String id : ids) {
            ConceptState old = before.get(id);
            ConceptState current = after.get(id);
            if (old == null) {
                out.add(new DetectedChange(McpChangeObjectType.CONCEPT, McpChangeAction.ADDED, null, current));
            } else if (current == null) {
                out.add(new DetectedChange(McpChangeObjectType.CONCEPT, McpChangeAction.DELETED, old, null));
            } else if (conceptChanged(old, current)) {
                out.add(new DetectedChange(McpChangeObjectType.CONCEPT, McpChangeAction.MODIFIED, old, current));
            }
        }
    }

    private static ConceptState concept(Map<String, ConceptState> before, Map<String, ConceptState> after, String id) {
        return after.containsKey(id) ? after.get(id) : before.get(id);
    }

    private static Map<String, ConceptState> conceptsById(McpServiceSnapshot.SnapshotContent content) {
        OntologyGraph graph = ontology(content);
        Map<String, List<String>> tags = new LinkedHashMap<>();
        for (OntologyGraph.MetricTag tag : graph.metricTags()) {
            if (tag.subjectId() != null && tag.conceptId() != null && tag.metricId() != null) {
                tags.computeIfAbsent(tag.subjectId() + "\u0000" + tag.conceptId(), ignored -> new ArrayList<>())
                    .add(tag.metricId());
            }
        }
        Map<String, ConceptState> map = new LinkedHashMap<>();
        for (OntologyGraph.Node node : graph.concepts()) {
            if (node != null && node.id() != null) {
                List<String> metricIds = tags.getOrDefault(node.subjectId() + "\u0000" + node.id(), List.of())
                    .stream().sorted().toList();
                map.putIfAbsent(node.id(), new ConceptState(node, metricIds));
            }
        }
        return map;
    }

    private static String conceptSortKey(ConceptState state) {
        OntologyGraph.Node node = state.node();
        return text(node.subjectId()) + "\u0000" + text(node.code()) + "\u0000" + text(node.id());
    }

    private static boolean conceptChanged(ConceptState before, ConceptState after) {
        OntologyGraph.Node old = before.node();
        OntologyGraph.Node current = after.node();
        return !Objects.equals(old.subjectId(), current.subjectId())
            || !Objects.equals(old.code(), current.code())
            || !Objects.equals(old.name(), current.name())
            || !Objects.equals(old.definition(), current.definition())
            || !Objects.equals(items(old.synonyms()), items(current.synonyms()))
            || !Objects.equals(old.tableId(), current.tableId())
            || !Objects.equals(old.primaryKeyColumn(), current.primaryKeyColumn())
            || !Objects.equals(old.displayColumn(), current.displayColumn())
            || !Objects.equals(before.metricIds(), after.metricIds());
    }

    private static void detectConceptRelations(McpServiceSnapshot.SnapshotContent previous,
                                               McpServiceSnapshot.SnapshotContent next,
                                               List<DetectedChange> out) {
        Map<String, OntologyGraph.Edge> before = edgesById(previous);
        Map<String, OntologyGraph.Edge> after = edgesById(next);
        List<String> ids = new ArrayList<>(sortedUnion(before.keySet(), after.keySet()));
        ids.sort(Comparator.comparing((String id) -> edgeSortKey(edge(before, after, id))));
        for (String id : ids) {
            OntologyGraph.Edge old = before.get(id);
            OntologyGraph.Edge current = after.get(id);
            if (old == null) {
                out.add(new DetectedChange(McpChangeObjectType.CONCEPT_RELATION, McpChangeAction.ADDED, null, current));
            } else if (current == null) {
                out.add(new DetectedChange(McpChangeObjectType.CONCEPT_RELATION, McpChangeAction.DELETED, old, null));
            } else if (edgeChanged(old, current)) {
                out.add(new DetectedChange(McpChangeObjectType.CONCEPT_RELATION, McpChangeAction.MODIFIED, old, current));
            }
        }
    }

    private static OntologyGraph.Edge edge(Map<String, OntologyGraph.Edge> before,
                                           Map<String, OntologyGraph.Edge> after, String id) {
        return after.containsKey(id) ? after.get(id) : before.get(id);
    }

    private static Map<String, OntologyGraph.Edge> edgesById(McpServiceSnapshot.SnapshotContent content) {
        Map<String, OntologyGraph.Edge> map = new LinkedHashMap<>();
        for (OntologyGraph.Edge edge : ontology(content).relations()) {
            if (edge != null && edge.id() != null) {
                map.putIfAbsent(edge.id(), edge);
            }
        }
        return map;
    }

    private static String edgeSortKey(OntologyGraph.Edge edge) {
        return text(edge.subjectId()) + "\u0000" + text(edge.id());
    }

    private static boolean edgeChanged(OntologyGraph.Edge before, OntologyGraph.Edge after) {
        return !Objects.equals(before.subjectId(), after.subjectId())
            || !Objects.equals(before.fromConceptId(), after.fromConceptId())
            || !Objects.equals(before.toConceptId(), after.toConceptId())
            || !Objects.equals(before.name(), after.name())
            || !Objects.equals(before.cardinality(), after.cardinality())
            || !Objects.equals(before.definition(), after.definition())
            || !Objects.equals(before.tableRelationId(), after.tableRelationId());
    }

    // ── helpers ──

    private static OntologyGraph ontology(McpServiceSnapshot.SnapshotContent content) {
        if (content == null || content.getOntology() == null) {
            return OntologyGraph.EMPTY;
        }
        return content.getOntology();
    }

    private static <T> List<T> items(List<T> values) {
        return values == null ? List.of() : values;
    }

    private static <T extends Comparable<T>> Set<T> sortedUnion(Set<T> before, Set<T> after) {
        Set<T> union = new LinkedHashSet<>(before);
        union.addAll(after);
        List<T> sorted = new ArrayList<>(union);
        sorted.sort(Comparator.nullsFirst(Comparator.<T>naturalOrder()));
        return new LinkedHashSet<>(sorted);
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }
}
