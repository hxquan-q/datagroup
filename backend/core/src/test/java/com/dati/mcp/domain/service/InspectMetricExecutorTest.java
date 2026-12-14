package com.dati.mcp.domain.service;

import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.DbType;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.param.InspectMetricArgs;
import com.dati.mcp.domain.model.param.QueryMetricArgs;
import com.dati.mcp.server.pojo.MetricInspection;
import com.dati.semantic.domain.model.ConceptRelation;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.MetricParameter;
import com.dati.semantic.domain.model.OntologyGraph;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("InspectMetricExecutor tests")
class InspectMetricExecutorTest {

    private final DataSourceService sources = mock(DataSourceService.class);
    private final InspectMetricExecutor executor = new InspectMetricExecutor(new MetricTrendTime(sources));

    @Test
    void keepsTheInspectedMetricsConceptAndTagInALargePublishedGraph() {
        var metric = structuredMetric();
        var nodes = new ArrayList<OntologyGraph.Node>();
        var tags = new ArrayList<OntologyGraph.MetricTag>();
        tags.add(new OntologyGraph.MetricTag("another-subject", metric.metricId(), "node-0"));
        for (int i = 0; i < OntologyGraph.TOOL_LIMIT; i++) {
            nodes.add(new OntologyGraph.Node(metric.subjectId(), "node-" + i, "c" + i, "Other", null,
                List.of(), "table", "id", null));
            tags.add(new OntologyGraph.MetricTag(metric.subjectId(), "other-" + i, "node-0"));
        }
        var station = new OntologyGraph.Node(metric.subjectId(), "station", "station", "Station", null,
            List.of(), "dim-1", "id", null);
        var tag = new OntologyGraph.MetricTag(metric.subjectId(), metric.metricId(), station.id());
        nodes.add(station);
        tags.add(tag);
        var linked = new OntologyGraph.Edge(metric.subjectId(), "linked", "node-0", station.id(),
            "At station", ConceptRelation.Cardinality.MANY_TO_ONE, null, "join-1");
        var outsideLimit = new OntologyGraph.Edge(metric.subjectId(), "excluded", "node-0", nodes.get(nodes.size() - 2).id(),
            "Other", ConceptRelation.Cardinality.MANY_TO_ONE, null, "join-2");
        var context = new ToolExecutionContext("svc", McpToolType.INSPECT_METRIC, new ToolConfig.QueryMetricConfig(),
            new InspectMetricArgs(metric.code()), List.of(), List.of(metric), List.of(), null,
            new OntologyGraph(nodes, List.of(linked, outsideLimit), tags));

        var result = ((MetricInspection) executor.execute(context)).ontology();
        assertThat(result.concepts()).hasSize(OntologyGraph.TOOL_LIMIT).contains(station);
        assertThat(result.metricTags()).hasSize(OntologyGraph.TOOL_LIMIT).contains(tag)
            .allMatch(item -> metric.subjectId().equals(item.subjectId()));
        assertThat(result.relations()).containsExactly(linked);
    }

    @Test
    void describesThePublishedFirstPassRule() {
        var metric = new com.dati.semantic.domain.model.Metric();
        metric.setFactTableName("events");
        metric.setMeasureExpression("COUNT(*)");
        var rule = new com.dati.semantic.domain.model.FirstPassDedup(
            List.of("barcode"), List.of("occurred_at", "id"), null);
        metric.setFirstPassDedup(rule);
        var draft = com.dati.mcp.repository.mapper.McpServiceSnapshotMapper.toMetricDraft(metric);
        assertThat(InspectMetricExecutor.describe(draft).firstPassDedup()).isEqualTo(rule);
    }

    private McpServiceSnapshot.MetricDraft structuredMetric() {
        return new McpServiceSnapshot.MetricDraft(
            "metric-1", "subject-1", "ds-1", "sinter_pass_count", "烧结良品数",
            "Sintering pass count", List.of("烧结pass"), "quality-owner",
            "day", "FCreateTime", "Asia/Shanghai", List.of("station"),
            List.of(new MetricDimension("station", "mes", "t_mes_station", "FName", "站点")),
            "COUNT(*)", "mes", "t_station_pass",
            null,
            List.of(new MetricParameter("mo_no", "String", true, null, "工单号")),
            30, 1000, 5);
    }

