package com.dati.mcp.domain.service;

import com.dati.common.template.HandlebarsStyleParser;
import com.dati.common.template.PreparedSql;
import com.dati.common.template.SqlRenderer;
import com.dati.db.analysis.SqlAnalyzer;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.SqlPolicy;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.QueryMetricArgs;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.MetricParameter;
import com.dati.mcp.server.pojo.MetricExecution;
import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.repository.po.UserDataGrantPO;
import com.dati.permission.repository.dao.UserDataGrantDAO;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("QueryMetricExecutor tests")
class QueryMetricExecutorTest {

    @Test
    void ranksOnlyEligibleRowsAcrossHistoryBeforeFilteringTheReportWindow() throws Exception {
        var metric = new com.dati.semantic.domain.model.Metric();
        metric.setFactTableName("first_pass_events");
        metric.setTimeField("occurred_at");
        metric.setTimeZone("Asia/Shanghai");
        metric.setMeasureExpression("SUM(f.id)");
        metric.setFirstPassDedup(new com.dati.semantic.domain.model.FirstPassDedup(
            List.of("barcode", "station"), List.of("occurred_at", "id"),
            List.of(new com.dati.semantic.domain.model.FirstPassDedup.Eligibility("eligible", 1, false))));
        var draft = com.dati.mcp.repository.mapper.McpServiceSnapshotMapper.toMetricDraft(metric);
        Map<String, Object> bounds = Map.of("start_time", "2026-01-02 00:00:00", "end_time", "2026-01-03 00:00:00");
        var query = new com.dati.mcp.domain.model.param.QueryMetricArgs("fpy", bounds, List.of());
        String template = StructuredMetricSqlBuilder.build(draft, query, null, false, null,
            new MetricJoinPlanner(draft, List.of(), com.dati.semantic.domain.model.OntologyGraph.EMPTY, java.util.Set.of()), bounds);
        var sql = new SqlRenderer().render(new HandlebarsStyleParser().parse(template), bounds);
        var statementAst = net.sf.jsqlparser.parser.CCJSqlParserUtil.parse(sql.sql());
        assertThat(TimeWindowEnforcer.checkSelect(statementAst, List.of(),
            Map.of("first_pass_events", new TimeWindowEnforcer.Rule("first_pass_events", "occurred_at", 1))))
            .extracting(TimeWindowEnforcer.Violation::table).containsExactly("first_pass_events");
        try (var connection = java.sql.DriverManager.getConnection("jdbc:h2:mem:first_pass_dedup;MODE=MySQL");
             var statement = connection.createStatement()) {
            statement.execute("create table first_pass_events (id int, barcode varchar(20), station int, occurred_at timestamp, eligible int)");
            statement.execute("""
                insert into first_pass_events values
                  (1, 'returning', 1, '2026-01-01 12:00:00', 1),
                  (2, 'returning', 1, '2026-01-02 12:00:00', 1),
                  (3, 'new', 1, '2026-01-01 12:00:00', 0),
                  (5, 'new', 1, '2026-01-02 12:00:00', 1),
                  (4, 'new', 1, '2026-01-02 12:00:00', 1),
                  (6, 'returning', 2, '2026-01-02 12:00:00', 1)
                """);
            try (var prepared = connection.prepareStatement(sql.sql())) {
                for (int i = 0; i < sql.bindings().size(); i++) {
                    prepared.setObject(i + 1, sql.bindings().get(i).value());
                }
                try (var rows = prepared.executeQuery()) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getInt(1)).isEqualTo(10);
                }
            }
        }
    }

    @Test
    void firstPassDialectSelectsMySqlAndDorisWithoutChangingTrendSupport() {
        var sources = mock(com.dati.datasource.domain.service.DataSourceService.class);
        var dataSource = new com.dati.datasource.domain.model.DataSource();
        when(sources.getDataSourceInternal("ds-1")).thenReturn(java.util.Optional.of(dataSource));
        var dialect = new MetricTrendTime(sources);
        dataSource.setType(com.dati.db.DbType.MYSQL);
        dialect.requireFirstPassSupport(metric());
        assertThat(dialect.supports(metric())).isTrue();
        dataSource.setType(com.dati.db.DbType.DORIS);
        dialect.requireFirstPassSupport(metric());
        assertThat(dialect.supports(metric())).isFalse();
        assertThat(dialect.isTimestamp(metric(), null, null)).isFalse();
        dataSource.setType(com.dati.db.DbType.POSTGRESQL);
        assertThatThrownBy(() -> dialect.requireFirstPassSupport(metric())).hasMessageContaining("MySQL 8+ or Doris");
    }

    @Mock
    private ParameterizedSqlExecutor parameterizedSqlExecutor;
    @Mock
    private UserDataGrantDAO userDataGrantDAO;
    @Mock
    private PermissionService permissionService;
    @Mock
    private MetricTrendTime trendTime;

    private QueryMetricExecutor executor;

    @BeforeEach
    void setUp() {
        executor = new QueryMetricExecutor(parameterizedSqlExecutor, userDataGrantDAO, permissionService, trendTime);
    }

    private McpServiceSnapshot.MetricDraft metric() {
        return new McpServiceSnapshot.MetricDraft(
            "metric-1", "subject-1", "ds-1", "quality_daily_fpy", "质量日报 FPY",
            "Quality daily first pass yield", List.of("FPY", "质量合格率"), "quality-owner",
            "day", "FDate", "Asia/Shanghai", List.of("workshop", "model"),
            "SELECT * FROM quality_daily WHERE date >= {{start_date}}{{#if enabled}} AND enabled = 1{{/if}}",
            List.of(new MetricParameter("start_date", "String", true, null, "Start date")),
            30, 1000, 3);
    }

    @Test
    @DisplayName("queries a frozen metric by stable code and preserves metric evidence")
    void queriesMetricByCode() {
        SqlExecution sqlExecution = new SqlExecution("SELECT * FROM quality_daily WHERE date >= ?",
            List.of(StatementResult.select(List.of("fpy"), List.of(List.of(95.46)), false)),
            List.of("2026-09-01"), Map.of("start_date", com.dati.common.template.PreparedSql.ParameterUse.VALUE,
                "enabled", com.dati.common.template.PreparedSql.ParameterUse.PRESENT));
        when(parameterizedSqlExecutor.execute(any())).thenReturn(sqlExecution);

        long deadline = 123L;
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new com.dati.mcp.domain.model.param.QueryMetricArgs(
                "quality_daily_fpy", Map.of("start_date", "2026-09-01",
                    "enabled", "private nonempty text"), List.of("workshop")),
            List.of(), List.of(metric()), List.of(), deadline);

        MetricExecution result = (MetricExecution) executor.execute(ctx);

        assertThat(result.metric().metricId()).isEqualTo("metric-1");
        assertThat(result.metric().code()).isEqualTo("quality_daily_fpy");
        assertThat(result.metric().revision()).isEqualTo(3);
        assertThat(result.parameters()).containsEntry("start_date", "2026-09-01");
        assertThat(result.execution()).isSameAs(sqlExecution);
        assertThat(result.replayArguments().metric()).isEqualTo("metric-1");
        assertThat(result.replayArguments().arguments()).containsExactlyInAnyOrderEntriesOf(Map.of("start_date", "2026-09-01", "enabled", true));
        assertThat(result.replayArguments().dimensions()).containsExactly("workshop");
        assertThat(com.dati.common.JsonUtils.toJson(result)).doesNotContain("replay_arguments", "used_parameters");

        ArgumentCaptor<ToolExecutionContext> captor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(parameterizedSqlExecutor).execute(captor.capture());
        ToolExecutionContext delegated = captor.getValue();
        ToolConfig.ParamSqlConfig config = (ToolConfig.ParamSqlConfig) delegated.config();
        assertThat(config.getDataSourceId()).isEqualTo("ds-1");
        assertThat(config.getSqlTemplate()).contains("quality_daily");
        assertThat(delegated.argumentsMap()).containsEntry("start_date", "2026-09-01");
        assertThat(delegated.argumentsMap()).containsEntry("dimensions", List.of("workshop"));
        assertThat(delegated.deadlineNanos()).isEqualTo(deadline);
    }

    @Test
    @DisplayName("unknown metric is a parameter error")
    void unknownMetricFails() {
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new com.dati.mcp.domain.model.param.QueryMetricArgs("missing", Map.of(), List.of()),
            List.of(), List.of(metric()));

        assertThatThrownBy(() -> executor.execute(ctx))
            .isInstanceOf(ToolExecuteException.class)
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError()).isEqualTo(ToolError.PARAM_INVALID));
        verifyNoInteractions(parameterizedSqlExecutor);
    }

    @Test
    @DisplayName("dimensions outside the published metric contract are rejected")
    void rejectsUnpublishedDimension() {
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new com.dati.mcp.domain.model.param.QueryMetricArgs(
                "quality_daily_fpy", Map.of("start_date", "2026-09-01"), List.of("factory")),
            List.of(), List.of(metric()));

        assertThatThrownBy(() -> executor.execute(ctx))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("factory")
            .hasMessageContaining("allowed dimensions: workshop, model");
        verifyNoInteractions(parameterizedSqlExecutor);
    }

    @Test
    @DisplayName("undeclared argument keys are rejected with the accepted arguments")
    void rejectsUnknownArguments() {
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new QueryMetricArgs("quality_daily_fpy", Map.of("start_date", "2026-09-01", "startDate", "2026-09-01"), List.of()),
            List.of(), List.of(metric()));

        assertThatThrownBy(() -> executor.execute(ctx))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("Unknown arguments for metric quality_daily_fpy: startDate")
            .hasMessageContaining("start_date (String, required: Start date)")
            .hasMessageContaining("enabled")
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError()).isEqualTo(ToolError.PARAM_INVALID));
        verifyNoInteractions(parameterizedSqlExecutor);
    }

    @Test
    @DisplayName("a missing required argument lists the accepted arguments")
    void missingArgumentListsAcceptedArguments() {
        when(parameterizedSqlExecutor.execute(any())).thenThrow(new ToolExecuteException(ToolError.PARAM_MISSING, "start_date"));
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new QueryMetricArgs("quality_daily_fpy", Map.of(), List.of()), List.of(), List.of(metric()));

        assertThatThrownBy(() -> executor.execute(ctx))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageStartingWith("Missing required parameter: start_date. Accepted arguments for metric quality_daily_fpy: ")
            .hasMessageContaining("start_date (String, required: Start date)")
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError()).isEqualTo(ToolError.PARAM_MISSING));
    }

    @Test
    @DisplayName("metric SQL errors keep the database message and name the metric and arguments")
    void sqlErrorNamesMetricAndArguments() {
        when(parameterizedSqlExecutor.execute(any()))
            .thenThrow(new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR, "Incorrect DATETIME value: 'May'"));
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new QueryMetricArgs("quality_daily_fpy", Map.of("start_date", "May"), List.of()), List.of(), List.of(metric()));

        assertThatThrownBy(() -> executor.execute(ctx))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("SQL execution failed: Incorrect DATETIME value: 'May'")
            .hasMessageContaining("metric quality_daily_fpy")
            .hasMessageContaining("{\"start_date\":\"May\"}")
            .hasMessageContaining("inspect_metric")
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError()).isEqualTo(ToolError.SQL_EXECUTION_ERROR));
    }

    @Test
    @DisplayName("structured metrics accept dimension filters, and time bounds only with a time field")
    void structuredMetricAcceptsFiltersAndTimeBounds() {
        McpServiceSnapshot.MetricDraft untimed = new McpServiceSnapshot.MetricDraft(
            "metric-untimed", "subject-1", "ds-1", "order_total", "Order total", null,
            List.of(), "owner", null, null, null, List.of("customer"),
            List.of(new MetricDimension("customer", "public", "orders", "customer", null)),
            "COUNT(*)", "public", "orders", null, List.of(), 30, 1000, 1);
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new QueryMetricArgs("order_total", Map.of("customer", "Alice", "start_time", "2026-01-01"), List.of()),
            List.of(), List.of(untimed));

        assertThatThrownBy(() -> executor.execute(ctx))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("Unknown arguments for metric order_total: start_time")
            .hasMessageContaining("customer (dimension filter)");
        verifyNoInteractions(parameterizedSqlExecutor);
    }

    @Test
    @DisplayName("duplicate codes across scoped subjects are ambiguous")
    void duplicateCodesAreAmbiguous() {
        McpServiceSnapshot.MetricDraft second = new McpServiceSnapshot.MetricDraft(
            "metric-2", "subject-2", "ds-2", "quality_daily_fpy", "Other", null,
            null, null, null, null, null, List.of(), "SELECT 2", List.of(), 30, 1000, 1);
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new com.dati.mcp.domain.model.param.QueryMetricArgs("quality_daily_fpy", Map.of(), List.of()),
            List.of(), List.of(metric(), second));

        assertThatThrownBy(() -> executor.execute(ctx))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("ambiguous");
        verifyNoInteractions(parameterizedSqlExecutor);
    }

    @Test
    @DisplayName("nested dimensions cannot bypass the top-level allowlist")
    void rejectsNestedDimensions() {
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new com.dati.mcp.domain.model.param.QueryMetricArgs(
                "quality_daily_fpy", Map.of("dimensions", List.of("factory")), List.of()),
            List.of(), List.of(metric()));

        assertThatThrownBy(() -> executor.execute(ctx))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("top-level dimensions");
        verifyNoInteractions(parameterizedSqlExecutor);
    }

    @Test
    @DisplayName("raw metric placeholders are rejected before caller input can alter SQL")
    void rejectsRawPlaceholders() {
        McpServiceSnapshot.MetricDraft rawMetric = new McpServiceSnapshot.MetricDraft(
            "metric-raw", "subject-1", "ds-1", "raw_metric", "Raw", null,
            null, null, null, null, null, List.of(), "SELECT {{{columns}}} FROM quality_daily", List.of(), 30, 1000, 1);
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new com.dati.mcp.domain.model.param.QueryMetricArgs(
                "raw_metric", Map.of("columns", "*"), List.of()),
            List.of(), List.of(rawMetric));

        assertThatThrownBy(() -> executor.execute(ctx))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("bound placeholders");
        verifyNoInteractions(parameterizedSqlExecutor);
    }
    @Test
    @DisplayName("structured metrics generate grouped SQL through confirmed one-hop relations")
    void structuredMetricGeneratesGroupedSql() {
        McpServiceSnapshot.MetricDraft structured = new McpServiceSnapshot.MetricDraft(
            "metric-structured", "subject-1", "ds-1", "order_count", "Order count", null,
            List.of(), "owner", "day", "created_at", "Asia/Shanghai", List.of("customer"),
            List.of(new MetricDimension("customer", "public", "customers", "name", null)),
            "COUNT(*)", "public", "orders", null, List.of(), 30, 1000, 1);
        McpServiceSnapshot.TableRelationDraft relation = new McpServiceSnapshot.TableRelationDraft(
            "subject-1", "fact-id", "ds-1", "public", "orders", "customer_id",
            "dim-id", "ds-1", "public", "customers", "id", "MANY_TO_ONE", "owner", 1);
        SqlExecution sqlExecution = new SqlExecution("SELECT", List.of(), List.of());
        when(parameterizedSqlExecutor.execute(any())).thenReturn(sqlExecution);
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new com.dati.mcp.domain.model.param.QueryMetricArgs(
                "order_count", Map.of("start_time", "2026-01-01 00:00:00", "customer", "Alice"), List.of("customer")),
            List.of(), List.of(structured), List.of(relation));

        executor.execute(ctx);

        ArgumentCaptor<ToolExecutionContext> captor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(parameterizedSqlExecutor).execute(captor.capture());
        ToolConfig.ParamSqlConfig config = (ToolConfig.ParamSqlConfig) captor.getValue().config();
        assertThat(config.getSqlTemplate()).contains("d1.name AS customer");
        assertThat(config.getSqlTemplate()).contains("COUNT(*) AS metric_value");
        assertThat(config.getSqlTemplate()).contains("LEFT JOIN public.customers d1 ON f.customer_id = d1.id");
        assertThat(config.getSqlTemplate()).contains("f.created_at >= {{start_time}}");
        assertThat(config.getSqlTemplate()).contains("d1.name IN ({{customer}})");
        assertThat(config.getSqlTemplate()).contains("GROUP BY d1.name");
        assertThat(config.getParameters()).anyMatch(parameter -> "start_time".equals(parameter.getName())
            && "DateTime".equals(parameter.getType()));
        PreparedSql prepared = new SqlRenderer().render(new HandlebarsStyleParser().parse(config.getSqlTemplate()),
            Map.of("start_time", "2026-01-01 00:00:00", "customer", "Alice"));
        assertThat(prepared.sql()).contains("WHERE f.created_at >= ?");
        assertThat(prepared.sql()).contains("AND d1.name IN (?)");
        assertThat(prepared.bindings()).hasSize(2);
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    private McpServiceSnapshot.MetricDraft fpyMetric() {
        return fpyMetric("Asia/Shanghai");
    }

    private McpServiceSnapshot.MetricDraft fpyMetric(String timeZone) {
        return fpyMetric("day", timeZone);
    }

    private McpServiceSnapshot.MetricDraft fpyMetric(String grain, String timeZone) {
        return new McpServiceSnapshot.MetricDraft(
            "metric-fpy", "subject-1", "ds-1", "fpy", "First pass yield", null,
            List.of(), "owner", grain, "inspect_time", timeZone, List.of("line"),
            List.of(new MetricDimension("line", null, "mes_inspection", "line", null)),
            null,
            "COUNT(CASE WHEN inspect_type = 'FIRST' AND result = 'PASS' THEN 1 END)",
            "COUNT(CASE WHEN inspect_type = 'FIRST' THEN 1 END)",
            null, null, "mes_inspection", null, List.of(), 30, 1000, 1);
    }

    private ToolExecutionContext fpyCtx(McpServiceSnapshot.MetricDraft metric,
                                        Map<String, Object> arguments, List<String> dimensions) {
        return new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new com.dati.mcp.domain.model.param.QueryMetricArgs("fpy", arguments, dimensions),
            List.of(), List.of(metric));
    }

    private String capturedTemplate() {
        ArgumentCaptor<ToolExecutionContext> captor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(parameterizedSqlExecutor).execute(captor.capture());
        return ((ToolConfig.ParamSqlConfig) captor.getValue().config()).getSqlTemplate();
    }

    @Test
    void compilesMondayBucketsWithHalfOpenBoundsAndRecomputesRatiosPerBucket() {
        when(parameterizedSqlExecutor.execute(any())).thenReturn(new SqlExecution("SELECT", List.of(), List.of()));
        var args = Map.<String, Object>of("metric", "fpy", "dimensions", List.of("line"), "time_grain", "week",
            "arguments", Map.of("start_time", "2025-12-28T16:00:00Z", "end_time", "2026-01-05"),
            "order_by", Map.of("field", "metric_value", "direction", "desc"), "limit", 12);
        var binder = new ToolParameterBinder();
        try {
            var bound = binder.bind(com.dati.mcp.domain.model.param.QueryMetricArgs.class, args);
            var result = (MetricExecution) executor.execute(new ToolExecutionContext(
                "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(), bound, List.of(), List.of(fpyMetric())));
            assertThat(result.metric().grain()).isEqualTo("day");
            assertThat(result.timeGrain()).isEqualTo("week");
            var payload = com.dati.common.JsonUtils.parseJson(com.dati.common.JsonUtils.toJson(result));
            assertThat(payload.path("time_grain").asText()).isEqualTo("week");
            assertThat(payload.path("metric").path("grain").asText()).isEqualTo("day");
        } finally {
            binder.close();
        }

        var captor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(parameterizedSqlExecutor).execute(captor.capture());
        var query = captor.getValue();
        var config = (ToolConfig.ParamSqlConfig) query.config();
        var prepared = new SqlRenderer().render(new HandlebarsStyleParser().parse(config.getSqlTemplate()), query.argumentsMap());
        String monday = "DATE_SUB(DATE(f.inspect_time), INTERVAL WEEKDAY(f.inspect_time) DAY)";
        assertThat(prepared.sql()).contains(monday + " AS bucket_start", "GROUP BY " + monday + ", f.line",
            "f.inspect_time >= ?", "f.inspect_time < ?", "NULLIF", "ORDER BY metric_value DESC, bucket_start ASC, line ASC", "LIMIT 13");
        assertThat(config.getMaxRows()).isEqualTo(12);
        assertThat(prepared.bindings()).extracting(binding -> binding.value().toString())
            .containsExactly("2025-12-29T00:00", "2026-01-05T00:00");
        var analysis = SqlAnalyzer.analyze(prepared.sql());
        new SqlPolicy().validate(analysis);
        assertThat(analysis.referencedTables()).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource(value = {
        "day|DATE(f.inspect_time)",
        "month|CAST(DATE_FORMAT(f.inspect_time, '%Y-%m-01') AS DATE)"
    }, delimiter = '|')
    void compilesSupportedCalendarBuckets(String grain, String bucket) {
        when(parameterizedSqlExecutor.execute(any())).thenReturn(new SqlExecution("SELECT", List.of(), List.of()));
        var query = new QueryMetricArgs("fpy", Map.of("start_time", "2026-01-01", "end_time", "2026-02-01"),
            List.of(), grain, null, null);
        var result = (MetricExecution) executor.execute(new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(), query, List.of(), List.of(fpyMetric())));
        assertThat(result.metric().grain()).isEqualTo("day");
        assertThat(result.timeGrain()).isEqualTo(grain);
        assertThat(capturedTemplate()).contains(bucket + " AS bucket_start", "GROUP BY " + bucket,
            "ORDER BY bucket_start ASC", "LIMIT 1001");
    }

    @Test
    void bucketsTimestampsInMetricZoneAndComparesInstantBounds() {
        when(trendTime.isTimestamp(fpyMetric(), "+08:00", null)).thenReturn(true);
        when(parameterizedSqlExecutor.execute(any())).thenReturn(new SqlExecution("SELECT", List.of(), List.of()));
        var query = new QueryMetricArgs("fpy", Map.of("start_time", "2026-01-01", "end_time", "2026-01-01T18:00:00Z"),
            List.of(), "day", null, null);
        executor.execute(new ToolExecutionContext("svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            query, List.of(), List.of(fpyMetric())));
        var captor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(parameterizedSqlExecutor).execute(captor.capture());
        var execution = captor.getValue();
        var config = (ToolConfig.ParamSqlConfig) execution.config();
        var sql = new SqlRenderer().render(new HandlebarsStyleParser().parse(config.getSqlTemplate()), execution.argumentsMap());
        assertThat(sql.sql()).contains("DATE(CONVERT_TZ(", "'+00:00', '+08:00')",
            "UNIX_TIMESTAMP(f.inspect_time) >= ?", "UNIX_TIMESTAMP(f.inspect_time) < ?");
        assertThat(sql.bindings()).extracting(binding -> binding.value().toString())
            .containsExactly("1767196800", "1767290400");
        new SqlPolicy().validate(SqlAnalyzer.analyze(sql.sql()));
    }

    @ParameterizedTest
    @CsvSource({"false, 2026-01-01T00:00, 2026-01-02T00:00", "true, 1767196800, 1767283200"})
    void usesTheSameWindowForScalarGroupedAndTrendQueries(boolean timestamp, String expectedStart, String expectedEnd) {
        var metric = fpyMetric();
        if (timestamp) {
            when(trendTime.isTimestamp(metric, null, null)).thenReturn(true);
            when(trendTime.isTimestamp(metric, "+08:00", null)).thenReturn(true);
        }
        when(parameterizedSqlExecutor.execute(any())).thenReturn(new SqlExecution("SELECT", List.of(), List.of()));
        var window = Map.<String, Object>of("start_time", "2025-12-31T16:00:00Z", "end_time", "2026-01-02");
        for (var query : List.of(
                new QueryMetricArgs("fpy", window, List.of()),
                new QueryMetricArgs("fpy", window, List.of("line")),
                new QueryMetricArgs("fpy", window, List.of("line"), "day", null, 1))) {
            executor.execute(new ToolExecutionContext("svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
                query, List.of(), List.of(metric)));
        }

        var captor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(parameterizedSqlExecutor, org.mockito.Mockito.times(3)).execute(captor.capture());
        String column = timestamp ? "UNIX_TIMESTAMP(f.inspect_time)" : "f.inspect_time";
        for (var invocation : captor.getAllValues()) {
            var config = (ToolConfig.ParamSqlConfig) invocation.config();
            var prepared = new SqlRenderer().render(new HandlebarsStyleParser().parse(config.getSqlTemplate()),
                invocation.argumentsMap());
            assertThat(prepared.sql()).contains(column + " >= ?", column + " < ?");
            assertThat(prepared.bindings()).extracting(binding -> binding.value().toString())
                .containsExactly(expectedStart, expectedEnd);
        }
        var trendInvocation = captor.getValue();
        assertThat(((ToolConfig.ParamSqlConfig) trendInvocation.config()).getSqlTemplate())
            .contains("ORDER BY bucket_start ASC, line ASC\nLIMIT 2");
    }

    @Test
    void preservesLocalWallTimeForAOneSidedWindow() {
        when(parameterizedSqlExecutor.execute(any())).thenReturn(new SqlExecution("SELECT", List.of(), List.of()));
        executor.execute(fpyCtx(fpyMetric(), Map.of("start_time", "2026-01-01 07:05:00"), List.of("line")));

        var captor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(parameterizedSqlExecutor).execute(captor.capture());
        assertThat(captor.getValue().argumentsMap()).containsEntry("start_time", LocalDateTime.of(2026, 1, 1, 7, 5))
            .doesNotContainKey("end_time");
    }

    @ParameterizedTest
    @CsvSource({
        "Asia/Shanghai, 1991-04-01, 1991-05-01, Asia/Shanghai",
        "Asia/Shanghai, 1991-04-14T01:00:00+08:00, 1991-04-14T03:00:00+09:00, +08:00",
        "America/New_York, 2026-01-01, 2026-02-01, America/New_York",
        "+05:30, 2026-01-01, 2026-02-01, +05:30",
        "UTC, 2026-01-01, 2026-02-01, +00:00"
    })
    void usesNumericOffsetsOnlyWhenZoneRulesAllow(String zone, String start, String end, String mysqlZone) {
        var metric = fpyMetric(zone);
        when(trendTime.isTimestamp(metric, mysqlZone, null)).thenReturn(true);
        when(parameterizedSqlExecutor.execute(any())).thenReturn(new SqlExecution("SELECT", List.of(), List.of()));
        var args = new QueryMetricArgs("fpy", Map.of("start_time", start, "end_time", end), List.of(), "day", null, null);
        executor.execute(new ToolExecutionContext("svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            args, List.of(), List.of(metric)));
        assertThat(capturedTemplate()).contains("'+00:00', '" + mysqlZone + "')");
    }

    @Test
    void reportsMissingMysqlZoneTablesForNamedTimestampZone() throws java.sql.SQLException {
        var source = new com.dati.datasource.domain.model.DataSource();
        source.setType(com.dati.db.DbType.MYSQL);
        var sources = org.mockito.Mockito.mock(com.dati.datasource.domain.service.DataSourceService.class);
        when(sources.getDataSourceInternal("ds-1")).thenReturn(java.util.Optional.of(source));
        var connection = org.mockito.Mockito.mock(java.sql.Connection.class);
        var statement = org.mockito.Mockito.mock(java.sql.PreparedStatement.class);
        var rows = org.mockito.Mockito.mock(java.sql.ResultSet.class);
        when(connection.prepareStatement(any(String.class))).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(rows);
        when(rows.next()).thenReturn(true);
        when(rows.getString(1)).thenReturn("timestamp");
        try (var pools = org.mockito.Mockito.mockStatic(com.dati.db.HikariPoolManager.class)) {
            pools.when(() -> com.dati.db.HikariPoolManager.getQueryConnection("ds-1", new com.dati.db.JdbcConnector(source)))
                .thenReturn(connection);
            assertThatThrownBy(() -> new MetricTrendTime(sources).isTimestamp(fpyMetric(), "America/New_York", null))
                .isInstanceOfSatisfying(ToolExecuteException.class, error -> {
                    assertThat(error.getErrorCategory()).isEqualTo("TIME_ZONE_UNAVAILABLE");
                    assertThat(error).hasMessageContaining("load the MySQL time zone tables");
                });
            verify(statement).setString(1, "America/New_York");
        }
    }

    @Test
    void rejectsPostgresTrendsBeforeAcquiringADatabaseConnection() {
        var source = org.mockito.Mockito.mock(com.dati.datasource.domain.model.DataSource.class);
        when(source.getType()).thenReturn(com.dati.db.DbType.POSTGRESQL);
        var sources = org.mockito.Mockito.mock(com.dati.datasource.domain.service.DataSourceService.class);
        when(sources.getDataSourceInternal("ds-1")).thenReturn(java.util.Optional.of(source));
        var actualTrendTime = new MetricTrendTime(sources);
        try (var pools = org.mockito.Mockito.mockStatic(com.dati.db.HikariPoolManager.class)) {
            assertThatThrownBy(() -> actualTrendTime.isTimestamp(fpyMetric(), "Asia/Shanghai", null))
                .isInstanceOf(ToolExecuteException.class)
                .hasMessageContaining("only supported for MySQL");
            pools.verifyNoInteractions();
        }
    }

    @Test
    void rejectsInvalidTrendBoundsAndOrderingBeforeExecution() {
        var window = Map.<String, Object>of("start_time", "2026-01-01", "end_time", "2026-02-01");
        for (var query : List.of(
            new QueryMetricArgs("fpy", Map.of("start_time", "2026-01-01"), List.of(), "day", null, null),
            new QueryMetricArgs("fpy", Map.of("start_time", "2026-02-01", "end_time", "2026-01-01"), List.of(), "day", null, null),
            new QueryMetricArgs("fpy", window, List.of(), "day", new QueryMetricArgs.OrderBy("line", "asc"), null),
            new QueryMetricArgs("fpy", window, List.of(), "day", new QueryMetricArgs.OrderBy("metric_value", "invalid"), null),
            new QueryMetricArgs("fpy", window, List.of(), "day", null, 1001))) {
            assertThatThrownBy(() -> executor.execute(new ToolExecutionContext("svc-1", McpToolType.QUERY_METRIC,
                new ToolConfig.QueryMetricConfig(), query, List.of(), List.of(fpyMetric()))))
                .isInstanceOf(ToolExecuteException.class);
        }
        verifyNoInteractions(parameterizedSqlExecutor);
    }

    @Test
    void trendBoundErrorsNameTheBoundAndTheExpectedInput() {
        var missing = new QueryMetricArgs("fpy", Map.of("start_time", "2026-01-01"), List.of(), "day", null, null);
        var unparseable = new QueryMetricArgs("fpy", Map.of("start_time", "yesterday", "end_time", "2026-02-01"),
            List.of(), "day", null, null);

        assertThatThrownBy(() -> executor.execute(new ToolExecutionContext("svc-1", McpToolType.QUERY_METRIC,
            new ToolConfig.QueryMetricConfig(), missing, List.of(), List.of(fpyMetric()))))
            .hasMessageContaining("end_time is required; pass start_time (inclusive) and end_time (exclusive)");
        assertThatThrownBy(() -> executor.execute(new ToolExecutionContext("svc-1", McpToolType.QUERY_METRIC,
            new ToolConfig.QueryMetricConfig(), unparseable, List.of(), List.of(fpyMetric()))))
            .hasMessageContaining("start_time must be an ISO date (yyyy-MM-dd) or timestamp (yyyy-MM-dd HH:mm:ss");
        verifyNoInteractions(parameterizedSqlExecutor);
    }

    @Test
    void trendGrainErrorsListTheAvailableGrains() {
        var daily = new QueryMetricArgs("fpy", Map.of("start_time", "2026-01-01", "end_time", "2026-02-01"),
            List.of(), "day", null, null);

        assertThatThrownBy(() -> executor.execute(new ToolExecutionContext("svc-1", McpToolType.QUERY_METRIC,
            new ToolConfig.QueryMetricConfig(), daily, List.of(), List.of(fpyMetric("month", "Asia/Shanghai")))))
            .hasMessageContaining("time_grain day is not available for metric fpy; available: month");
        assertThatThrownBy(() -> executor.execute(new ToolExecutionContext("svc-1", McpToolType.QUERY_METRIC,
            new ToolConfig.QueryMetricConfig(), daily, List.of(), List.of(fpyMetric("day", "Mars/Base")))))
            .hasMessageContaining("Metric fpy does not support trend queries; omit time_grain");
        verifyNoInteractions(parameterizedSqlExecutor);
    }

    @Test
    @DisplayName("ratio metrics compile numerator over NULLIF-guarded denominator")
    void ratioMetricCompilesNullifGuardedQuotient() {
        SqlExecution sqlExecution = new SqlExecution("SELECT", List.of(), List.of());
        when(parameterizedSqlExecutor.execute(any())).thenReturn(sqlExecution);

        executor.execute(fpyCtx(fpyMetric(), Map.of(), List.of("line")));

        String template = capturedTemplate();
        assertThat(template).contains("(1.0 * (COUNT(CASE WHEN inspect_type = 'FIRST' AND result = 'PASS' THEN 1 END)))"
            + " / NULLIF((COUNT(CASE WHEN inspect_type = 'FIRST' THEN 1 END)), 0) AS metric_value");
        assertThat(template).contains("f.line AS line");
        assertThat(template).doesNotContain("LEFT JOIN");
    }

    @Test
    @DisplayName("callers without grants for the permission dimension are denied")
    void permissionDimensionWithoutGrantsIsDenied() {
        McpServiceSnapshot.MetricDraft metric = new McpServiceSnapshot.MetricDraft(
            "metric-fpy", "subject-1", "ds-1", "fpy", "First pass yield", null,
            List.of(), "owner", "day", "inspect_time", "Asia/Shanghai", List.of("line"),
            List.of(new MetricDimension("line", null, "mes_inspection", "line", null)),
            null,
            "COUNT(CASE WHEN inspect_type = 'FIRST' AND result = 'PASS' THEN 1 END)",
            "COUNT(CASE WHEN inspect_type = 'FIRST' THEN 1 END)",
            "line", null, "mes_inspection", null, List.of(), 30, 1000, 1);
        User user = new User();
        user.setId("user-1");
        user.setName("operator");
        RequestContext.setUser(user);
        when(permissionService.isAdmin(any(User.class))).thenReturn(false);
        when(userDataGrantDAO.findByUserIdAndGrantKeyAndDataSourceId("user-1", "line", "ds-1")).thenReturn(List.of());

        assertThatThrownBy(() -> executor.execute(fpyCtx(metric, Map.of(), List.of())))
            .isInstanceOf(ToolExecuteException.class)
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError()).isEqualTo(ToolError.ROW_PERMISSION_DENIED));
        verifyNoInteractions(parameterizedSqlExecutor);
    }

    @Test
    @DisplayName("a service-key call cannot query a metric restricted by a permission dimension")
    void serviceKeyCallCannotQueryPermissionDimensionMetric() {
        RequestContext.markServiceKeyCall();

        assertThatThrownBy(() -> executor.execute(fpyCtx(permissionMetric(List.of()), Map.of(), List.of())))
            .isInstanceOfSatisfying(ToolExecuteException.class, e -> {
                assertThat(e.getToolError()).isEqualTo(ToolError.USER_IDENTITY_REQUIRED);
                assertThat(e.getMessage()).contains("fpy", "line", "service key");
            });
        verifyNoInteractions(parameterizedSqlExecutor, userDataGrantDAO, permissionService);
    }

    @Test
    @DisplayName("a system context without a user reads a permission-dimension metric unfiltered")
    void systemContextReadsPermissionDimensionMetricUnfiltered() {
        when(parameterizedSqlExecutor.execute(any())).thenReturn(new SqlExecution("SELECT", List.of(), List.of()));

        executor.execute(fpyCtx(permissionMetric(List.of()), Map.of(), List.of("line")));

        ArgumentCaptor<ToolExecutionContext> captor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(parameterizedSqlExecutor).execute(captor.capture());
        assertThat(captor.getValue().argumentsMap()).doesNotContainKey("line");
        verifyNoInteractions(userDataGrantDAO, permissionService);
    }

    @Test
    @DisplayName("a published default for the permission dimension never replaces the caller's grants")
    void permissionDimensionDefaultIsIgnored() {
        User user = new User();
        user.setId("user-1");
        user.setName("operator");
        RequestContext.setUser(user);
        when(permissionService.isAdmin(any(User.class))).thenReturn(false);
        UserDataGrantPO grant = new UserDataGrantPO();
        grant.setGrantValue("L1");
        when(userDataGrantDAO.findByUserIdAndGrantKeyAndDataSourceId("user-1", "line", "ds-1")).thenReturn(List.of(grant));
        when(parameterizedSqlExecutor.execute(any())).thenReturn(new SqlExecution("SELECT", List.of(), List.of()));

        executor.execute(fpyCtx(permissionMetric(List.of(new MetricParameter("line", "String", false, "L2", "Line"))),
            Map.of(), List.of("line")));

        ArgumentCaptor<ToolExecutionContext> captor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(parameterizedSqlExecutor).execute(captor.capture());
        assertThat(captor.getValue().argumentsMap()).containsEntry("line", List.of("L1"));
    }

    @Test
    @DisplayName("a service-key call cannot run a metric template that reads the caller")
    void serviceKeyCallCannotRunCallerBoundMetricTemplate() {
        var mine = new McpServiceSnapshot.MetricDraft(
            "metric-mine", "subject-1", "ds-1", "my_orders", "My orders", null, List.of(), "owner",
            "day", null, null, List.of(), "SELECT COUNT(*) AS n FROM orders WHERE owner = {{_user.name}}",
            List.of(), 30, 1000, 1);
        RequestContext.markServiceKeyCall();

        assertThatThrownBy(() -> executor.execute(new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new QueryMetricArgs("my_orders", Map.of(), List.of()), List.of(), List.of(mine))))
            .isInstanceOfSatisfying(ToolExecuteException.class, e -> {
                assertThat(e.getToolError()).isEqualTo(ToolError.USER_IDENTITY_REQUIRED);
                assertThat(e.getMessage()).contains("my_orders", "_user.name");
            });
        verifyNoInteractions(parameterizedSqlExecutor);
    }

    @Test
    @DisplayName("a result reports that grants narrowed the permission dimension, unless the caller asked only for granted values")
    void grantsNarrowingTheRequestMarkTheResultFiltered() {
        User user = new User();
        user.setId("user-1");
        user.setName("operator");
        RequestContext.setUser(user);
        when(permissionService.isAdmin(any(User.class))).thenReturn(false);
        UserDataGrantPO grant = new UserDataGrantPO();
        grant.setGrantValue("L1");
        when(userDataGrantDAO.findByUserIdAndGrantKeyAndDataSourceId("user-1", "line", "ds-1")).thenReturn(List.of(grant));
        when(parameterizedSqlExecutor.execute(any())).thenAnswer(ignored -> new SqlExecution("SELECT",
            List.of(StatementResult.select(List.of("line"), List.of(List.of("L1")), false)), List.of()));

        for (Map<String, Object> request : List.<Map<String, Object>>of(Map.of(), Map.of("line", List.of("L1", "L2")))) {
            var result = (MetricExecution) executor.execute(fpyCtx(permissionMetric(List.of()), request, List.of("line")));
            assertThat(((StatementResult.SelectResult) result.execution().results().getFirst()).rowFiltered()).isTrue();
        }
        var exact = (MetricExecution) executor.execute(fpyCtx(permissionMetric(List.of()), Map.of("line", "L1"), List.of("line")));
        assertThat(((StatementResult.SelectResult) exact.execution().results().getFirst()).rowFiltered()).isFalse();
    }

    private static McpServiceSnapshot.MetricDraft permissionMetric(List<MetricParameter> parameters) {
        return new McpServiceSnapshot.MetricDraft(
            "metric-fpy", "subject-1", "ds-1", "fpy", "First pass yield", null,
            List.of(), "owner", "day", "inspect_time", "Asia/Shanghai", List.of("line"),
            List.of(new MetricDimension("line", null, "mes_inspection", "line", null)),
            null,
            "COUNT(CASE WHEN inspect_type = 'FIRST' AND result = 'PASS' THEN 1 END)",
            "COUNT(CASE WHEN inspect_type = 'FIRST' THEN 1 END)",
            "line", null, "mes_inspection", null, parameters, 30, 1000, 1);
    }

    @Test
    @DisplayName("grants force the permission dimension filter into the compiled SQL")
    void grantsForceDimensionFilter() {
        McpServiceSnapshot.MetricDraft metric = new McpServiceSnapshot.MetricDraft(
            "metric-fpy", "subject-1", "ds-1", "fpy", "First pass yield", null,
            List.of(), "owner", "day", "inspect_time", "Asia/Shanghai", List.of("line"),
            List.of(new MetricDimension("line", null, "mes_inspection", "line", null)),
            null,
            "COUNT(CASE WHEN inspect_type = 'FIRST' AND result = 'PASS' THEN 1 END)",
            "COUNT(CASE WHEN inspect_type = 'FIRST' THEN 1 END)",
            "line", null, "mes_inspection", null, List.of(), 30, 1000, 1);
        User user = new User();
        user.setId("user-1");
        user.setName("operator");
        RequestContext.setUser(user);
        when(permissionService.isAdmin(any(User.class))).thenReturn(false);
        UserDataGrantPO grant = new UserDataGrantPO();
        grant.setGrantValue("L1");
        when(userDataGrantDAO.findByUserIdAndGrantKeyAndDataSourceId("user-1", "line", "ds-1")).thenReturn(List.of(grant));
        SqlExecution sqlExecution = new SqlExecution("SELECT", List.of(), List.of());
        when(parameterizedSqlExecutor.execute(any())).thenReturn(sqlExecution);

        executor.execute(fpyCtx(metric, Map.of(), List.of("line")));

        String template = capturedTemplate();
        assertThat(template).contains("f.line IN ({{line}})");
        ArgumentCaptor<ToolExecutionContext> captor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(parameterizedSqlExecutor).execute(captor.capture());
        assertThat(captor.getValue().argumentsMap()).containsEntry("line", List.of("L1"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("caller-supplied values are intersected with grants")
    void requestedValuesAreIntersectedWithGrants(boolean trend) {
        McpServiceSnapshot.MetricDraft metric = new McpServiceSnapshot.MetricDraft(
            "metric-fpy", "subject-1", "ds-1", "fpy", "First pass yield", null,
            List.of(), "owner", "day", "inspect_time", "Asia/Shanghai", List.of("line"),
            List.of(new MetricDimension("line", null, "mes_inspection", "line", null)),
            null,
            "COUNT(CASE WHEN inspect_type = 'FIRST' AND result = 'PASS' THEN 1 END)",
            "COUNT(CASE WHEN inspect_type = 'FIRST' THEN 1 END)",
            "line", null, "mes_inspection", null, List.of(), 30, 1000, 1);
        User user = new User();
        user.setId("user-1");
        user.setName("operator");
        RequestContext.setUser(user);
        when(permissionService.isAdmin(any(User.class))).thenReturn(false);
        UserDataGrantPO grant = new UserDataGrantPO();
        grant.setGrantValue("L1");
        when(userDataGrantDAO.findByUserIdAndGrantKeyAndDataSourceId("user-1", "line", "ds-1")).thenReturn(List.of(grant));
        SqlExecution sqlExecution = new SqlExecution("SELECT", List.of(), List.of());
        when(parameterizedSqlExecutor.execute(any())).thenReturn(sqlExecution);

        if (trend) {
            var query = new QueryMetricArgs("fpy", Map.of("line", List.of("L1", "L2"),
                "start_time", "2026-01-01", "end_time", "2026-02-01"), List.of("line"), "day", null, null);
            executor.execute(new ToolExecutionContext("svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
                query, List.of(), List.of(metric)));
        } else {
            executor.execute(fpyCtx(metric, Map.of("line", List.of("L1", "L2")), List.of("line")));
        }

        ArgumentCaptor<ToolExecutionContext> captor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(parameterizedSqlExecutor).execute(captor.capture());
        assertThat(captor.getValue().argumentsMap()).containsEntry("line", List.of("L1"));
        if (trend) {
            var config = (ToolConfig.ParamSqlConfig) captor.getValue().config();
            var rendered = new SqlRenderer().render(new HandlebarsStyleParser().parse(config.getSqlTemplate()),
                captor.getValue().argumentsMap());
            assertThat(rendered.sql()).contains("AND f.line IN (?)");
            assertThat(rendered.bindings()).extracting(binding -> binding.value().toString())
                .containsExactly("2026-01-01T00:00", "2026-02-01T00:00", "L1");
        }
    }

    @Test
    @DisplayName("admins bypass row permission enforcement")
    void adminsBypassRowPermission() {
        McpServiceSnapshot.MetricDraft metric = new McpServiceSnapshot.MetricDraft(
            "metric-fpy", "subject-1", "ds-1", "fpy", "First pass yield", null,
            List.of(), "owner", "day", "inspect_time", "Asia/Shanghai", List.of("line"),
            List.of(new MetricDimension("line", null, "mes_inspection", "line", null)),
            null,
            "COUNT(CASE WHEN inspect_type = 'FIRST' AND result = 'PASS' THEN 1 END)",
            "COUNT(CASE WHEN inspect_type = 'FIRST' THEN 1 END)",
            "line", null, "mes_inspection", null, List.of(), 30, 1000, 1);
        User user = new User();
        user.setId("admin-1");
        user.setName("admin");
        RequestContext.setUser(user);
        when(permissionService.isAdmin(any(User.class))).thenReturn(true);
        SqlExecution sqlExecution = new SqlExecution("SELECT", List.of(), List.of());
        when(parameterizedSqlExecutor.execute(any())).thenReturn(sqlExecution);

        executor.execute(fpyCtx(metric, Map.of(), List.of("line")));

        String template = capturedTemplate();
        assertThat(template).doesNotContain("IN ({{line}})");
    }

    @Test
    @DisplayName("query metric arguments preserve explicit null values")
    void queryMetricArgumentsPreserveNullValues() {
        java.util.Map<String, Object> input = new java.util.LinkedHashMap<>();
        input.put("optional_filter", null);

        var args = new com.dati.mcp.domain.model.param.QueryMetricArgs("metric-1", input, null);

        assertThat(args.arguments()).containsEntry("optional_filter", null);
    }

    @Test
    @DisplayName("structured metrics can use row-preserving reverse one-hop relations")
    void structuredMetricUsesSafeReverseRelation() {
        McpServiceSnapshot.MetricDraft structured = new McpServiceSnapshot.MetricDraft(
            "metric-reverse", "subject-1", "ds-1", "customer_order_count", "Customer order count", null,
            List.of(), "owner", "day", "created_at", "Asia/Shanghai", List.of("order_status"),
            List.of(new MetricDimension("order_status", "public", "orders", "status", null)),
            "COUNT(*)", "public", "customers", null, List.of(), 30, 1000, 1);
        McpServiceSnapshot.TableRelationDraft relation = new McpServiceSnapshot.TableRelationDraft(
            "subject-1", "fact-id", "ds-1", "public", "orders", "customer_id",
            "dim-id", "ds-1", "public", "customers", "id", "ONE_TO_MANY", "owner", 1);
        when(parameterizedSqlExecutor.execute(any())).thenReturn(new SqlExecution("SELECT", List.of(), List.of()));
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new com.dati.mcp.domain.model.param.QueryMetricArgs("customer_order_count", Map.of(), List.of("order_status")),
            List.of(), List.of(structured), List.of(relation));

        executor.execute(ctx);

        ArgumentCaptor<ToolExecutionContext> captor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(parameterizedSqlExecutor).execute(captor.capture());
        ToolConfig.ParamSqlConfig config = (ToolConfig.ParamSqlConfig) captor.getValue().config();
        assertThat(config.getSqlTemplate()).contains("LEFT JOIN public.orders d1 ON f.id = d1.customer_id");
    }

    @Test
    @DisplayName("structured dimensions require a confirmed relation")
    void structuredMetricRejectsMissingRelation() {
        McpServiceSnapshot.MetricDraft structured = new McpServiceSnapshot.MetricDraft(
            "metric-structured", "subject-1", "ds-1", "order_count", "Order count", null,
            List.of(), "owner", "day", "created_at", "Asia/Shanghai", List.of("customer"),
            List.of(new MetricDimension("customer", "public", "customers", "name", null)),
            "COUNT(*)", "public", "orders", null, List.of(), 30, 1000, 1);
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.QUERY_METRIC, new ToolConfig.QueryMetricConfig(),
            new com.dati.mcp.domain.model.param.QueryMetricArgs(
                "order_count", Map.of(), List.of("customer")),
            List.of(), List.of(structured), List.of());

        assertThatThrownBy(() -> executor.execute(ctx))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("No confirmed one-hop table relation");
        verifyNoInteractions(parameterizedSqlExecutor);
    }


    @Test
    @DisplayName("grants for another data source do not apply")
    void grantsFromOtherDataSourceAreIgnored() {
        McpServiceSnapshot.MetricDraft metric = new McpServiceSnapshot.MetricDraft(
            "metric-fpy", "subject-1", "ds-1", "fpy", "First pass yield", null,
            List.of(), "owner", "day", "inspect_time", "Asia/Shanghai", List.of("line"),
            List.of(new MetricDimension("line", null, "mes_inspection", "line", null)),
            null,
            "COUNT(CASE WHEN inspect_type = 'FIRST' AND result = 'PASS' THEN 1 END)",
            "COUNT(CASE WHEN inspect_type = 'FIRST' THEN 1 END)",
            "line", null, "mes_inspection", null, List.of(), 30, 1000, 1);
        User user = new User();
        user.setId("user-1");
        user.setName("operator");
        RequestContext.setUser(user);
        when(permissionService.isAdmin(any(User.class))).thenReturn(false);
        // the caller's line=L1 grant exists only on a different data source
        when(userDataGrantDAO.findByUserIdAndGrantKeyAndDataSourceId("user-1", "line", "ds-1"))
            .thenReturn(List.of());

        assertThatThrownBy(() -> executor.execute(fpyCtx(metric, Map.of(), List.of())))
            .isInstanceOf(ToolExecuteException.class)
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError()).isEqualTo(ToolError.ROW_PERMISSION_DENIED));
        verifyNoInteractions(parameterizedSqlExecutor);
    }
}
