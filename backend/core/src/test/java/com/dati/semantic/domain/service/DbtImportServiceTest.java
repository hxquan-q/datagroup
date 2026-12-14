package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricParameter;
import com.dati.semantic.domain.model.TableRelation;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.TableRelationPO;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DbtImportServiceTest {
    private static final String YAML = """
        semantic_models:
          - name: sales
            model: ref('orders')
            defaults:
              agg_time_dimension: ordered
            dimensions:
              - name: ordered
                type: time
                expr: ordered_at
                type_params: {time_granularity: day}
              - name: channel
                type: categorical
            measures:
              - {name: revenue, agg: sum, expr: amount}
              - {name: volume, agg: count_distinct, expr: id}
            entities:
              - {name: customer, type: foreign, expr: customer_id}
          - name: customers
            model: dim.customers
            entities:
              - {name: customer, type: primary, expr: id}
        metrics:
          - {name: sales_total, label: Sales Total, type: simple, type_params: {measure: revenue}}
          - {name: orders_count, type: simple, type_params: {measure: {name: volume}}}
          - {name: average_order, type: ratio, type_params: {numerator: sales_total, denominator: orders_count}}
        """;

    @Mock SubjectDAO subjects;
    @Mock EntityManager persistence;
    @Mock SubjectTableDAO tables;
    @Mock ColumnInfoDAO columns;
    @Mock MetricDAO metrics;
    @Mock TableRelationDAO relations;
    @Mock PermissionService permissions;
    @Mock MetricService metricService;
    @Mock TableRelationService relationService;
    @InjectMocks DbtImportService service;

    @BeforeEach
    void setUp() {
        var subject = new SubjectPO();
        subject.setId("sub");
        subject.setDatasourceId("ds");
        when(subjects.findById("sub")).thenReturn(Optional.of(subject));
        lenient().when(tables.findTablesBySubjectId("sub", Pageable.unpaged())).thenReturn(new PageImpl<>(List.of(
            table("fact", "sales", "orders"), table("dim", "dim", "customers"))));
        lenient().when(columns.findByTableIdIn(any())).thenReturn(List.of(column("fact", "ordered_at"),
            column("fact", "channel"), column("fact", "amount"), column("fact", "id"),
            column("fact", "customer_id"), column("dim", "id")));
    }

    @Test
    void previewsBindingsAndAppliesOnlyTheSelectedRatioAndRelation() {
        var preview = service.preview("sub", YAML);
        assertThat(preview.items()).filteredOn(item -> item.status().name().equals("NEW")).hasSize(4);
        var ratio = preview.items().stream().filter(item -> item.id().equals("metric:average_order")).findFirst().orElseThrow();
        assertThat(ratio.bindings()).extracting(DbtImportService.Binding::column)
            .contains("amount", "id", "channel", "ordered_at");
        verifyNoInteractions(metricService, relationService);
        service.apply("sub", YAML, preview.token(), List.of("metric:average_order", "relation:sales:customer:customers"));
        var metric = org.mockito.ArgumentCaptor.forClass(Metric.class);
        verify(metricService).createMetric(eq("sub"), metric.capture());
        assertThat(metric.getValue().getNumeratorExpression()).isEqualTo("SUM(f.amount)");
        assertThat(metric.getValue().getDenominatorExpression()).isEqualTo("COUNT(DISTINCT f.id)");
        assertThat(metric.getValue().getTimeField()).isEqualTo("ordered_at");
        assertThat(metric.getValue().getAllowedDimensions()).containsExactly("channel");
        var relation = org.mockito.ArgumentCaptor.forClass(TableRelation.class);
        verify(relationService).createRelation(eq("sub"), relation.capture());
        assertThat(relation.getValue().getCardinality()).isEqualTo("MANY_TO_ONE");
        assertThat(relation.getValue().getDimensionTableId()).isEqualTo("dim");
    }

    @Test
    void updatesMatchingCodesOnlyAfterConfirmationWithoutResettingOperationalLimits() {
        var existing = new MetricPO();
        existing.setId("existing");
        existing.setCode("sales_total");
        existing.setName("Sales Total");
        existing.setRevision(2);
        existing.setFirstPassDedup(new com.dati.semantic.domain.model.FirstPassDedup(
            List.of("barcode"), List.of("occurred_at", "id"), null));
        when(metrics.findBySubjectId("sub")).thenReturn(List.of(existing));
        when(metrics.findById("existing")).thenReturn(Optional.of(existing));
        var preview = service.preview("sub", YAML);
        assertThat(preview.items()).filteredOn(item -> item.id().equals("metric:sales_total")).singleElement()
            .satisfies(item -> {
                assertThat(item.status()).isEqualTo(DbtImportService.Status.UPDATE);
                assertThat(item.existingId()).isEqualTo("existing");
                assertThat(item.existingRevision()).isEqualTo(2);
                assertThat(item.issues()).extracting(DbtImportService.Issue::code)
                    .containsExactly("FIRST_PASS_DEDUP_REMOVED");
            });
        service.apply("sub", YAML, preview.token(), List.of("metric:sales_total"));
        var patch = org.mockito.ArgumentCaptor.forClass(Metric.class);
        var order = org.mockito.Mockito.inOrder(persistence, metricService);
        order.verify(persistence).refresh(existing, LockModeType.PESSIMISTIC_WRITE);
        order.verify(metricService).updateMetric(eq("existing"), patch.capture());
        assertThat(patch.getValue().getTimeout()).isNull();
        assertThat(patch.getValue().getMaxRows()).isNull();
        assertThat(patch.getValue().getNumeratorExpression()).isEmpty();
        assertThat(patch.getValue().getFirstPassDedup()).isNotNull();
        assertThat(patch.getValue().getFirstPassDedup().isEmpty()).isTrue();
        verifyNoInteractions(relationService);
    }

    @Test
    void previewListsTheStoredFieldsAnUpdateWouldOverwrite() {
        var existing = new MetricPO();
        existing.setId("existing");
        existing.setCode("sales_total");
        existing.setName("Sales Total");
        existing.setDescription("Booked revenue");
        existing.setOwner("Finance");
        existing.setRevision(3);
        existing.setFactSchema("sales");
        existing.setFactTableName("orders");
        existing.setTimeField("created_at");
        existing.setGrain("day");
        existing.setTimeZone("Asia/Shanghai");
        existing.setSqlTemplate("SELECT 1");
        existing.setMeasureExpression("SUM(f.amount)");
        existing.setAllowedDimensions(List.of("region"));
        existing.setDimensionMappings(List.of(
            new com.dati.semantic.domain.model.MetricDimension("channel", "sales", "orders", "channel", "Sales channel")));
        var dedup = new com.dati.semantic.domain.model.FirstPassDedup(List.of("barcode"), List.of("ordered_at"), null);
        existing.setFirstPassDedup(dedup);
        when(metrics.findBySubjectId("sub")).thenReturn(List.of(existing));
        var item = service.preview("sub", YAML).items().stream()
            .filter(entry -> entry.id().equals("metric:sales_total")).findFirst().orElseThrow();
        assertThat(item.status()).isEqualTo(DbtImportService.Status.UPDATE);
        assertThat(item.changes()).containsExactly(
            new DbtImportService.Change("description", "Booked revenue", null),
            new DbtImportService.Change("time_field", "created_at", "ordered_at"),
            new DbtImportService.Change("time_zone", "Asia/Shanghai", "UTC"),
            new DbtImportService.Change("sql_template", "SELECT 1", null),
            new DbtImportService.Change("allowed_dimensions", "region", "channel"),
            new DbtImportService.Change("dimension_mappings", "channel → sales.orders.channel (Sales channel)",
                "channel → sales.orders.channel"),
            new DbtImportService.Change("first_pass_dedup", com.dati.common.JsonUtils.toJson(dedup), null));
        assertThat(service.preview("sub", YAML).items()).filteredOn(entry -> entry.status() == DbtImportService.Status.NEW)
            .allSatisfy(entry -> assertThat(entry.changes()).isEmpty());
    }

    @Test
    void rejectsEntireBatchWhenMetricChangesAfterTheApplyPlanWasRead() {
        var existing = existingMetric();
        when(metrics.findBySubjectId("sub")).thenReturn(List.of(existing));
        when(metrics.findById("existing")).thenReturn(Optional.of(existing));
        var preview = service.preview("sub", YAML);
        org.mockito.Mockito.doAnswer(invocation -> {
            existing.setRevision(3);
            return null;
        }).when(persistence).refresh(existing, LockModeType.PESSIMISTIC_WRITE);

        assertThatThrownBy(() -> service.apply("sub", YAML, preview.token(), List.of("metric:orders_count", "metric:sales_total")))
            .isInstanceOfSatisfying(DatiException.class, error -> assertThat(error.getCode())
                .isEqualTo(ErrorCode.SM_DBT_PREVIEW_STALE));
        verifyNoInteractions(metricService, relationService);
    }

    @Test
    void rejectsAnExistingRelationDeletedAfterPlanningBeforeCreatingAnySelectedMetric() {
        var relation = new TableRelationPO();
        relation.setId("existing-relation");
        relation.setFactTableId("fact");
        relation.setDimensionTableId("dim");
        relation.setFactColumn("customer_id");
        relation.setDimensionColumn("id");
        when(relations.findBySubjectId("sub")).thenReturn(List.of(relation));
        when(relations.findById("existing-relation")).thenReturn(Optional.of(relation));
        var preview = service.preview("sub", YAML);
        org.mockito.Mockito.doThrow(jakarta.persistence.EntityNotFoundException.class)
            .when(persistence).refresh(relation, LockModeType.PESSIMISTIC_WRITE);

        assertThatThrownBy(() -> service.apply("sub", YAML, preview.token(),
            List.of("metric:orders_count", "relation:sales:customer:customers")))
            .isInstanceOfSatisfying(DatiException.class, error -> assertThat(error.getCode())
                .isEqualTo(ErrorCode.SM_DBT_PREVIEW_STALE));
        verifyNoInteractions(metricService, relationService);
    }

    private static MetricPO existingMetric() {
        var existing = new MetricPO();
        existing.setId("existing");
        existing.setCode("sales_total");
        existing.setName("Sales Total");
        existing.setRevision(2);
        return existing;
    }

    @Test
    void parameterizedMetricConflictRejectsTheEntireSelectedBatchBeforeAnyWrites() {
        var existing = new MetricPO();
        existing.setId("existing");
        existing.setCode("sales_total");
        existing.setName("Sales Total");
        existing.setRevision(2);
        var parameter = new MetricParameter();
        parameter.setName("customer_group");
        parameter.setRequired(true);
        existing.setParameters(List.of(parameter));
        when(metrics.findBySubjectId("sub")).thenReturn(List.of(existing));

        var preview = service.preview("sub", YAML);
        assertThat(preview.items()).filteredOn(item -> item.id().equals("metric:sales_total")).singleElement()
            .satisfies(item -> {
                assertThat(item.status()).isEqualTo(DbtImportService.Status.CONFLICT);
                assertThat(item.issues()).extracting(DbtImportService.Issue::code)
                    .containsExactly("EXISTING_PARAMETERIZED_METRIC");
            });
        assertThatThrownBy(() -> service.apply("sub", YAML, preview.token(), List.of("metric:orders_count", "metric:sales_total")))
            .isInstanceOf(DatiException.class).hasMessageContaining("DBT_INVALID_SELECTION");
        verifyNoInteractions(metricService, relationService);
    }

    @ParameterizedTest
    @CsvSource({"sum,SUM(f.amount)", "count,COUNT(f.amount)", "count_distinct,COUNT(DISTINCT f.amount)",
        "avg,AVG(f.amount)", "min,MIN(f.amount)", "max,MAX(f.amount)"})
    void compilesSimpleAggregations(String aggregation, String expected) {
        var yaml = YAML.replace("agg: sum", "agg: " + aggregation);
        var preview = service.preview("sub", yaml);
        service.apply("sub", yaml, preview.token(), List.of("metric:sales_total"));
        var metric = org.mockito.ArgumentCaptor.forClass(Metric.class);
        verify(metricService).createMetric(eq("sub"), metric.capture());
        assertThat(metric.getValue().getMeasureExpression()).isEqualTo(expected);
    }

    @Test
    void surfacesUnboundAndUnsupportedDefinitionsWithoutDowngradingThem() {
        String yaml = YAML.replace("expr: amount", "expr: missing_amount")
            .replace("expr: id}", "expr: \"{{ run_query('SELECT 1') }}\"}");
        var preview = service.preview("sub", yaml);
        assertThat(preview.items()).anySatisfy(item ->
            assertThat(item.issues()).anySatisfy(issue -> assertThat(issue.reference()).isEqualTo("missing_amount")));
        assertThat(preview.items()).anySatisfy(item ->
            assertThat(item.issues()).anySatisfy(issue -> assertThat(issue.code()).isEqualTo("UNSUPPORTED_EXPRESSION")));
        assertThatThrownBy(() -> service.apply("sub", yaml, preview.token(), List.of("metric:average_order")))
            .isInstanceOf(DatiException.class);
        verifyNoInteractions(metricService, relationService);
    }

    @Test
    void previewTracksOnlyBoundColumnTypesAndCanBeRetriedWithoutWriteSideEffects() {
        var amount = column("fact", "amount");
        amount.setColumnType("DECIMAL");
        var unrelated = column("fact", "unrelated");
        unrelated.setColumnType("VARCHAR");
        var imported = List.of(column("fact", "ordered_at"), column("fact", "channel"), amount,
            column("fact", "id"), column("fact", "customer_id"), column("dim", "id"), unrelated);
        when(columns.findByTableIdIn(any())).thenReturn(imported, imported, imported.reversed(),
            imported.reversed(), imported);
        var original = service.preview("sub", YAML);
        unrelated.setColumnType("INTEGER");
        assertThat(service.preview("sub", YAML).token()).isEqualTo(original.token());
        amount.setColumnType("DOUBLE");

        assertThatThrownBy(() -> service.apply("sub", YAML, original.token(), List.of("metric:sales_total")))
            .isInstanceOfSatisfying(DatiException.class, error -> assertThat(error.getCode())
                .isEqualTo(ErrorCode.SM_DBT_PREVIEW_STALE));
        verifyNoInteractions(metricService, relationService);

        var revised = service.preview("sub", YAML);
        assertThat(revised.token()).isNotEqualTo(original.token());
        assertThat(service.apply("sub", YAML, revised.token(), List.of("metric:sales_total")).items())
            .containsExactly("metric:sales_total");
        verify(metricService).createMetric(eq("sub"), any(Metric.class));
        verifyNoInteractions(relationService);
    }

    @Test
    void rejectsStalePreviewAndReportsExistingNameConflicts() {
        var preview = service.preview("sub", YAML);
        var existing = new MetricPO();
        existing.setId("existing");
        existing.setCode("other_code");
        existing.setName("Sales Total");
        when(metrics.findBySubjectId("sub")).thenReturn(List.of(existing));
        var next = service.preview("sub", YAML);
        assertThat(next.items()).filteredOn(item -> item.id().equals("metric:sales_total")).singleElement()
            .satisfies(item -> assertThat(item.status().name()).isEqualTo("CONFLICT"));
        assertThatThrownBy(() -> service.apply("sub", YAML, preview.token(), List.of("metric:sales_total")))
            .isInstanceOf(DatiException.class);
        verifyNoInteractions(metricService, relationService);
    }

    private TableInfoPO table(String id, String schema, String name) {
        var table = new TableInfoPO();
        table.setId(id);
        table.setSchema(schema);
        table.setName(name);
        table.setDataSourceId("ds");
        return table;
    }

    private ColumnInfoPO column(String id, String name) {
        var column = new ColumnInfoPO();
        column.setTableId(id);
        column.setName(name);
        return column;
    }
}
