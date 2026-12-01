package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Concept;
import com.dati.semantic.domain.model.ConceptRelation;
import com.dati.semantic.domain.model.ConceptRelation.Cardinality;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.po.ConceptPO;
import com.dati.semantic.repository.po.ConceptRelationPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TableRelationPO;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OntologyServiceTest {
    @Mock private ConceptDAO concepts;
    @Mock private ConceptRelationDAO relations;
    @Mock private SubjectTableDAO subjectTables;
    @Mock private TableRelationDAO tableRelations;
    @Mock private ColumnInfoDAO columns;
    @Mock private PermissionService permissions;
    @InjectMocks private OntologyService service;

    @Test
    void createsConceptWithSubjectTableAndColumns() {
        when(subjectTables.findBySubjectIdAndTableId("subject", "work_orders"))
            .thenReturn(Optional.of(table("work_orders")));
        when(columns.existsByTableIdAndName("work_orders", "id")).thenReturn(true);
        when(columns.existsByTableIdAndName("work_orders", "label")).thenReturn(true);
        when(concepts.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        Concept created = service.createConcept("subject",
            new Concept(null, null, "work_order", "Work order", "Manufacturing order",
                List.of("MO"), "work_orders", "id", "label", "author", "author"));

        verify(permissions).requireSubject("subject", Permission.EDIT);
        assertThat(created.subjectId()).isEqualTo("subject");
        assertThat(created.tableId()).isEqualTo("work_orders");
        assertThat(created.synonyms()).containsExactly("MO");
        var saved = ArgumentCaptor.forClass(ConceptPO.class);
        verify(concepts).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getCreatedBy()).isEqualTo("author");
        assertThat(saved.getValue().getUpdatedBy()).isEqualTo("author");
    }

    @Test
    void updatePreservesConceptCreator() {
        var existing = concept("work", "work_orders");
        existing.setCreatedBy("author");
        when(concepts.findByIdAndSubjectId("work", "subject")).thenReturn(Optional.of(existing));
        when(subjectTables.findBySubjectIdAndTableId("subject", "work_orders"))
            .thenReturn(Optional.of(table("work_orders")));
        when(columns.existsByTableIdAndName("work_orders", "id")).thenReturn(true);
        when(concepts.saveAndFlush(existing)).thenReturn(existing);

        service.updateConcept("subject", "work",
            new Concept(null, null, "work_order", "Work order", "Manufacturing order",
                List.of(), "work_orders", "id", null, null, "editor"));

        assertThat(existing.getCreatedBy()).isEqualTo("author");
        assertThat(existing.getUpdatedBy()).isEqualTo("editor");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " \t "})
    void blankDisplayColumnClearsTheExistingMapping(String blank) {
        var existing = concept("work", "work_orders");
        existing.setDisplayColumn("label");
        when(concepts.findByIdAndSubjectId("work", "subject")).thenReturn(Optional.of(existing));
        when(subjectTables.findBySubjectIdAndTableId("subject", "work_orders"))
            .thenReturn(Optional.of(table("work_orders")));
        when(columns.existsByTableIdAndName("work_orders", "id")).thenReturn(true);
        when(concepts.saveAndFlush(existing)).thenReturn(existing);

        var updated = service.updateConcept("subject", "work",
            new Concept(null, null, "work_order", "Work order", "Manufacturing order",
                List.of(), "work_orders", "id", blank, null, "editor"));

        assertThat(updated.displayColumn()).isNull();
        assertThat(existing.getDisplayColumn()).isNull();
    }

    @Test
    void rejectsDuplicateCodeWithinSubject() {
        when(concepts.findBySubjectIdAndCode("subject", "work_order"))
            .thenReturn(Optional.of(concept("existing", "work_orders")));
        assertThatThrownBy(() -> service.createConcept("subject",
            new Concept(null, null, "work_order", "Work order", "Manufacturing order",
                List.of(), "work_orders", "id", null, null, null)))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_CONCEPT_CODE_EXISTS));
        verifyNoInteractions(subjectTables, columns);
    }

    @Test
    void mapsDuplicateCodeDetectedAtFlushWithoutMaskingOtherConstraints() {
        when(subjectTables.findBySubjectIdAndTableId("subject", "work_orders"))
            .thenReturn(Optional.of(table("work_orders")));
        when(columns.existsByTableIdAndName("work_orders", "id")).thenReturn(true);
        var input = new Concept(null, null, "work_order", "Work order", "Manufacturing order",
            List.of(), "work_orders", "id", null, null, null);
        var foreignKeyError = new DataIntegrityViolationException("foreign key",
            new ConstraintViolationException("foreign key", new SQLException("foreign key", "23503"),
                "fk_subject_table"));
        when(concepts.saveAndFlush(any())).thenThrow(
            duplicateKey("uk_semantic_concept_subject_code", "23505"),
            duplicateKey("semantic_concept.uk_semantic_concept_subject_code", "23000"),
            duplicateKey("PUBLIC.UK_SEMANTIC_CONCEPT_SUBJECT_CODE_INDEX_4", "23505"),
            foreignKeyError);

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> service.createConcept("subject", input))
                .isInstanceOfSatisfying(DatiException.class,
                    error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_CONCEPT_CODE_EXISTS));
        }
        assertThatThrownBy(() -> service.createConcept("subject", input)).isSameAs(foreignKeyError);
    }

    private static DataIntegrityViolationException duplicateKey(String constraint, String sqlState) {
        return new DataIntegrityViolationException("duplicate key",
            new ConstraintViolationException("duplicate key", new SQLException("duplicate key", sqlState), constraint));
    }

    @Test
    void acceptsTableRelationInEitherDirectionButRejectsAnUnrelatedJoin() {
        when(concepts.findByIdAndSubjectId("work", "subject")).thenReturn(Optional.of(concept("work", "orders")));
        when(concepts.findByIdAndSubjectId("pass", "subject")).thenReturn(Optional.of(concept("pass", "passes")));
        TableRelationPO join = new TableRelationPO();
        join.setSubjectId("subject");
        join.setFactTableId("passes");
        join.setDimensionTableId("orders");
        when(tableRelations.findById("join")).thenReturn(Optional.of(join));
        when(relations.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        ConceptRelation relation = new ConceptRelation(null, null, "work", "pass", "Contains",
            Cardinality.ONE_TO_MANY, "A work order contains passes", "join", "author", "author");
        assertThat(service.createRelation("subject", relation).cardinality()).isEqualTo(Cardinality.ONE_TO_MANY);
        var saved = ArgumentCaptor.forClass(ConceptRelationPO.class);
        verify(relations).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getCreatedBy()).isEqualTo("author");
        assertThat(saved.getValue().getUpdatedBy()).isEqualTo("author");
        join.setDimensionTableId("other");
        assertThatThrownBy(() -> service.createRelation("subject", relation))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_CONCEPT_RELATION_INVALID));
    }

    private static ConceptPO concept(String id, String tableId) {
        ConceptPO concept = new ConceptPO();
        concept.setId(id);
        concept.setSubjectId("subject");
        concept.setSubjectTable(table(tableId));
        return concept;
    }

    private static SubjectTablePO table(String tableId) {
        SubjectTablePO table = new SubjectTablePO();
        table.setId(tableId + "-association");
        table.setSubjectId("subject");
        table.setTableId(tableId);
        return table;
    }
}
