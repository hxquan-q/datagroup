package com.dati.semantic.domain.model;

import java.util.List;
import java.util.Comparator;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
        return select(concepts.stream().filter(node -> includeSubject.test(node.subjectId())), metricTags.stream(), limit);
    }

    public OntologyGraph forMetric(String subjectId, String metricId, int limit) {
        var tag = metricTags.stream()
            .filter(item -> subjectId.equals(item.subjectId()) && metricId.equals(item.metricId()))
            .findFirst();
        if (tag.isEmpty()) return select(subjectId::equals, limit);
        var owningTag = tag.get();
        var nodes = concepts.stream().filter(node -> subjectId.equals(node.subjectId()))
            .sorted(Comparator.comparing(node -> !owningTag.conceptId().equals(node.id())));
        var tags = Stream.concat(Stream.of(owningTag), metricTags.stream().filter(item -> !owningTag.equals(item)));
        return select(nodes, tags, limit);
    }

    private OntologyGraph select(Stream<Node> candidates, Stream<MetricTag> candidateTags, int limit) {
        var nodes = candidates.limit(limit).toList();
        var included = nodes.stream().collect(Collectors.groupingBy(Node::subjectId,
            Collectors.mapping(Node::id, Collectors.toSet())));
        var edges = relations.stream().filter(edge -> {
            var ids = included.get(edge.subjectId());
            return ids != null && ids.contains(edge.fromConceptId()) && ids.contains(edge.toConceptId());
        }).limit(limit).toList();
        var tags = candidateTags.filter(tag -> {
            var ids = included.get(tag.subjectId());
            return ids != null && ids.contains(tag.conceptId());
        }).limit(limit).toList();
        return new OntologyGraph(nodes, edges, tags);
    }
}
