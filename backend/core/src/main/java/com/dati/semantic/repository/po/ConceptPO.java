package com.dati.semantic.repository.po;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.util.List;

@Getter
@Setter
@Entity
@Table(name = "semantic_concept")
public class ConceptPO {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(length = 36)
    private String id;

    @Column(nullable = false, length = 64)
    private String subjectId;

    @Column(nullable = false, length = 128)
    private String code;

    @Column(nullable = false, length = 64)
    private String name;

    @Column(nullable = false, length = 1024)
    private String definition;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "json")
    private List<String> synonyms;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "subject_table_id", nullable = false)
    private SubjectTablePO subjectTable;

    @Column(nullable = false, length = 128)
    private String primaryKeyColumn;

    @Column(length = 128)
    private String displayColumn;
}
