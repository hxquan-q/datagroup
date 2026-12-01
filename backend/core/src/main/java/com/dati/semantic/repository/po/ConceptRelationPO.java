package com.dati.semantic.repository.po;

import com.dati.semantic.domain.model.ConceptRelation.Cardinality;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "semantic_concept_relation")
public class ConceptRelationPO {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(length = 36)
    private String id;

    @Column(nullable = false, length = 64)
    private String subjectId;

    @Column(nullable = false, length = 36)
    private String fromConceptId;

    @Column(nullable = false, length = 36)
    private String toConceptId;

    @Column(nullable = false, length = 64)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private Cardinality cardinality;

    @Column(nullable = false, length = 1024)
    private String definition;

    @Column(nullable = false, length = 36)
    private String tableRelationId;
}
