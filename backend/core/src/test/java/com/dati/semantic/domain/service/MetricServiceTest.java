package com.dati.semantic.domain.service;

import com.dati.semantic.search.SemanticSearchEngine;

import com.dati.TestFixtures;
import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.ValidationCaseDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("MetricService unit tests")
class MetricServiceTest {
    @Mock
    private SemanticSearchEngine search;

    @Mock
    private MetricDAO metricDAO;

    @Mock
    private SubjectDAO subjectDAO;

    @Mock
    private ValidationCaseDAO validationCaseDAO;

    @Mock
    private ConceptDAO concepts;

    @Mock
    private PermissionService permissionService;

    @InjectMocks
    private MetricService metricService;

    @Mock
    private com.dati.datasource.domain.service.DataSourceService dataSources;

    @Test
    void owningConceptMustBelongToMetricSubject() {
        var metric = validMetric();
        metric.setConceptId("foreign-concept");
        assertThatThrownBy(() -> metricService.createMetric("subject-1", metric))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_CONCEPT_NOT_FOUND));

        when(concepts.existsByIdAndSubjectId("foreign-concept", "subject-1")).thenReturn(true);
        assertThat(metricService.createMetric("subject-1", metric).getConceptId()).isEqualTo("foreign-concept");
    }

    @Test
    void rejectsFirstPassOnUnsupportedSubjectSource() {
        var source = new com.dati.datasource.domain.model.DataSource();
        source.setType(com.dati.db.DbType.POSTGRESQL);
        lenient().when(dataSources.getDataSourceInternal("ds-1")).thenReturn(Optional.of(source));
        var metric = validMetric();
        metric.setSqlTemplate(null);
        metric.setFactTableName("events");
        metric.setMeasureExpression("COUNT(*)");
        metric.setFirstPassDedup(new com.dati.semantic.domain.model.FirstPassDedup(
            java.util.List.of("barcode"), java.util.List.of("occurred_at", "id"), null));
        assertThatThrownBy(() -> metricService.createMetric("subject-1", metric))
            .isInstanceOfSatisfying(DatiException.class, error ->
                assertThat(error.getCode()).isEqualTo(ErrorCode.SM_FIRST_PASS_DIALECT_UNSUPPORTED));
    }

    private SubjectPO subject;

    @BeforeEach
    void setUp() {
        User user = new User();
        user.setId(TestFixtures.TEST_USER_ID);
        user.setName(TestFixtures.TEST_USER_ID);
        RequestContext.setUser(user);
        subject = new SubjectPO();
        subject.setId("subject-1");
        subject.setCreatedBy(TestFixtures.TEST_USER_ID);
        subject.setDatasourceId("ds-1");
        lenient().when(subjectDAO.findById("subject-1")).thenReturn(Optional.of(subject));
        lenient().doAnswer(inv -> null).when(permissionService)
            .requireCurrentUser(any(), anyString(), any(), anyString());
        lenient().when(metricDAO.saveAndFlush(any(MetricPO.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        RequestContext.getContext().clear();
    }

    @Test
    @DisplayName("create copies immutable subject datasource and initializes revision")
    void createCopiesSubjectDatasource() {
        Metric metric = validMetric();
        metric.setDataSourceId("attacker-controlled");

        Metric created = metricService.createMetric("subject-1", metric);

        assertThat(created.getDataSourceId()).isEqualTo("ds-1");
        assertThat(created.getSubjectId()).isEqualTo("subject-1");
        assertThat(created.getRevision()).isEqualTo(1);
    }

    @Test
    @DisplayName("create rejects duplicate code in same subject")
    void createRejectsDuplicateCode() {
        when(metricDAO.findBySubjectIdAndCode("subject-1", "quality_daily_fpy"))
            .thenReturn(Optional.of(new MetricPO()));

        assertThatThrownBy(() -> metricService.createMetric("subject-1", validMetric()))
            .isInstanceOf(DatiException.class)
            .extracting("errorCode").isEqualTo(ErrorCode.SM_METRIC_CODE_EXISTS);
    }

    @Test
    void createTranslatesOnlyTheMetricSubjectCodeConstraint() {
        var codeConflict = new DataIntegrityViolationException("duplicate metric",
            new ConstraintViolationException("duplicate", new SQLException("unique constraint", "23505"),
                "PUBLIC.UK_METRIC_SUBJECT_CODE_INDEX_4"));
        var unrelated = new DataIntegrityViolationException("invalid metric",
            new ConstraintViolationException("different constraint", new SQLException("foreign key", "23503"),
                "fk_metric_related_row"));
        when(metricDAO.saveAndFlush(any(MetricPO.class))).thenThrow(codeConflict, unrelated);

        assertThatThrownBy(() -> metricService.createMetric("subject-1", validMetric()))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_METRIC_CODE_EXISTS));
        assertThatThrownBy(() -> metricService.createMetric("subject-1", validMetric()))
            .isSameAs(unrelated);
        org.mockito.Mockito.verifyNoInteractions(search);
    }

    @Test
    @DisplayName("create rejects unstable or non-snake-case metric code")
    void createRejectsInvalidCode() {
        Metric metric = validMetric();
        metric.setCode("Quality-FPY");

        assertThatThrownBy(() -> metricService.createMetric("subject-1", metric))
            .isInstanceOf(DatiException.class)
            .extracting("errorCode").isEqualTo(ErrorCode.SM_METRIC_CODE_INVALID);
    }

    @Test
    @DisplayName("update applies mutable fields and increments revision")
    void updateIncrementsRevision() {
        MetricPO existing = new MetricPO();
        existing.setId("metric-1");
        existing.setSubjectId("subject-1");
        existing.setDataSourceId("ds-1");
        existing.setCode("quality_daily_fpy");
        existing.setSqlTemplate("SELECT 1");
        existing.setTimeout(30);
        existing.setMaxRows(1000);
        existing.setRevision(3);
        when(metricDAO.findById("metric-1")).thenReturn(Optional.of(existing));

        Metric patch = new Metric();
        patch.setName("质量日报 FPY v2");
        patch.setSqlTemplate("SELECT 2");

        Metric updated = metricService.updateMetric("metric-1", patch);

        assertThat(updated.getName()).isEqualTo("质量日报 FPY v2");
        assertThat(updated.getSqlTemplate()).isEqualTo("SELECT 2");
        assertThat(updated.getRevision()).isEqualTo(4);
        assertThat(updated.getDataSourceId()).isEqualTo("ds-1");
        assertThat(updated.getCode()).isEqualTo("quality_daily_fpy");
    }

    @Test
    @DisplayName("budget outside allowed range is rejected")
    void rejectsInvalidBudget() {
        Metric metric = validMetric();
        metric.setTimeout(301);

        assertThatThrownBy(() -> metricService.createMetric("subject-1", metric))
            .isInstanceOf(DatiException.class)
            .extracting("errorCode").isEqualTo(ErrorCode.INVALID_PARAMETER);
    }

    private Metric validMetric() {
        Metric metric = new Metric();
        metric.setCode("quality_daily_fpy");
        metric.setName("质量日报 FPY");
        metric.setSqlTemplate("SELECT * FROM quality_daily WHERE date >= {{start_date}}");
        metric.setTimeout(30);
        metric.setMaxRows(1000);
        return metric;
    }
}