    private McpServiceSnapshot.TableRelationDraft relation() {
        return new McpServiceSnapshot.TableRelationDraft(
            "subject-1", "fact-1", "ds-1", "mes", "t_station_pass", "FStationId",
            "dim-1", "ds-1", "mes", "t_mes_station", "F_id", "MANY_TO_ONE", "owner", 2);
    }

    private ToolExecutionContext ctx(String key) {
        return new ToolExecutionContext(
            "svc-1", McpToolType.INSPECT_METRIC, new ToolConfig.QueryMetricConfig(),
            new InspectMetricArgs(key), List.of(), List.of(structuredMetric()), List.of(relation()));
    }

    @Test
    void inspectsOnlyTheLastMappingThatQueryUsesForADuplicateDimensionName() {
        var original = structuredMetric();
        var metric = new McpServiceSnapshot.MetricDraft(original.metricId(), original.subjectId(), original.dataSourceId(),
            original.code(), original.name(), original.description(), original.aliases(), original.owner(), original.grain(),
            original.timeField(), original.timeZone(), original.allowedDimensions(),
            List.of(new MetricDimension("station", "mes", "unrelated", "old_name", null), original.dimensionMappings().getFirst()),
            original.measureExpression(), original.factSchema(), original.factTableName(), original.sqlTemplate(),
            original.parameters(), original.timeout(), original.maxRows(), original.revision());
        var relations = List.of(relation());
        var query = new QueryMetricArgs(metric.metricId(), Map.of(), List.of("station"));
        assertThat(StructuredMetricSqlBuilder.build(metric, query, null, false, null,
            new MetricJoinPlanner(metric, relations, com.dati.semantic.domain.model.OntologyGraph.EMPTY, java.util.Set.of()), Map.of()))
            .contains("LEFT JOIN mes.t_mes_station").doesNotContain("unrelated");

        var ctx = new ToolExecutionContext("svc-1", McpToolType.INSPECT_METRIC, new ToolConfig.QueryMetricConfig(),
            new InspectMetricArgs(metric.metricId()), List.of(), List.of(metric), relations);
        var result = (MetricInspection) executor.execute(ctx);
        assertThat(result.dimensions()).extracting(MetricInspection.DimensionDetail::tableName).containsExactly("t_mes_station");
        assertThat(result.joinPaths()).flatExtracting(MetricInspection.JoinPath::steps).extracting(MetricInspection.JoinStep::dimensionTable).containsExactly("t_mes_station");
        assertThat(result.joinRejections()).isEmpty();
        assertThat(result.filterableFields()).contains("station");
        assertThat(result.groupableDimensions()).containsExactly("station");
        assertThat(result.example().arguments()).containsEntry("dimensions", List.of("station"));
    }

    @Test
    void ambiguousJoinIsNotReportedAsResolved() {
        var duplicate = new McpServiceSnapshot.TableRelationDraft(
            "subject-1", "fact-1", "ds-1", "mes", "t_station_pass", "FAlternateStationId",
            "dim-1", "ds-1", "mes", "t_mes_station", "F_id", "MANY_TO_ONE", "owner", 1);
        var ctx = new ToolExecutionContext(
            "svc-1", McpToolType.INSPECT_METRIC, new ToolConfig.QueryMetricConfig(),
            new InspectMetricArgs("metric-1"), List.of(), List.of(structuredMetric()), List.of(relation(), duplicate));
        var result = (MetricInspection) executor.execute(ctx);
        assertThat(result.joinPaths()).isEmpty();
        assertThat(result.joinRejections()).singleElement().satisfies(rejection -> {
            assertThat(rejection.dimension()).isEqualTo("station");
            assertThat(rejection.code()).isEqualTo(MetricInspection.JoinRejectionCode.AMBIGUOUS_ONE_HOP);
            assertThat(rejection.candidates()).hasSize(2);
        });
        assertThat(result.groupableDimensions()).isEmpty();
        assertThat(result.example().arguments()).doesNotContainKey("dimensions");
    }

