package com.dati.semantic.domain.model;

import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public record OntologyGraph(List<Node> concepts, List<Edge> relations, List<MetricTag> metricTags) {
    public static final OntologyGraph EMPTY = new OntologyGraph(List.of(), List.of(), List.of());
    public static final int TOOL_LIMIT = 50;

    public record Node(String subjectId, String id, String code, String name, String definition,
                       List<String> synonyms, String tableId, String primaryKeyColumn, String displayColumn) {}
    public record Edge(String subjectId, String id, String fromConceptId, String toConceptId,
                       String name, ConceptRelation.Cardinality cardinality, String definition, String tableRelationId) {}
    public record MetricTag(String subjectId, String metricId, String conceptId) {}

    public OntologyGraph {
        concepts = List.copyOf(concepts);
        relations = List.copyOf(relations);
        metricTags = List.copyOf(metricTags);
    }

    public OntologyGraph select(Predicate<String> includeSubject, int limit) {
        var nodes = concepts.stream().filter(node -> includeSubject.test(node.subjectId())).limit(limit).toList();
        var included = nodes.stream().collect(Collectors.groupingBy(Node::subjectId,
            Collectors.mapping(Node::id, Collectors.toSet())));
        var edges = relations.stream().filter(edge -> {
            var ids = included.get(edge.subjectId());
            return ids != null && ids.contains(edge.fromConceptId()) && ids.contains(edge.toConceptId());
        }).limit(limit).toList();
        var tags = metricTags.stream().filter(tag -> {
            var ids = included.get(tag.subjectId());
            return ids != null && ids.contains(tag.conceptId());
        }).limit(limit).toList();
        return new OntologyGraph(nodes, edges, tags);
    }
}
