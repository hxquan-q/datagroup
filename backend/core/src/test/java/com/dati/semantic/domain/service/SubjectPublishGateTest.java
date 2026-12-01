package com.dati.semantic.domain.service;

import com.dati.common.template.SqlRenderer;
import com.dati.common.template.HandlebarsStyleParser;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TableRelationPO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SubjectPublishGateTest {
    @Mock private SubjectDAO subjects;
    @Mock private SubjectTableDAO subjectTables;
    @Mock private TableInfoDAO tables;
    @Mock private ColumnInfoDAO columns;
    @Mock private TableRelationDAO relations;
    @Mock private MetricDAO metrics;
    @Mock private ValidationCaseService validations;
    @Mock private PermissionService permissions;
    @Spy private HandlebarsStyleParser templates = new HandlebarsStyleParser();
    @Spy private SqlRenderer renderer = new SqlRenderer();
    @InjectMocks private SubjectPublishGate gate;
    @Mock private com.dati.datasource.domain.service.DataSourceService dataSources;

    @Test
    void blocksPublicationWhenFirstPassDialectIsUnsupported() {
        var source = new com.dati.datasource.domain.model.DataSource();
        source.setType(com.dati.db.DbType.POSTGRESQL);
        org.mockito.Mockito.lenient().when(dataSources.getDataSourceInternal("ds-1"))
            .thenReturn(java.util.Optional.of(source));
        var metric = new MetricPO();
        metric.setId("first-pass");
        metric.setDataSourceId("ds-1");
        metric.setFactTableName("events");
        metric.setMeasureExpression("COUNT(*)");
        metric.setFirstPassDedup(new com.dati.semantic.domain.model.FirstPassDedup(
            List.of("barcode"), List.of("occurred_at", "id"), null));
        when(metrics.findBySubjectId("subject-1")).thenReturn(List.of(metric));

        assertThat(gate.inspectDraft("subject-1").blockers()).extracting(SubjectPublishGate.Issue::code)
            .contains("FIRST_PASS_DIALECT_UNSUPPORTED");
    }

    @Test
    void reportsDraftHealthAndValidationIssuesWithoutExecutingSql() {
        var linked = new SubjectTablePO();
        linked.setTableId("deleted-table");
        var relation = new TableRelationPO();
        relation.setFactTableId("deleted-table");
        relation.setDimensionTableId("other-table");
        var bad = new MetricPO();
        bad.setId("bad-metric");
        bad.setName("Invalid metric");
        bad.setSqlTemplate("UPDATE events SET status = 1");
        when(subjectTables.findBySubjectId("subject-1")).thenReturn(List.of(linked));
        when(relations.findBySubjectId("subject-1")).thenReturn(List.of(relation));
        when(metrics.findBySubjectId("subject-1")).thenReturn(List.of(bad));
        when(validations.publishBlockingMessages(List.of("subject-1"))).thenReturn(List.of("Case did not pass"));

        var report = gate.inspectDraft("subject-1");

        assertThat(report.blockers()).extracting(SubjectPublishGate.Issue::code)
            .containsExactlyInAnyOrder("MISSING_TABLE", "DANGLING_RELATION", "INVALID_METRIC_SQL", "VALIDATION_FAILED");
        assertThat(report.warnings()).extracting(SubjectPublishGate.Issue::code).contains("METRIC_DESCRIPTION_MISSING");
    }
}
