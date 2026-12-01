package com.dati.semantic.repository.po;

import com.dati.base.pojo.BaseResourcePO;
import com.dati.semantic.domain.model.ConceptRelation.Cardinality;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "semantic_concept_relation")
@AttributeOverride(name = "name", column = @Column(name = "name", nullable = false, length = 64))
@AttributeOverride(name = "description", column = @Column(name = "definition", nullable = false, length = 1024))
public class ConceptRelationPO extends BaseResourcePO {
    @Column(nullable = false, length = 64)
    private String subjectId;

    @Column(nullable = false, length = 36)
    private String fromConceptId;

    @Column(nullable = false, length = 36)
    private String toConceptId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private Cardinality cardinality;

    @Column(nullable = false, length = 36)
    private String tableRelationId;
}
