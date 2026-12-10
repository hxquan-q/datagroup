package com.dati.semantic.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.UserGroupService;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.TermRelationType;
import com.dati.semantic.domain.model.ConceptRelation;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.dao.TermRelationDAO;
import com.dati.semantic.repository.dao.ValidationCaseDAO;
import com.dati.semantic.repository.mapper.TermRelationMapper;
import com.dati.semantic.repository.po.ConceptPO;
import com.dati.semantic.repository.po.ConceptRelationPO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TableRelationPO;
import com.dati.semantic.repository.po.TermPO;
import com.dati.semantic.repository.po.TermRelationPO;
import com.dati.semantic.repository.po.ValidationCasePO;
import com.dati.semantic.search.SemanticSearchEngine;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;

@DataJpaTest
@ActiveProfiles("test")
@Import({SubjectService.class, SubjectAssistantProposals.class})
@DisplayName("SubjectAssistantProposals tests")
class SubjectAssistantProposalsTest {

    @Autowired SubjectAssistantProposals handler;
    @Autowired SubjectDAO subjects;
    @Autowired SubjectTableDAO subjectTables;
    @Autowired TableInfoDAO tables;
    @Autowired TermDAO terms;
    @Autowired TermRelationDAO termRelations;
    @Autowired MetricDAO metrics;
    @Autowired TableRelationDAO tableRelations;
    @Autowired ValidationCaseDAO validationCases;
    @Autowired ConceptDAO concepts;
    @Autowired ConceptRelationDAO conceptRelations;
    @MockitoBean PermissionService permissionService;
    @MockitoBean SemanticSearchEngine search;
    @MockitoBean UserGroupService userGroups;

    private AssistantProposalRegistry registry;
    private TableInfoPO orders;
    private TableInfoPO products;

