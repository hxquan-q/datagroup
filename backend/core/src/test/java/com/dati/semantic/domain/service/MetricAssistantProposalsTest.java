package com.dati.semantic.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.mcp.domain.service.McpScopeResolver;
import com.dati.mcp.domain.service.McpTableRelationSnapshotService;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.ValidationCaseDAO;
import com.dati.semantic.repository.po.ConceptPO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.search.SemanticSearchEngine;
import com.dati.semantic.server.pojo.request.CreateMetricRequest;
import jakarta.validation.Validation;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("MetricAssistantProposals tests")
class MetricAssistantProposalsTest {

    @Mock MetricDAO metricDAO;
    @Mock SubjectDAO subjectDAO;
    @Mock ValidationCaseDAO validationCaseDAO;
    @Mock ConceptDAO conceptDAO;
    @Mock PermissionService permissionService;
    @Mock SemanticSearchEngine search;
    @Mock DataSourceService dataSources;

    private MetricService metricService;
    private AssistantProposalRegistry registry;

    @BeforeEach
    void setUp() {
        metricService = new MetricService(metricDAO, subjectDAO, validationCaseDAO, permissionService,
            mock(McpScopeResolver.class), mock(McpTableRelationSnapshotService.class), search, dataSources, conceptDAO,
            mock(OntologyGraphService.class));
        registry = new AssistantProposalRegistry(List.of(new MetricAssistantProposals(subjectDAO, metricDAO, conceptDAO,
            metricService, permissionService, Validation.buildDefaultValidatorFactory().getValidator())));
        var user = new User();
        user.setId("u1");
        user.setName("admin");
        RequestContext.setUser(user);
        var subject = new SubjectPO();
        subject.setId("s-1");
        subject.setName("Production");
        subject.setDatasourceId("ds-1");
        subject.setCreatedBy("u1");
        when(subjectDAO.findById("s-1")).thenReturn(Optional.of(subject));
        when(metricDAO.saveAndFlush(any(MetricPO.class))).thenAnswer(call -> {
            MetricPO saved = call.getArgument(0);
            saved.setId("metric-new");
            return saved;
        });
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    private static Map<String, Object> orderCount() {
        Map<String, Object> payload = new HashMap<>();
        payload.put("code", "order_count");
        payload.put("name", "工单数");
        payload.put("measure_expression", "COUNT(*)");
        payload.put("fact_schema", "mes");
        payload.put("fact_table_name", "work_orders");
        payload.put("time_field", "created_at");
        payload.put("dimension_mappings", List.of(Map.of("name", "line", "table_name", "lines", "column", "name")));
        return payload;
    }

    private Proposal propose(String kind, String targetId, Map<String, Object> payload) {
        return registry.propose(kind, targetId, JsonUtils.parseJson(JsonUtils.toJson(payload)), "reason");
    }

    @Test
    @DisplayName("metric_create drafts the normalized definition without saving, then creates it and returns its id")
    void metricCreateReturnsTheNewId() {
        var proposal = propose("metric_create", "s-1", orderCount());
        verify(metricDAO, never()).saveAndFlush(any());
        assertThat(proposal.targetName()).isEqualTo("Production / 工单数");
        assertThat(proposal.field()).isEqualTo("create");
        var spec = JsonUtils.parseJson(proposal.proposedValue());
        assertThat(spec.path("code").asText()).isEqualTo("order_count");
        assertThat(spec.path("timeout").asInt()).isEqualTo(30);
        assertThat(spec.path("max_rows").asInt()).isEqualTo(1000);
        assertThat(spec.has("sql_template")).isFalse();
        assertThat(spec.path("dimension_mappings").get(0).has("schema")).isFalse();
        assertThat(spec.path("dimension_mappings").get(0).path("table_name").asText()).isEqualTo("lines");

        assertThat(registry.apply(proposal, null)).isEqualTo("metric-new");
        var captor = ArgumentCaptor.forClass(MetricPO.class);
        verify(metricDAO).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getSubjectId()).isEqualTo("s-1");
        assertThat(captor.getValue().getDataSourceId()).isEqualTo("ds-1");
        assertThat(captor.getValue().getFactTableName()).isEqualTo("work_orders");
        assertThat(captor.getValue().getCreatedBy()).isEqualTo("u1");
        assertThat(captor.getValue().getDimensionMappings()).singleElement()
            .satisfies(dimension -> assertThat(dimension.getColumn()).isEqualTo("name"));
    }

