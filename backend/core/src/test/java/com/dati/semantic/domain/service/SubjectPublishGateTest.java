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
import com.dati.semantic.domain.model.FirstPassDedup;
import com.dati.semantic.domain.model.MetricDimension;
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
import org.springframework.context.i18n.LocaleContextHolder;

import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyList;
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
    @Mock private OntologyGraphService ontology;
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
        var stationId = column("event", "station_id");
        var eventId = column("event", "id");
        when(columns.findByTableIdIn(org.mockito.ArgumentMatchers.anyList()))
            .thenReturn(List.of(column("station", "id"), eventId, stationId));
        when(concepts.findBySubjectId("subject-1")).thenReturn(List.of(stationConcept, eventConcept));
        when(conceptRelations.findBySubjectId("subject-1")).thenReturn(List.of(edge));
        when(relations.findBySubjectId("subject-1")).thenReturn(List.of(join));
        fk.setName("event_station_fk");
        var tenant = new TableForeignKeyPO();
        tenant.setTableId(event.getId());
        tenant.setName("event_tenant_station_fk");
        tenant.setColumnName("tenant");
        tenant.setRefTable("station");
        tenant.setRefColumn("tenant");
        var second = new TableForeignKeyPO();
        second.setTableId(event.getId());
        second.setName("event_tenant_station_fk");
        second.setColumnName("station_id");
        second.setRefTable("station");
        second.setRefColumn("id");
        second.setKeySeq((short) 2);
        when(foreignKeys.findByTableIdIn(org.mockito.ArgumentMatchers.any()))
            .thenReturn(List.of(tenant, fk, second), List.of(tenant, second), List.of(fk));

        assertThat(gate.inspectDraft("subject-1").blockers()).extracting(SubjectPublishGate.Issue::code)
            .containsExactly("ONTOLOGY_CARDINALITY_CONFLICT");
        var uncertain = gate.inspectDraft("subject-1");
        assertThat(uncertain.blockers()).isEmpty();
        assertThat(uncertain.warnings()).extracting(SubjectPublishGate.Issue::code).containsExactly("ONTOLOGY_CARDINALITY_UNKNOWN");
        edge.setCardinality(Cardinality.ONE_TO_MANY);
        assertThat(gate.inspectDraft("subject-1").blockers()).isEmpty();

        stationId.setPrimaryKey(true);
        eventId.setPrimaryKey(true);
        join.setCardinality("ONE_TO_ONE");
        edge.setCardinality(Cardinality.ONE_TO_ONE);
        assertThat(gate.inspectDraft("subject-1").blockers()).extracting(SubjectPublishGate.Issue::code)
            .containsExactly("ONTOLOGY_CARDINALITY_CONFLICT");
    }

    @Test
    void rejectsBrokenStructuredColumnReferencesAndPassesAfterMetadataIsRepaired() {
        var fact = scopedTable("fact", "warehouse", "quality", "events");
        var station = scopedTable("station", "warehouse", "quality", "station");
        var metric = structuredMetric();
        metric.setTimeField("occurred_at");
        // A blank dimension schema inherits the fact schema, just as in query_metric.
        metric.setDimensionMappings(List.of(dimension("station", null, "station", "line_code")));
        metric.setFirstPassDedup(new FirstPassDedup(List.of("barcode"), List.of("occurred_at", "record_id"),
            List.of(new FirstPassDedup.Eligibility("eligible", 1, false))));
        var source = new com.dati.datasource.domain.model.DataSource();
        source.setType(com.dati.db.DbType.MYSQL);
        when(dataSources.getDataSourceInternal("warehouse")).thenReturn(java.util.Optional.of(source));
        when(metrics.findBySubjectId("subject-1")).thenReturn(List.of(metric));
        scope(fact, station);
        var basic = List.of(column("fact", "barcode"), column("fact", "record_id"), column("station", "id"));
        var repaired = new java.util.ArrayList<>(basic);
        repaired.addAll(List.of(column("fact", "occurred_at"), column("fact", "eligible"), column("station", "line_code")));
        when(columns.findByTableIdIn(anyList())).thenReturn(basic, repaired);

        var blockers = gate.inspectDraft("subject-1").blockers();
        assertThat(blockers).allSatisfy(issue -> {
            assertThat(issue.code()).isEqualTo("METRIC_COLUMN_MISSING");
            assertThat(issue.resourceId()).isEqualTo("quality-metric");
        });
        assertThat(blockers).extracting(SubjectPublishGate.Issue::message)
            .anyMatch(message -> message.contains("occurred_at"))
            .anyMatch(message -> message.contains("line_code"))
            .anyMatch(message -> message.contains("eligible"));
        assertThat(gate.inspectDraft("subject-1").blockers()).isEmpty();
    }

    @Test
    void rejectsAmbiguousUnqualifiedFactTableEvenWhenBothTablesHaveTheColumn() {
        var fact = scopedTable("fact", "warehouse", "quality", "events");
        var old = scopedTable("old", "warehouse", "archive", "events");
        var metric = structuredMetric();
        metric.setFactSchema(null);
        metric.setTimeField("id");
        when(metrics.findBySubjectId("subject-1")).thenReturn(List.of(metric));
        scope(fact, old);
        when(columns.findByTableIdIn(anyList())).thenReturn(List.of(column("fact", "id"), column("old", "id")));

        assertThat(gate.inspectDraft("subject-1").blockers()).extracting(SubjectPublishGate.Issue::code)
            .containsExactly("METRIC_TABLE_AMBIGUOUS");
        metric.setFactSchema("quality");
        assertThat(gate.inspectDraft("subject-1").blockers()).isEmpty();
    }

    @Test
    void matchingDimensionInAnotherSchemaOrDatasourceDoesNotSatisfyTheReference() {
        var fact = scopedTable("fact", "warehouse", "quality", "events");
        var otherSchema = scopedTable("old", "warehouse", "archive", "station");
        var otherSource = scopedTable("other", "sandbox", "quality", "station");
        var metric = structuredMetric();
        var mapped = dimension("line", null, "station", "line_code");
        metric.setDimensionMappings(List.of(mapped));
        when(metrics.findBySubjectId("subject-1")).thenReturn(List.of(metric));
        scope(fact, otherSchema, otherSource);
        when(columns.findByTableIdIn(anyList())).thenReturn(List.of(column("old", "line_code"), column("other", "line_code")));

        assertThat(gate.inspectDraft("subject-1").blockers()).extracting(SubjectPublishGate.Issue::code)
            .containsExactly("METRIC_TABLE_OUT_OF_SCOPE");
        mapped.setSchema("archive");
        assertThat(gate.inspectDraft("subject-1").blockers()).isEmpty();
    }

    @Test
    void permissionDimensionRequiresSafeJoinButOptionalDimensionDoesNotBlockPublication() {
        when(ontology.buildSnapshot(List.of("subject-1"))).thenReturn(com.dati.semantic.domain.model.OntologyGraph.EMPTY);
        var fact = scopedTable("fact", "warehouse", "quality", "events");
        var station = scopedTable("station", "warehouse", "quality", "station");
        var metric = structuredMetric();
        metric.setSubjectId("subject-1");
        metric.setDimensionMappings(List.of(dimension("plant", null, "station", "line_code")));
        metric.setAllowedDimensions(List.of("plant"));
        scope(fact, station);
        when(metrics.findBySubjectId("subject-1")).thenReturn(List.of(metric));
        when(columns.findByTableIdIn(anyList())).thenReturn(List.of(
            column("fact", "station_id"), column("fact", "backup_station_id"), column("fact", "plant_id"),
            column("station", "id"), column("station", "legacy_id"), column("station", "line_code")));

        var relation = new TableRelationPO();
        relation.setId("station-path");
        relation.setSubjectId("subject-1");
        relation.setFactTableId("fact");
        relation.setFactColumn("station_id");
        relation.setDimensionTableId("station");
        relation.setDimensionColumn("id");
        relation.setCardinality("ONE_TO_MANY");
        var backup = new TableRelationPO();
        backup.setId("backup-path");
        backup.setSubjectId("subject-1");
        backup.setFactTableId("fact");
        backup.setFactColumn("backup_station_id");
        backup.setDimensionTableId("station");
        backup.setDimensionColumn("legacy_id");
        backup.setCardinality("MANY_TO_ONE");
        when(relations.findBySubjectId("subject-1")).thenReturn(
            List.of(), List.of(), List.of(relation), List.of(relation, backup), List.of(relation), List.of());

        assertThat(gate.inspectDraft("subject-1").blockers()).isEmpty();
        metric.setPermissionDimension("plant");
        assertThat(gate.inspectDraft("subject-1").blockers()).extracting(SubjectPublishGate.Issue::code)
            .containsExactly("METRIC_PERMISSION_BINDING_INVALID");
        assertThat(gate.inspectDraft("subject-1").blockers()).extracting(SubjectPublishGate.Issue::resourceId)
            .containsExactly("quality-metric");

        relation.setCardinality("MANY_TO_ONE");
        assertThat(gate.inspectDraft("subject-1").blockers()).extracting(SubjectPublishGate.Issue::code)
            .containsExactly("METRIC_PERMISSION_BINDING_INVALID");
        assertThat(gate.inspectDraft("subject-1").blockers()).isEmpty();
        metric.setDimensionMappings(List.of(dimension("plant", null, "events", "plant_id")));
        assertThat(gate.inspectDraft("subject-1").blockers()).isEmpty();
    }

    private void scope(TableInfoPO... tablesInScope) {
        var ids = java.util.Arrays.stream(tablesInScope).map(TableInfoPO::getId).toList();
        when(subjectTables.findBySubjectId("subject-1")).thenReturn(ids.stream().map(id -> {
            var association = new SubjectTablePO();
            association.setSubjectId("subject-1");
            association.setTableId(id);
            return association;
        }).toList());
        when(tables.findAllById(ids)).thenReturn(List.of(tablesInScope));
    }

    private static MetricPO structuredMetric() {
        var metric = new MetricPO();
        metric.setId("quality-metric");
        metric.setName("Daily yield");
        metric.setDataSourceId("warehouse");
        metric.setFactSchema("quality");
        metric.setFactTableName("events");
        metric.setMeasureExpression("COUNT(*)");
        return metric;
    }

    private static TableInfoPO scopedTable(String id, String source, String schema, String name) {
        var table = table(id);
        table.setDataSourceId(source);
        table.setSchema(schema);
        table.setName(name);
        return table;
    }

    private static MetricDimension dimension(String name, String schema, String table, String column) {
        var mapping = new MetricDimension();
        mapping.setName(name);
        mapping.setSchema(schema);
        mapping.setTableName(table);
        mapping.setColumn(column);
        return mapping;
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
    void namesADanglingTableRelationByItsTablesAndColumnsInTheRequestLocale() {
        var events = scopedTable("events-id", "warehouse", "quality", "events");
        var station = scopedTable("station-id", "warehouse", "quality", "station");
        scope(events);
        when(tables.findAllById(List.of("station-id", "retired-id"))).thenReturn(List.of(station));
        when(columns.findByTableIdIn(anyList())).thenReturn(List.of(column("events-id", "station_id")));
        var outOfScope = new TableRelationPO();
        outOfScope.setId("station-join");
        outOfScope.setFactTableId("events-id");
        outOfScope.setFactColumn("station_id");
        outOfScope.setDimensionTableId("station-id");
        outOfScope.setDimensionColumn("id");
        var deleted = new TableRelationPO();
        deleted.setId("retired-join");
        deleted.setFactTableId("events-id");
        deleted.setFactColumn("line_id");
        deleted.setDimensionTableId("retired-id");
        deleted.setDimensionColumn("id");
        when(relations.findBySubjectId("subject-1")).thenReturn(List.of(outOfScope, deleted));

        try {
            LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
            assertThat(gate.inspectDraft("subject-1").blockers())
                .extracting(SubjectPublishGate.Issue::code, SubjectPublishGate.Issue::resourceId, SubjectPublishGate.Issue::message)
                .containsExactly(
                    tuple("DANGLING_RELATION", "station-join", "表关系 events.station_id → station.id 引用了主题外的表或字段"),
                    tuple("DANGLING_RELATION", "retired-join", "表关系 events.line_id → retired-id.id 引用了主题外的表或字段"));
            LocaleContextHolder.setLocale(Locale.ENGLISH);
            assertThat(gate.inspectDraft("subject-1").blockers()).extracting(SubjectPublishGate.Issue::message)
                .first().isEqualTo("Table relation events.station_id → station.id references a table or column outside the subject");
        } finally {
            LocaleContextHolder.resetLocaleContext();
        }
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
        when(validations.publishValidationIssues(List.of("subject-1"))).thenReturn(List.of(
            new ValidationCaseService.PublishValidationIssue("case-1", ValidationCaseService.PublishValidationKind.FAILED,
                "Case did not pass"),
            new ValidationCaseService.PublishValidationIssue("case-2", ValidationCaseService.PublishValidationKind.NOT_RUN,
                "Case has not run")));

        var report = gate.inspectDraft("subject-1");

        assertThat(report.blockers()).extracting(SubjectPublishGate.Issue::code)
            .containsExactlyInAnyOrder("MISSING_TABLE", "DANGLING_RELATION", "INVALID_METRIC_SQL", "VALIDATION_FAILED",
                "VALIDATION_NOT_RUN");
        assertThat(report.warnings()).extracting(SubjectPublishGate.Issue::code).contains("METRIC_DESCRIPTION_MISSING");
    }
}