    @BeforeEach
    void setUp() {
        registry = new AssistantProposalRegistry(List.of(handler));
        var user = new User();
        user.setId("u1");
        user.setName("admin");
        RequestContext.setUser(user);
        orders = table("ds-1", "mes", "work_orders");
        products = table("ds-1", "mes", "products");
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("subject_create drafts nothing, then creates the subject with its tables and returns its id")
    void subjectCreateAddsItsTables() {
        var proposal = propose("subject_create", "ds-1", Map.of("name", "Production", "description", "Work orders",
            "table_ids", List.of(orders.getId(), products.getId())));
        assertThat(JsonUtils.parseJson(proposal.proposedValue()).path("tables").toString())
            .isEqualTo("[\"mes.work_orders\",\"mes.products\"]");
        assertThat(subjects.count()).isZero();

        String id = registry.apply(proposal, null);

        assertThat(subjects.findById(id)).hasValueSatisfying(subject -> {
            assertThat(subject.getName()).isEqualTo("Production");
            assertThat(subject.getDatasourceId()).isEqualTo("ds-1");
            assertThat(subject.getCreatedBy()).isEqualTo("u1");
        });
        assertThat(subjectTables.findBySubjectId(id)).extracting(SubjectTablePO::getTableId)
            .containsExactlyInAnyOrder(orders.getId(), products.getId());
    }

    @Test
    @DisplayName("subject_create needs the datasource id and only takes existing tables of that datasource")
    void subjectCreateChecksItsTables() {
        var foreign = table("ds-2", "crm", "customers");

        assertInvalid(() -> propose("subject_create", "", Map.of("name", "Sales")));
        assertInvalid(() -> propose("subject_create", "ds-1", Map.of("name", "Sales", "table_ids", List.of(foreign.getId()))));
        assertThatThrownBy(() -> propose("subject_create", "ds-1", Map.of("name", "Sales", "table_ids", List.of("missing"))))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.DS_TABLE_NOT_FOUND));
    }

    @Test
    @DisplayName("subject_update changes one field and keeps the stored aliases unless the subject changed")
    void subjectUpdateKeepsAliases() {
        var subject = subject("Production");
        subject.setAliases(List.of("MES"));
        subjects.saveAndFlush(subject);
        var proposal = propose("subject_update", subject.getId(), Map.of("field", "description", "value", "Updated"));

        subject.setName("Renamed elsewhere");
        subjects.saveAndFlush(subject);
        assertConflict(proposal);

        var fresh = propose("subject_update", subject.getId(), Map.of("field", "description", "value", "Updated"));
        registry.apply(fresh, null);
        assertThat(subjects.findById(subject.getId())).hasValueSatisfying(stored -> {
            assertThat(stored.getDescription()).isEqualTo("Updated");
            assertThat(stored.getAliases()).containsExactly("MES");
        });
    }

    @Test
    @DisplayName("subject_tables_add adds new tables once confirmed and refuses tables already in the subject")
    void subjectTablesAddAddsNewTables() {
        var subject = subject("Production");
        link(subject, orders);

        assertInvalid(() -> propose("subject_tables_add", subject.getId(), Map.of("table_ids", List.of(orders.getId()))));
        assertInvalid(() -> propose("subject_tables_add", subject.getId(), Map.of("table_ids", List.of())));
        var proposal = propose("subject_tables_add", subject.getId(), Map.of("table_ids", List.of(products.getId())));
        assertThat(proposal.field()).isEqualTo("add_tables");
        assertThat(JsonUtils.parseJson(proposal.proposedValue()).path("tables").toString()).isEqualTo("[\"mes.products\"]");
        assertThat(subjectTables.existsBySubjectIdAndTableId(subject.getId(), products.getId())).isFalse();

        assertThat(registry.apply(proposal, null)).isNull();
        assertThat(subjectTables.existsBySubjectIdAndTableId(subject.getId(), products.getId())).isTrue();
    }

    @Test
    @DisplayName("subject_tables_add fails without writing when the subject is gone")
    void subjectTablesAddToDeletedSubjectFails() {
        var subject = subject("Production");
        var proposal = propose("subject_tables_add", subject.getId(), Map.of("table_ids", List.of(products.getId())));
        subjects.delete(subject);
        subjects.flush();

        assertThatThrownBy(() -> registry.apply(proposal, null)).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_SUBJECT_NOT_FOUND));
        assertThat(subjectTables.findBySubjectId(subject.getId())).isEmpty();
    }

    @Test
    @DisplayName("subject_tables_remove shows what goes with the tables and refuses a change made after the draft")
    void subjectTablesRemoveCountsWhatItDeletes() {
        var subject = subject("Production");
        link(subject, orders);
        link(subject, products);
        relation(subject, orders, "product_id", products, "id");
        var term = term(subject, "Work order");
        termRelations.save(TermRelationMapper.toPO(term.getId(), TermRelationType.TABLE, orders.getId(), null));
        termRelations.save(TermRelationMapper.toPO(term.getId(), TermRelationType.TABLE, products.getId(), null));
        var spare = table("ds-1", "mes", "spare_parts");

        assertInvalid(() -> propose("subject_tables_remove", subject.getId(), Map.of("table_ids", List.of(spare.getId()))));
        var proposal = propose("subject_tables_remove", subject.getId(), Map.of("table_ids", List.of(orders.getId())));
        assertThat(proposal.field()).isEqualTo("remove_tables");
        assertThat(proposal.currentValue()).isEqualTo("{\"term_relations\":1,\"table_relations\":1}");

        relation(subject, orders, "operator_id", products, "operator_id");
        assertConflict(proposal);
        assertThat(subjectTables.existsBySubjectIdAndTableId(subject.getId(), orders.getId())).isTrue();

        var fresh = propose("subject_tables_remove", subject.getId(), Map.of("table_ids", List.of(orders.getId())));
        assertThat(fresh.currentValue()).isEqualTo("{\"term_relations\":1,\"table_relations\":2}");
        assertThat(registry.apply(fresh, null)).isNull();
        assertThat(subjectTables.findBySubjectId(subject.getId())).extracting(SubjectTablePO::getTableId)
            .containsExactly(products.getId());
        assertThat(tableRelations.findBySubjectId(subject.getId())).isEmpty();
        assertThat(termRelations.findByTermId(term.getId())).extracting(TermRelationPO::getTableId)
            .containsExactly(products.getId());
    }

    @Test
    @DisplayName("subject_delete lists what goes with the subject and deletes it once confirmed, unless that changed")
    void subjectDeleteCountsWhatItDeletes() {
        var subject = subject("Production");
        link(subject, orders);
        link(subject, products);
        relation(subject, orders, "product_id", products, "id");
        var term = term(subject, "Work order");
        termRelations.save(TermRelationMapper.toPO(term.getId(), TermRelationType.TABLE, orders.getId(), null));
        var metric = metric(subject, "order_count");
        validationCase(subject, metric);

        var proposal = propose("subject_delete", subject.getId(), Map.of());
        assertThat(proposal.field()).isEqualTo("delete");
        assertThat(proposal.proposedValue()).isEqualTo("DELETE");
        assertThat(proposal.currentValue()).isEqualTo(
            "{\"tables\":2,\"terms\":1,\"term_relations\":1,\"metrics\":1,\"validation_cases\":1,\"table_relations\":1}");

        metric(subject, "scrap_count");
        assertConflict(proposal);
        assertThat(subjects.existsById(subject.getId())).isTrue();

        var fresh = propose("subject_delete", subject.getId(), Map.of());
        assertThat(registry.apply(fresh, null)).isNull();
        assertThat(subjects.existsById(subject.getId())).isFalse();
        assertThat(subjectTables.findBySubjectId(subject.getId())).isEmpty();
        assertThat(terms.findBySubjectId(subject.getId())).isEmpty();
        assertThat(termRelations.findByTermId(term.getId())).isEmpty();
        assertThat(metrics.findBySubjectId(subject.getId())).isEmpty();
        assertThat(validationCases.findBySubjectId(subject.getId())).isEmpty();
        assertThat(tableRelations.findBySubjectId(subject.getId())).isEmpty();
        assertThat(tables.findAllById(List.of(orders.getId(), products.getId()))).hasSize(2);
    }

    @Test
    @DisplayName("removing a table or deleting the subject counts the concepts and concept relations on it")
    void cascadeCountsIncludeConcepts() {
        var subject = subject("Production");
        var orderLink = link(subject, orders);
        var productLink = link(subject, products);
        var join = relation(subject, orders, "product_id", products, "id");
        var order = concept(subject, orderLink, "work_order");
        var product = concept(subject, productLink, "product");
        conceptRelation(subject, order, product, join);

        assertThat(propose("subject_tables_remove", subject.getId(), Map.of("table_ids", List.of(products.getId())))
            .currentValue()).isEqualTo("{\"table_relations\":1,\"concepts\":1,\"concept_relations\":1}");
        assertThat(propose("subject_delete", subject.getId(), Map.of()).currentValue())
            .isEqualTo("{\"tables\":2,\"table_relations\":1,\"concepts\":2,\"concept_relations\":1}");
    }

    @Test
    @DisplayName("a subject the user cannot edit gets no draft")
    void subjectWithoutPermissionDraftsNothing() {
        var subject = subject("Production");
        link(subject, orders);
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService)
            .requireSubject(subject, Permission.EDIT);

        for (String kind : List.of("subject_update", "subject_tables_add", "subject_tables_remove", "subject_delete")) {
            assertThatThrownBy(() -> propose(kind, subject.getId(),
                Map.of("field", "name", "value", "x", "table_ids", List.of(products.getId()))))
                .isInstanceOfSatisfying(DatiException.class,
                    error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        }
    }

    private Proposal propose(String kind, String targetId, Map<String, Object> payload) {
        return registry.propose(kind, targetId, JsonUtils.parseJson(JsonUtils.toJson(payload)), "reason");
    }

    private void assertConflict(Proposal proposal) {
        assertThatThrownBy(() -> registry.apply(proposal, null)).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_CONFLICT));
    }

    private static void assertInvalid(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT));
    }

    private TableInfoPO table(String datasourceId, String schema, String name) {
        var table = new TableInfoPO();
        table.setDataSourceId(datasourceId);
        table.setSchema(schema);
        table.setName(name);
        return tables.saveAndFlush(table);
    }

    private SubjectPO subject(String name) {
        var subject = new SubjectPO();
        subject.setName(name);
        subject.setDatasourceId("ds-1");
        subject.setCreatedBy("u1");
        return subjects.saveAndFlush(subject);
    }

    private SubjectTablePO link(SubjectPO subject, TableInfoPO table) {
        var link = new SubjectTablePO();
        link.setSubjectId(subject.getId());
        link.setTableId(table.getId());
        return subjectTables.saveAndFlush(link);
    }

    private TableRelationPO relation(SubjectPO subject, TableInfoPO fact, String factColumn,
                                     TableInfoPO dimension, String dimensionColumn) {
        var relation = new TableRelationPO();
        relation.setSubjectId(subject.getId());
        relation.setFactTableId(fact.getId());
        relation.setFactColumn(factColumn);
        relation.setDimensionTableId(dimension.getId());
        relation.setDimensionColumn(dimensionColumn);
        return tableRelations.saveAndFlush(relation);
    }

    private TermPO term(SubjectPO subject, String name) {
        var term = new TermPO();
        term.setSubjectId(subject.getId());
        term.setName(name);
        return terms.saveAndFlush(term);
    }

    private MetricPO metric(SubjectPO subject, String code) {
        var metric = new MetricPO();
        metric.setSubjectId(subject.getId());
        metric.setDataSourceId("ds-1");
        metric.setCode(code);
        metric.setName(code);
        return metrics.saveAndFlush(metric);
    }

    private void validationCase(SubjectPO subject, MetricPO metric) {
        var item = new ValidationCasePO();
        item.setSubjectId(subject.getId());
        item.setMetricId(metric.getId());
        item.setName("runs");
        item.setQuestion("How many work orders?");
        validationCases.saveAndFlush(item);
    }

    private ConceptPO concept(SubjectPO subject, SubjectTablePO link, String code) {
        var concept = new ConceptPO();
        concept.setSubjectId(subject.getId());
        concept.setCode(code);
        concept.setName(code);
        concept.setDescription(code);
        concept.setSynonyms(List.of());
        concept.setSubjectTable(link);
        concept.setPrimaryKeyColumn("id");
        return concepts.saveAndFlush(concept);
    }

    private void conceptRelation(SubjectPO subject, ConceptPO from, ConceptPO to, TableRelationPO join) {
        var relation = new ConceptRelationPO();
        relation.setSubjectId(subject.getId());
        relation.setFromConceptId(from.getId());
        relation.setToConceptId(to.getId());
        relation.setName("made of");
        relation.setDescription("made of");
        relation.setCardinality(ConceptRelation.Cardinality.MANY_TO_ONE);
        relation.setTableRelationId(join.getId());
        conceptRelations.saveAndFlush(relation);
    }
}
