package com.dati.semantic.repository.mapper;

import com.dati.semantic.domain.model.Concept;
import com.dati.semantic.domain.model.ConceptRelation;
import com.dati.semantic.repository.po.ConceptPO;
import com.dati.semantic.repository.po.ConceptRelationPO;
import com.dati.semantic.repository.po.SubjectTablePO;

import java.util.List;

public final class OntologyMapper {
    private OntologyMapper() {
    }

    public static Concept toConcept(ConceptPO po) {
        return new Concept(po.getId(), po.getSubjectId(), po.getCode(), po.getName(), po.getDescription(),
            List.copyOf(po.getSynonyms()), po.getSubjectTable().getTableId(), po.getPrimaryKeyColumn(), po.getDisplayColumn(),
            po.getCreatedBy(), po.getUpdatedBy());
    }

    public static void applyConcept(ConceptPO po, Concept concept, SubjectTablePO subjectTable) {
        po.setCode(concept.code());
        po.setName(concept.name());
        po.setDescription(concept.definition());
        if (po.getId() == null) {
            po.setCreatedBy(concept.createdBy());
        }
        po.setUpdatedBy(concept.updatedBy());
        po.setSynonyms(concept.synonyms() == null ? List.of() : List.copyOf(concept.synonyms()));
        po.setSubjectTable(subjectTable);
        po.setPrimaryKeyColumn(concept.primaryKeyColumn());
        po.setDisplayColumn(concept.displayColumn());
    }

    public static ConceptRelation toRelation(ConceptRelationPO po) {
        return new ConceptRelation(po.getId(), po.getSubjectId(), po.getFromConceptId(), po.getToConceptId(),
            po.getName(), po.getCardinality(), po.getDescription(), po.getTableRelationId(),
            po.getCreatedBy(), po.getUpdatedBy());
    }

    public static void applyRelation(ConceptRelationPO po, ConceptRelation relation) {
        po.setFromConceptId(relation.fromConceptId());
        po.setToConceptId(relation.toConceptId());
        po.setName(relation.name());
        po.setCardinality(relation.cardinality());
        po.setDescription(relation.definition());
        if (po.getId() == null) {
            po.setCreatedBy(relation.createdBy());
        }
        po.setUpdatedBy(relation.updatedBy());
        po.setTableRelationId(relation.tableRelationId());
    }
}
