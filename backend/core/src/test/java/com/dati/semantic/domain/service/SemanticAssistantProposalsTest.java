package com.dati.semantic.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.model.ColumnInfo;
import com.dati.datasource.domain.service.ColumnService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Subject;
import com.dati.semantic.domain.model.TableRelation;
import com.dati.semantic.domain.model.Term;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.TermPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("SemanticAssistantProposals tests")
class SemanticAssistantProposalsTest {

    @Mock SubjectDAO subjectDAO;
    @Mock TermDAO termDAO;
    @Mock TableRelationDAO tableRelationDAO;
    @Mock ColumnInfoDAO columnInfoDAO;
    @Mock TableInfoDAO tableInfoDAO;
    @Mock SubjectService subjectService;
    @Mock TermService termService;
    @Mock TableRelationService tableRelationService;
    @Mock ColumnService columnService;
    @Mock PermissionService permissionService;

    private AssistantProposalRegistry registry;
    private SubjectPO subject;

    @BeforeEach
    void setUp() {
        registry = new AssistantProposalRegistry(List.of(new SemanticAssistantProposals(subjectDAO, termDAO,
            tableRelationDAO, columnInfoDAO, tableInfoDAO, subjectService, termService, tableRelationService,
            columnService, permissionService)));
        var user = new User();
        user.setId("u1");
        user.setName("admin");
        RequestContext.setUser(user);
        subject = new SubjectPO();
        subject.setId("s-1");
        subject.setName("Manufacturing");
        subject.setUpdatedAt(Instant.EPOCH);
        when(subjectDAO.findById("s-1")).thenReturn(Optional.of(subject));
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    private Proposal propose(String kind, String targetId, Map<String, Object> payload) {
        return registry.propose(kind, targetId, JsonUtils.parseJson(JsonUtils.toJson(payload)), "reason");
    }

    private void assertConflict(Proposal proposal) {
        assertThatThrownBy(() -> registry.apply(proposal, null)).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_CONFLICT));
    }

    @Test
    @DisplayName("term_create writes nothing until confirmed, then creates the term and returns its id")
    void termCreateReturnsTheNewId() {
        var proposal = propose("term_create", "s-1",
            Map.of("name", "一次通过率", "description", "首次检验合格比率", "aliases", List.of("FPY")));
        verifyNoInteractions(termService);

        var created = new Term();
        created.setId("term-new");
        when(termService.createTerm(any())).thenReturn(created);
        assertThat(registry.apply(proposal, null)).isEqualTo("term-new");
        var captor = ArgumentCaptor.forClass(Term.class);
        verify(termService).createTerm(captor.capture());
        assertThat(captor.getValue().getSubjectId()).isEqualTo("s-1");
        assertThat(captor.getValue().getName()).isEqualTo("一次通过率");
        assertThat(captor.getValue().getAliases()).containsExactly("FPY");
    }

    @Test
    @DisplayName("relation_create creates the join through TableRelationService and returns its id")
    void relationCreateReturnsTheNewId() {
        var proposal = propose("relation_create", "s-1", Map.of(
            "fact_table_id", "t-1", "fact_column", "product_id",
            "dimension_table_id", "t-2", "dimension_column", "id", "cardinality", "MANY_TO_ONE"));
        var created = new TableRelation();
        created.setId("rel-new");
        when(tableRelationService.createRelation(eq("s-1"), any())).thenReturn(created);

        assertThat(registry.apply(proposal, null)).isEqualTo("rel-new");
        var captor = ArgumentCaptor.forClass(TableRelation.class);
        verify(tableRelationService).createRelation(eq("s-1"), captor.capture());
        assertThat(captor.getValue().getFactColumn()).isEqualTo("product_id");
        assertThat(captor.getValue().getDimensionColumn()).isEqualTo("id");
    }

    @Test
    @DisplayName("subject_create needs the datasource id, records the owner and returns the subject id")
    void subjectCreateRecordsOwnerAndReturnsTheNewId() {
        assertThatThrownBy(() -> propose("subject_create", "", Map.of("name", "Sales")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT));

        var proposal = propose("subject_create", "ds-1", Map.of("name", "Sales", "description", "Sales analytics"));
        var created = new Subject();
        created.setId("subject-new");
        when(subjectService.createSubject(any())).thenReturn(created);

        assertThat(registry.apply(proposal, null)).isEqualTo("subject-new");
        var captor = ArgumentCaptor.forClass(Subject.class);
        verify(subjectService).createSubject(captor.capture());
        assertThat(captor.getValue().getDatasourceId()).isEqualTo("ds-1");
        assertThat(captor.getValue().getCreatedBy()).isEqualTo("u1");
    }

    @Test
    @DisplayName("subject_update changes one field and keeps the stored aliases")
    void subjectUpdateKeepsAliases() {
        var proposal = propose("subject_update", "s-1", Map.of("field", "description", "value", "Updated desc"));

        assertThat(registry.apply(proposal, null)).isNull();
        var captor = ArgumentCaptor.forClass(Subject.class);
        verify(subjectService).updateSubject(eq("s-1"), captor.capture());
        assertThat(captor.getValue().getAliases()).isNull();
        assertThat(captor.getValue().getDescription()).isEqualTo("Updated desc");
    }

    @Test
    @DisplayName("a subject the user cannot edit gets no draft")
    void subjectUpdateWithoutPermissionDraftsNothing() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService)
            .requireSubject(subject, Permission.EDIT);

        assertThatThrownBy(() -> propose("subject_update", "s-1", Map.of("field", "name", "value", "Sales")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        verifyNoInteractions(subjectService);
    }

    @Test
    @DisplayName("a subject edited after the draft is not overwritten")
    void staleSubjectUpdateConflicts() {
        var proposal = propose("subject_update", "s-1", Map.of("field", "name", "value", "Sales"));
        subject.setUpdatedAt(Instant.EPOCH.plusSeconds(1));

        assertConflict(proposal);
        verifyNoInteractions(subjectService);
    }

    @Test
    @DisplayName("column_update writes the description through ColumnService unless the column changed meanwhile")
    void columnUpdateChecksTheColumnVersion() {
        var column = new ColumnInfoPO();
        column.setId("c-1");
        column.setTableId("t-1");
        column.setName("status");
        column.setDescription("old");
        column.setUpdatedAt(Instant.EPOCH);
        var table = new TableInfoPO();
        table.setId("t-1");
        table.setDataSourceId("ds-1");
        table.setName("work_orders");
        when(columnInfoDAO.findById("c-1")).thenReturn(Optional.of(column));
        when(columnInfoDAO.lockById("c-1")).thenReturn(Optional.of(column));
        when(tableInfoDAO.findById("t-1")).thenReturn(Optional.of(table));
        var proposal = propose("column_update", "c-1", Map.of("field", "description", "value", "工单状态：0待产 1生产中 2完工"));

        column.setDescription("edited elsewhere");
        assertConflict(proposal);
        verifyNoInteractions(columnService);

        column.setDescription("old");
        assertThat(registry.apply(proposal, null)).isNull();
        var captor = ArgumentCaptor.forClass(ColumnInfo.class);
        verify(columnService).updateColumn(eq("ds-1"), eq("t-1"), eq("c-1"), captor.capture());
        assertThat(captor.getValue().getDescription()).isEqualTo("工单状态：0待产 1生产中 2完工");
    }

    @Test
    @DisplayName("a term edited after a delete was drafted is not deleted")
    void staleTermDeleteConflicts() {
        var term = new TermPO();
        term.setId("term-1");
        term.setSubjectId("s-1");
        term.setName("FPY");
        term.setUpdatedAt(Instant.EPOCH);
        when(termDAO.findById("term-1")).thenReturn(Optional.of(term));
        when(termDAO.lockById("term-1")).thenReturn(Optional.of(term));
        var proposal = propose("term_delete", "term-1", Map.of());
        term.setUpdatedAt(Instant.EPOCH.plusSeconds(1));

        assertConflict(proposal);
        verifyNoInteractions(termService);
    }
}
