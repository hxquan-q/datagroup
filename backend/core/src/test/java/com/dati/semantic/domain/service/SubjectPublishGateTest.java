package com.dati.semantic.domain.service;

import com.dati.common.template.SqlRenderer;
import com.dati.common.template.HandlebarsStyleParser;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.datasource.repository.dao.TableForeignKeyDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableForeignKeyPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.semantic.domain.model.ConceptRelation.Cardinality;
import com.dati.semantic.repository.po.ConceptPO;
import com.dati.semantic.repository.po.ConceptRelationPO;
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
    @Mock private ConceptDAO concepts;
    @Mock private ConceptRelationDAO conceptRelations;
    @Mock private TableForeignKeyDAO foreignKeys;
    @Mock private ValidationCaseService validations;
    @Mock private PermissionService permissions;
    @Spy private HandlebarsStyleParser templates = new HandlebarsStyleParser();
    @Spy private SqlRenderer renderer = new SqlRenderer();
    @InjectMocks private SubjectPublishGate gate;
    @Mock private com.dati.datasource.domain.service.DataSourceService dataSources;

    @Test
    void blocksDanglingOntologyMappingAndRelation() {
        var concept = new ConceptPO();
        concept.setId("work-order");
        concept.setName("Work order");
        var relation = new ConceptRelationPO();
        relation.setId("contains");
        relation.setName("Contains");
        relation.setFromConceptId(concept.getId());
        relation.setToConceptId("station");
        relation.setTableRelationId("missing-join");
        when(concepts.findBySubjectId("subject-1")).thenReturn(List.of(concept));
        when(conceptRelations.findBySubjectId("subject-1")).thenReturn(List.of(relation));

        assertThat(gate.inspectDraft("subject-1").blockers()).extracting(SubjectPublishGate.Issue::code)
            .containsExactlyInAnyOrder("ONTOLOGY_MAPPING_INVALID", "ONTOLOGY_RELATION_INVALID");
    }

    @Test
    void onlyBlocksCardinalityWhenPhysicalDirectionCanBeVerified() {
        var station = table("station");
        var event = table("event");
        var stationConcept = concept(station);
        var eventConcept = concept(event);
        var join = new TableRelationPO();
        join.setId("station-join");
        join.setFactTableId("event");
        join.setFactColumn("station_id");
        join.setDimensionTableId("station");
        join.setDimensionColumn("id");
        var edge = new ConceptRelationPO();
        edge.setId("station-events");
        edge.setFromConceptId(stationConcept.getId());
        edge.setToConceptId(eventConcept.getId());
        edge.setTableRelationId(join.getId());
        edge.setCardinality(Cardinality.MANY_TO_ONE);
        var fk = new TableForeignKeyPO();
        fk.setTableId(event.getId());
        fk.setColumnName("station_id");
        fk.setRefTable("station");
        fk.setRefColumn("id");
        when(subjectTables.findBySubjectId("subject-1")).thenReturn(List.of(stationConcept.getSubjectTable(), eventConcept.getSubjectTable()));
        when(tables.findAllById(List.of("station", "event"))).thenReturn(List.of(station, event));
        when(columns.findByTableIdIn(org.mockito.ArgumentMatchers.anyList()))
            .thenReturn(List.of(column("station", "id"), column("event", "id"), column("event", "station_id")));
        when(concepts.findBySubjectId("subject-1")).thenReturn(List.of(stationConcept, eventConcept));
        when(conceptRelations.findBySubjectId("subject-1")).thenReturn(List.of(edge));
        when(relations.findBySubjectId("subject-1")).thenReturn(List.of(join));
        when(foreignKeys.findByTableIdIn(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(fk), List.of(), List.of(fk));

        assertThat(gate.inspectDraft("subject-1").blockers()).extracting(SubjectPublishGate.Issue::code)
            .containsExactly("ONTOLOGY_CARDINALITY_CONFLICT");
        var uncertain = gate.inspectDraft("subject-1");
        assertThat(uncertain.blockers()).isEmpty();
        assertThat(uncertain.warnings()).extracting(SubjectPublishGate.Issue::code).containsExactly("ONTOLOGY_CARDINALITY_UNKNOWN");
        edge.setCardinality(Cardinality.ONE_TO_MANY);
        assertThat(gate.inspectDraft("subject-1").blockers()).isEmpty();
    }

    private static TableInfoPO table(String id) {
        var table = new TableInfoPO();
        table.setId(id);
        table.setName(id);
        return table;
    }

    private static ConceptPO concept(TableInfoPO table) {
        var link = new SubjectTablePO();
        link.setTableId(table.getId());
        link.setSubjectId("subject-1");
        var concept = new ConceptPO();
        concept.setId(table.getId() + "-concept");
        concept.setSubjectTable(link);
        concept.setPrimaryKeyColumn("id");
        return concept;
    }

    private static ColumnInfoPO column(String tableId, String name) {
        var column = new ColumnInfoPO();
        column.setTableId(tableId);
        column.setName(name);
        return column;
    }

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