    @Test
    void rejectsJoinColumnsThatTheSqlBuilderCannotRender() {
        var relationWithUnsupportedColumn = new McpServiceSnapshot.TableRelationDraft(
            "subject-1", "fact-1", "ds-1", "mes", "t_station_pass", "Station Id",
            "dim-1", "ds-1", "mes", "t_mes_station", "F_id", "MANY_TO_ONE", "owner", 1);
        var ctx = new ToolExecutionContext(
            "svc-1", McpToolType.INSPECT_METRIC, new ToolConfig.QueryMetricConfig(),
            new InspectMetricArgs("metric-1"), List.of(), List.of(structuredMetric()), List.of(relationWithUnsupportedColumn));
        var result = (MetricInspection) executor.execute(ctx);
        assertThat(result.joinPaths()).isEmpty();
        assertThat(result.joinRejections()).singleElement().satisfies(rejection ->
            assertThat(rejection.message()).contains("fact join column"));
        assertThat(result.filterableFields()).doesNotContain("station");
    }

    @Test
    void reversedManyToOneIsRejectedAsFanOutFromTheMetricFact() {
        var reverse = new McpServiceSnapshot.TableRelationDraft(
            "subject-1", "dim-1", "ds-1", "mes", "t_mes_station", "F_id",
            "fact-1", "ds-1", "mes", "t_station_pass", "FStationId", "MANY_TO_ONE", "owner", 1);
        var ctx = new ToolExecutionContext(
            "svc-1", McpToolType.INSPECT_METRIC, new ToolConfig.QueryMetricConfig(),
            new InspectMetricArgs("metric-1"), List.of(), List.of(structuredMetric()), List.of(reverse));
        var result = (MetricInspection) executor.execute(ctx);
        assertThat(result.joinPaths()).isEmpty();
        assertThat(result.joinRejections()).singleElement().satisfies(rejection -> {
            assertThat(rejection.code()).isEqualTo(MetricInspection.JoinRejectionCode.FAN_OUT);
            assertThat(rejection.candidates()).singleElement().satisfies(path -> {
                assertThat(path.steps().getFirst().factTable()).isEqualTo("t_station_pass");
                assertThat(path.steps().getFirst().factColumn()).isEqualTo("FStationId");
                assertThat(path.steps().getFirst().cardinality()).isEqualTo("ONE_TO_MANY");
            });
        });
    }

    @Test
    @DisplayName("inspects a structured metric with dimensions, joins, parameters, and example")
    void inspectsStructuredMetric() {
        sourceType(DbType.MYSQL);
        MetricInspection result = (MetricInspection) executor.execute(ctx("sinter_pass_count"));

        assertThat(result.metric().metricId()).isEqualTo("metric-1");
        assertThat(result.metric().structured()).isTrue();
        assertThat(result.metric().measureExpression()).isEqualTo("COUNT(*)");
        assertThat(result.metric().factTableName()).isEqualTo("t_station_pass");
        assertThat(result.metric().revision()).isEqualTo(5);
        assertThat(result.dimensions()).singleElement().satisfies(dimension -> {
            assertThat(dimension.name()).isEqualTo("station");
            assertThat(dimension.tableName()).isEqualTo("t_mes_station");
            assertThat(dimension.column()).isEqualTo("FName");
        });
        assertThat(result.parameters()).singleElement().satisfies(parameter -> {
            assertThat(parameter.name()).isEqualTo("mo_no");
            assertThat(parameter.required()).isTrue();
        });
        assertThat(result.joinPaths()).singleElement().satisfies(join -> {
            assertThat(join.steps().getFirst().factTable()).isEqualTo("t_station_pass");
            assertThat(join.steps().getFirst().dimensionTable()).isEqualTo("t_mes_station");
            assertThat(join.steps().getFirst().cardinality()).isEqualTo("MANY_TO_ONE");
        });
        assertThat(result.example().tool()).isEqualTo("query_metric");
        assertThat(result.example().arguments()).containsEntry("metric", "metric-1");
        assertThat(result.example().arguments()).containsEntry("dimensions", List.of("station"));
        assertThat(result.availableGrains()).containsExactly("day", "week", "month");
        assertThat(result.filterableFields()).containsExactly("station", "start_time", "end_time");
        assertThat(result.example().arguments()).containsEntry("time_grain", "day")
            .containsEntry("limit", 100);
        var binder = new ToolParameterBinder();
        try {
            var call = (com.dati.mcp.domain.model.param.QueryMetricArgs) binder.bind(
                com.dati.mcp.domain.model.param.QueryMetricArgs.class, result.example().arguments());
            var arguments = new java.util.HashMap<>(call.arguments());
            StructuredMetricSqlBuilder.applyTimeWindow(structuredMetric(), call, arguments, false);
            assertThat(arguments.get("start_time")).isInstanceOf(java.time.LocalDateTime.class);
        } finally {
            binder.close();
        }
    }

