package com.dati.semantic.domain.model;

import com.fasterxml.jackson.annotation.JsonIgnore;

public record ConceptRelation(String id, String subjectId, String fromConceptId, String toConceptId,
                              String name, Cardinality cardinality, String definition, String tableRelationId,
                              @JsonIgnore String createdBy, @JsonIgnore String updatedBy) {
    public enum Cardinality { ONE_TO_ONE, ONE_TO_MANY, MANY_TO_ONE, MANY_TO_MANY }
}
