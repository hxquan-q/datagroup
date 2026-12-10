package com.dati.semantic.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.model.ColumnInfo;
import com.dati.datasource.domain.model.TableInfo;
import com.dati.datasource.domain.service.ColumnService;
import com.dati.datasource.domain.service.TableService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.TableRelation;
import com.dati.semantic.domain.model.Term;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.TableRelationPO;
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
import static org.mockito.Mockito.times;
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
    @Mock TermService termService;
    @Mock TableRelationService tableRelationService;
    @Mock TableService tableService;
    @Mock ColumnService columnService;
    @Mock PermissionService permissionService;

    private AssistantProposalRegistry registry;
    private SubjectPO subject;

    @BeforeEach
    void setUp() {
        registry = new AssistantProposalRegistry(List.of(new SemanticAssistantProposals(subjectDAO, termDAO,
            tableRelationDAO, columnInfoDAO, tableInfoDAO, termService, tableRelationService, tableService,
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
    @DisplayName("a relation draft the create checks would reject fails while drafting, before any card exists")
    void relationCreateRunsTheCreateChecksWhileDrafting() {
        doThrow(new DatiException(ErrorCode.INVALID_PARAMETER, "unsupported cardinality: N:1"))
            .when(tableRelationService).validateNewRelation(eq("s-1"), any());

        assertThatThrownBy(() -> propose("relation_create", "s-1", Map.of(
            "fact_table_id", "t-1", "fact_column", "product_id",
            "dimension_table_id", "t-2", "dimension_column", "id", "cardinality", "N:1")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER));
        var captor = ArgumentCaptor.forClass(TableRelation.class);
        verify(tableRelationService).validateNewRelation(eq("s-1"), captor.capture());
        assertThat(captor.getValue().getCardinality()).isEqualTo("N:1");
        assertThat(captor.getValue().getFactTableId()).isEqualTo("t-1");
    }

    @Test
    @DisplayName("a subject the user cannot edit gets no term draft")
    void termCreateWithoutPermissionDraftsNothing() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService)
            .requireSubject(subject, Permission.EDIT);

        assertThatThrownBy(() -> propose("term_create", "s-1", Map.of("name", "FPY")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        verifyNoInteractions(termService);
    }

    @Test
    @DisplayName("table_update writes one field through TableService and keeps the other unless the table changed")
    void tableUpdateKeepsTheOtherField() {
        var table = new TableInfoPO();
        table.setId("t-1");
        table.setDataSourceId("ds-1");
        table.setSchema("mes");
        table.setName("work_orders");
        table.setDescription("old");
        table.setAliases(List.of("WO"));
        table.setUpdatedAt(Instant.EPOCH);
        when(tableInfoDAO.findById("t-1")).thenReturn(Optional.of(table));
        when(tableInfoDAO.lockById("t-1")).thenReturn(Optional.of(table));
        var describe = propose("table_update", "t-1", Map.of("field", "description", "value", "生产工单"));
        var alias = propose("table_update", "t-1", Map.of("field", "aliases", "value", "工单, 工单表"));
        assertThat(describe.targetName()).isEqualTo("mes.work_orders");
        assertThat(alias.currentValue()).isEqualTo("WO");
        verifyNoInteractions(tableService);

        table.setDescription("edited elsewhere");
        assertConflict(describe);
        verifyNoInteractions(tableService);

        table.setDescription("old");
        assertThat(registry.apply(describe, null)).isNull();
        assertThat(registry.apply(alias, null)).isNull();
        var captor = ArgumentCaptor.forClass(TableInfo.class);
        verify(tableService, times(2)).updateTable(eq("ds-1"), eq("t-1"), captor.capture());
        assertThat(captor.getAllValues().get(0).getDescription()).isEqualTo("生产工单");
        assertThat(captor.getAllValues().get(0).getAliases()).containsExactly("WO");
        assertThat(captor.getAllValues().get(1).getDescription()).isEqualTo("old");
        assertThat(captor.getAllValues().get(1).getAliases()).containsExactly("工单", "工单表");
    }

    @Test
    @DisplayName("table_update needs EDIT on the table's datasource")
    void tableUpdateWithoutPermissionDraftsNothing() {
        var table = new TableInfoPO();
        table.setId("t-1");
        table.setDataSourceId("ds-1");
        table.setName("work_orders");
        when(tableInfoDAO.findById("t-1")).thenReturn(Optional.of(table));
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService)
            .requireDataSource("ds-1", Permission.EDIT);

        assertThatThrownBy(() -> propose("table_update", "t-1", Map.of("field", "description", "value", "x")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
    }

    @Test
    @DisplayName("relation_update sends only the proposed field, rejects unknown cardinalities and stale relations")
    void relationUpdateChangesOneField() {
        var relation = new TableRelationPO();
        relation.setId("rel-1");
        relation.setSubjectId("s-1");
        relation.setFactColumn("product_id");
        relation.setDimensionColumn("id");
        relation.setCardinality("MANY_TO_ONE");
        relation.setRevision(1);
        relation.setUpdatedAt(Instant.EPOCH);
        when(tableRelationDAO.findById("rel-1")).thenReturn(Optional.of(relation));
        assertThatThrownBy(() -> propose("relation_update", "rel-1", Map.of("field", "cardinality", "value", "MANY")))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT));

        var proposal = propose("relation_update", "rel-1", Map.of("field", "cardinality", "value", "ONE_TO_ONE"));
        assertThat(proposal.currentValue()).isEqualTo("MANY_TO_ONE");
        relation.setRevision(2);
        assertConflict(proposal);
        verifyNoInteractions(tableRelationService);

        relation.setRevision(1);
        assertThat(registry.apply(proposal, null)).isNull();
        var captor = ArgumentCaptor.forClass(TableRelation.class);
        verify(tableRelationService).updateRelation(eq("rel-1"), captor.capture());
        assertThat(captor.getValue().getCardinality()).isEqualTo("ONE_TO_ONE");
        assertThat(captor.getValue().getFactColumn()).isNull();
        assertThat(captor.getValue().getDimensionColumn()).isNull();
        assertThat(captor.getValue().getDescription()).isNull();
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