    @Test
    @DisplayName("example values use the shared rule: dates for date-like parameters, an exclusive end")
    void exampleValuesUseTheSharedRule() {
        var metric = new McpServiceSnapshot.MetricDraft(
            "metric-2", "subject-1", "ds-1", "daily_output", "日产量", null, List.of(), "owner",
            null, null, null, List.of(), "SELECT 1 WHERE d >= {{startDate}} AND d < {{end_date}} AND m = {{mo_no}}",
            List.of(new MetricParameter("startDate", "String", true, null, null),
                new MetricParameter("end_date", "String", true, null, null),
                new MetricParameter("mo_no", "String", true, null, null),
                new MetricParameter("day", "DateTime", true, null, null)), 30, 1000, 1);
        var ctx = new ToolExecutionContext(
            "svc-1", McpToolType.INSPECT_METRIC, new ToolConfig.QueryMetricConfig(),
            new InspectMetricArgs("daily_output"), List.of(), List.of(metric));

        MetricInspection result = (MetricInspection) executor.execute(ctx);

        assertThat(result.example().arguments().get("arguments")).isEqualTo(Map.of(
            "startDate", "2026-01-01", "end_date", "2026-02-01", "mo_no", "value", "day", "2026-01-01"));
    }

    @Test
    void doesNotAdvertiseMysqlTrendsOnPostgres() {
        sourceType(DbType.POSTGRESQL);
        MetricInspection result = (MetricInspection) executor.execute(ctx("sinter_pass_count"));
        assertThat(result.availableGrains()).isEmpty();
        assertThat(result.example().arguments()).doesNotContainKey("time_grain");
    }

    @Test
    void keepsOrdinaryBucketNamedGroupingOutOfTrendExample() {
        sourceType(DbType.MYSQL);
        var definition = new com.dati.semantic.domain.model.Metric();
        definition.setId("metric-labels");
        definition.setSubjectId("subject-1");
        definition.setDataSourceId("ds-1");
        definition.setCode("label_count");
        definition.setMeasureExpression("COUNT(*)");
        definition.setFactTableName("events");
        definition.setTimeField("occurred_at");
        definition.setAllowedDimensions(List.of("metric_value", "bucket_start"));
        definition.setDimensionMappings(List.of(
            new MetricDimension("metric_value", null, "events", "status", null),
            new MetricDimension("bucket_start", null, "events", "scheduled_at", null)));
        var metric = com.dati.mcp.repository.mapper.McpServiceSnapshotMapper.toMetricDraft(definition);
        var result = (MetricInspection) executor.execute(new ToolExecutionContext(
            "svc-1", McpToolType.INSPECT_METRIC, new ToolConfig.QueryMetricConfig(),
            new InspectMetricArgs("label_count"), List.of(), List.of(metric), List.of()));

        assertThat(result.groupableDimensions()).containsExactly("bucket_start");
        assertThat(result.filterableFields()).contains("metric_value", "bucket_start");
        assertThat(result.example().arguments()).containsEntry("time_grain", "day").doesNotContainKey("dimensions");
    }

    private void sourceType(DbType type) {
        var dataSource = new DataSource();
        dataSource.setType(type);
        when(sources.getDataSourceInternal("ds-1")).thenReturn(Optional.of(dataSource));
    }

    @Test
    @DisplayName("resolves metrics by alias case-insensitively")
    void resolvesByAlias() {
        MetricInspection result = (MetricInspection) executor.execute(ctx("烧结pass"));
        assertThat(result.metric().code()).isEqualTo("sinter_pass_count");
    }

    @Test
    @DisplayName("unknown metric is a parameter error")
    void unknownMetric() {
        assertThatThrownBy(() -> executor.execute(ctx("missing")))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("Metric not found");
    }
}
