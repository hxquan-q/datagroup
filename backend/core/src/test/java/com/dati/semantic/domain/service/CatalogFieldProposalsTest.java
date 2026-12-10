package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.FirstPassDedup;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.MetricPO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("CatalogFieldProposals tests")
class CatalogFieldProposalsTest {

    private final MetricDAO metricDAO = mock(MetricDAO.class);
    private final MetricService metricService = mock(MetricService.class);
    private final PermissionService permissionService = mock(PermissionService.class);
    private final AssistantProposalRegistry registry = new AssistantProposalRegistry(List.of(new CatalogFieldProposals(
        metricDAO, mock(TermDAO.class), metricService, mock(TermService.class), permissionService)));
    private MetricPO metric;

    @BeforeEach
    void setUp() {
        metric = new MetricPO();
        metric.setId("m1");
        metric.setSubjectId("s1");
        metric.setName("First Pass Yield");
        metric.setRevision(1);
        when(metricDAO.findById("m1")).thenReturn(Optional.of(metric));
        when(metricDAO.lockById("m1")).thenReturn(Optional.of(metric));
    }

    private Proposal propose(String field, String valueJson) {
        return registry.propose("metric", "m1",
            JsonUtils.parseJson("{\"field\":\"" + field + "\",\"value\":" + valueJson + "}"), "user asked");
    }

    @Test
    @DisplayName("a metric field edit is drafted without writing and applied through MetricService")
    void appliesAMetricFieldThroughTheDomainService() {
        var proposal = propose("description", "\"ratio of first-pass units\"");
        assertThat(proposal.currentValue()).isEmpty();
        verifyNoInteractions(metricService);

        assertThat(registry.apply(proposal, null)).isNull();
        var captor = ArgumentCaptor.forClass(Metric.class);
        verify(metricService).updateMetric(eq("m1"), captor.capture());
        assertThat(captor.getValue().getDescription()).isEqualTo("ratio of first-pass units");
        assertThat(captor.getValue().getDimensionMappings()).isNull();
        assertThat(captor.getValue().getAliases()).isNull();
        assertThat(captor.getValue().getParameters()).isNull();
    }

    @Test
    @DisplayName("a metric changed after the draft is not overwritten")
    void staleMetricConflicts() {
        var proposal = propose("description", "\"new desc\"");
        metric.setDescription("edited elsewhere");

        assertThatThrownBy(() -> registry.apply(proposal, null)).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_CONFLICT));
        verify(metricService, never()).updateMetric(any(), any());
    }

    @Test
    @DisplayName("a draft proposing the stored value applies without writing")
    void unchangedValueWritesNothing() {
        metric.setGrain("day");

        assertThat(registry.apply(propose("grain", "\"day\""), null)).isNull();
        verify(metricService, never()).updateMetric(any(), any());
    }

    @Test
    @DisplayName("a null first-pass rule clears the stored rule")
    void nullFirstPassRuleClearsTheRule() {
        metric.setFirstPassDedup(new FirstPassDedup(List.of("barcode"), List.of("occurred_at", "id"), null));
        var proposal = propose("first_pass_dedup", "null");
        assertThat(proposal.proposedValue()).isEqualTo("{}");

        registry.apply(proposal, null);
        var patch = ArgumentCaptor.forClass(Metric.class);
        verify(metricService).updateMetric(eq("m1"), patch.capture());
        assertThat(patch.getValue().getFirstPassDedup()).isNotNull();
        assertThat(patch.getValue().getFirstPassDedup().isEmpty()).isTrue();
    }

    @Test
    @DisplayName("a metric the user cannot edit gets no draft, and unknown fields are invalid")
    void rejectsNoPermissionAndUnknownFields() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireSubject("s1", Permission.EDIT);
        assertThatThrownBy(() -> propose("description", "\"x\"")).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        assertThatThrownBy(() -> propose("measure_expression", "\"x\"")).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT));
    }
}
