package com.dati.semantic.domain.service;

import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.OntologyGraph;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
public class OntologyGraphService {
    private final ConceptDAO concepts;
    private final ConceptRelationDAO relations;
    private final MetricDAO metrics;
    private final PermissionService permissions;

    @Transactional(readOnly = true)
    public OntologyGraph readDraft(String subjectId) {
        permissions.requireSubject(subjectId, Permission.VIEW);
        return buildSnapshot(List.of(subjectId));
    }

    @Transactional(readOnly = true)
    public OntologyGraph buildSnapshot(Collection<String> subjectIds) {
        if (subjectIds.isEmpty()) {
            return OntologyGraph.EMPTY;
        }
        var nodes = concepts.findBySubjectIdIn(subjectIds).stream().map(po ->
            new OntologyGraph.Node(po.getSubjectId(), po.getId(), po.getCode(), po.getName(), po.getDescription(),
                List.copyOf(po.getSynonyms()), po.getSubjectTable().getTableId(), po.getPrimaryKeyColumn(), po.getDisplayColumn()))
            .sorted(Comparator.comparing(OntologyGraph.Node::subjectId).thenComparing(OntologyGraph.Node::code))
            .toList();
        var edges = relations.findBySubjectIdIn(subjectIds).stream().map(po ->
            new OntologyGraph.Edge(po.getSubjectId(), po.getId(), po.getFromConceptId(), po.getToConceptId(),
                po.getName(), po.getCardinality(), po.getDescription(), po.getTableRelationId()))
            .sorted(Comparator.comparing(OntologyGraph.Edge::subjectId).thenComparing(OntologyGraph.Edge::id))
            .toList();
        var tags = metrics.findBySubjectIdIn(subjectIds).stream().filter(po -> po.getConceptId() != null)
            .map(po -> new OntologyGraph.MetricTag(po.getSubjectId(), po.getId(), po.getConceptId()))
            .sorted(Comparator.comparing(OntologyGraph.MetricTag::subjectId).thenComparing(OntologyGraph.MetricTag::metricId))
            .toList();
        return new OntologyGraph(nodes, edges, tags);
    }
}