    @Test
    @DisplayName("metric_create shows the owning concept by name and still creates the metric with its id")
    void metricCreateNamesItsConcept() {
        var concept = new ConceptPO();
        concept.setId("c-1");
        concept.setName("工单");
        when(conceptDAO.existsByIdAndSubjectId("c-1", "s-1")).thenReturn(true);
        when(conceptDAO.findById("c-1")).thenReturn(Optional.of(concept));
        var payload = orderCount();
        payload.put("concept_id", "c-1");

        var proposal = propose("metric_create", "s-1", payload);
        var spec = JsonUtils.parseJson(proposal.proposedValue());
        assertThat(spec.path("concept_id").asText()).isEqualTo("c-1");
        assertThat(spec.path("concept").asText()).isEqualTo("工单");

        assertThat(registry.apply(proposal, null)).isEqualTo("metric-new");
        var captor = ArgumentCaptor.forClass(MetricPO.class);
        verify(metricDAO).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getConceptId()).isEqualTo("c-1");
    }

    @Test
    @DisplayName("metric_create rejects a bad definition while drafting with the error createMetric gives")
    void metricCreateValidatesLikeCreateMetric() {
        var noFactTable = orderCount();
        noFactTable.remove("fact_table_name");
        var badCode = orderCount();
        badCode.put("code", "OrderCount");
        var halfRatio = orderCount();
        halfRatio.put("numerator_expression", "SUM(good)");
        Map<Map<String, Object>, ErrorCode> cases = Map.of(
            noFactTable, ErrorCode.INVALID_PARAMETER,
            badCode, ErrorCode.SM_METRIC_CODE_INVALID,
            halfRatio, ErrorCode.INVALID_PARAMETER);

        cases.forEach((payload, expected) -> {
            assertThat(errorCode(() -> propose("metric_create", "s-1", payload))).isEqualTo(expected);
            var metric = JsonUtils.fromJson(JsonUtils.toJson(payload), CreateMetricRequest.class).toMetric();
            assertThat(errorCode(() -> metricService.createMetric("s-1", metric))).isEqualTo(expected);
        });

        when(metricDAO.findBySubjectIdAndCode("s-1", "order_count")).thenReturn(Optional.of(new MetricPO()));
        assertThat(errorCode(() -> propose("metric_create", "s-1", orderCount())))
            .isEqualTo(ErrorCode.SM_METRIC_CODE_EXISTS);
        verify(metricDAO, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("metric_create rejects payloads the metric create API would reject")
    void metricCreateRejectsPayloadsTheApiRejects() {
        var noName = orderCount();
        noName.remove("name");
        var unknownField = orderCount();
        unknownField.put("fact_table_id", "t-1");
        var zeroTimeout = orderCount();
        zeroTimeout.put("timeout", 0);

        for (var payload : List.of(noName, unknownField, zeroTimeout)) {
            assertThat(errorCode(() -> propose("metric_create", "s-1", payload)))
                .isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT);
        }
        verify(metricDAO, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("a subject the user cannot edit gets no metric draft")
    void metricProposalsNeedSubjectEdit() {
        var subject = new com.dati.semantic.repository.po.SubjectPO();
        subject.setId("s-1");
        subject.setDatasourceId("ds-1");
        when(subjectDAO.findById("s-1")).thenReturn(Optional.of(subject));
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService)
            .requireSubject(subject, Permission.EDIT);
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService)
            .requireSubject("s-1", Permission.EDIT);
        when(metricDAO.findById("m-1")).thenReturn(Optional.of(storedMetric()));

        assertThat(errorCode(() -> propose("metric_create", "s-1", orderCount()))).isEqualTo(ErrorCode.PERMISSION_DENIED);
        assertThat(errorCode(() -> propose("metric_delete", "m-1", Map.of()))).isEqualTo(ErrorCode.PERMISSION_DENIED);
    }

    @Test
    @DisplayName("metric_delete deletes through MetricService unless the metric changed after the draft")
    void metricDeleteChecksTheMetricVersion() {
        var metric = storedMetric();
        when(metricDAO.findById("m-1")).thenReturn(Optional.of(metric));
        when(metricDAO.lockById("m-1")).thenReturn(Optional.of(metric));
        var proposal = propose("metric_delete", "m-1", Map.of());
        assertThat(proposal.field()).isEqualTo("delete");
        assertThat(proposal.currentValue()).isEqualTo("工单数");
        assertThat(proposal.proposedValue()).isEqualTo("DELETE");

        metric.setRevision(2);
        assertThat(errorCode(() -> registry.apply(proposal, null))).isEqualTo(ErrorCode.SM_ASSISTANT_CONFLICT);
        verify(metricDAO, never()).delete(any());

        metric.setRevision(1);
        assertThat(registry.apply(proposal, null)).isNull();
        verify(validationCaseDAO).deleteByMetricId("m-1");
        verify(metricDAO).delete(metric);
    }

    private static MetricPO storedMetric() {
        var metric = new MetricPO();
        metric.setId("m-1");
        metric.setSubjectId("s-1");
        metric.setName("工单数");
        metric.setRevision(1);
        metric.setUpdatedAt(Instant.EPOCH);
        return metric;
    }

    private static ErrorCode errorCode(ThrowingCallable call) {
        Throwable error = catchThrowable(call);
        assertThat(error).isInstanceOf(DatiException.class);
        return ((DatiException) error).getCode();
    }
}
