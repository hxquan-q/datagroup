package com.dati.semantic.domain.service;

import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.db.execution.QueryTableRules;
import com.dati.TestFixtures;
import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.template.HandlebarsStyleParser;
import com.dati.common.template.SqlRenderer;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.service.ParameterizedSqlExecutor;
import com.dati.mcp.domain.service.ScopeValidator;
import com.dati.mcp.domain.service.ToolExecutionContext;
import com.dati.mcp.domain.service.SystemVariableResolver;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.semantic.domain.model.ValidationCase;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.ValidationCaseDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.mcp.domain.service.McpTableRelationSnapshotService;
import com.dati.mcp.domain.service.QueryMetricExecutor;
import com.dati.mcp.server.pojo.MetricExecution;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.ValidationCasePO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.util.Optional;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ValidationCaseService unit tests")
class ValidationCaseServiceTest {
    @Mock private ValidationCaseDAO validationCaseDAO;
    @Mock private SubjectDAO subjectDAO;
    @Mock private MetricDAO metricDAO;
    @Mock private PermissionService permissionService;
    @Mock private SubjectTableDAO subjectTableDAO;
    @Mock private TableInfoDAO tableInfoDAO;
    @Mock private DataSourceDAO dataSourceDAO;
    @Mock private QueryMetricExecutor queryMetricExecutor;
    @Mock private McpTableRelationSnapshotService relationSnapshotService;
    @Mock private OntologyGraphService ontology;
    @InjectMocks private ValidationCaseService service;

    @BeforeEach
    void setUp() {
        User user = new User();
        user.setId(TestFixtures.TEST_USER_ID);
        user.setName(TestFixtures.TEST_USER_ID);
        RequestContext.setUser(user);
        SubjectPO subject = new SubjectPO();
        subject.setId("subject-1");
        subject.setCreatedBy(TestFixtures.TEST_USER_ID);
        subject.setDatasourceId("ds-1");
        MetricPO metric = new MetricPO();
        metric.setId("metric-1");
        metric.setSubjectId("subject-1");
        metric.setRevision(1);
        metric.setDataSourceId("ds-1");
        metric.setSqlTemplate("SELECT 1");
        metric.setParameters(java.util.List.of());
        metric.setTimeout(30);
        metric.setMaxRows(1000);
        lenient().when(subjectDAO.findById("subject-1")).thenReturn(Optional.of(subject));
        lenient().when(metricDAO.findById("metric-1")).thenReturn(Optional.of(metric));
        lenient().doAnswer(inv -> null).when(permissionService).requireCurrentUser(any(), anyString(), any(), anyString());
        lenient().when(validationCaseDAO.save(any(ValidationCasePO.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(dataSourceDAO.existsById("ds-1")).thenReturn(true);
        lenient().when(relationSnapshotService.buildRelationDrafts(any(), any())).thenReturn(java.util.List.of());
        lenient().when(ontology.buildSnapshot(any())).thenReturn(com.dati.semantic.domain.model.OntologyGraph.EMPTY);
        lenient().when(subjectTableDAO.findBySubjectId(anyString())).thenReturn(java.util.List.of());
        lenient().when(tableInfoDAO.findAllById(any())).thenReturn(java.util.List.of());
    }

    @AfterEach
    void tearDown() { RequestContext.getContext().clear(); }

    @Test
    void batchRunsEnabledCasesAndReportsFailuresAndErrors() {
        var pass = existingCase("EXECUTION_SUCCESS");
        var fail = existingCase("NON_EMPTY");
        fail.setId("case-2");
        var error = existingCase("EXECUTION_SUCCESS");
        error.setId("case-3");
        var disabled = existingCase("EXECUTION_SUCCESS");
        disabled.setId("case-4");
        disabled.setEnabled(false);
        when(validationCaseDAO.findBySubjectId("subject-1")).thenReturn(List.of(pass, fail, error, disabled));
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(pass));
        when(validationCaseDAO.findById("case-2")).thenReturn(Optional.of(fail));
        when(validationCaseDAO.findById("case-3")).thenReturn(Optional.of(error));
        when(queryMetricExecutor.execute(any())).thenReturn(metricExecution(new SqlExecution("SELECT 1",
            List.of(StatementResult.select(List.of("value"), List.of(), false)), List.of())))
            .thenReturn(metricExecution(new SqlExecution("SELECT 1",
                List.of(StatementResult.select(List.of("value"), List.of(), false)), List.of())))
            .thenThrow(new IllegalStateException("query unavailable"));

        var summary = service.runCasesBySubject("subject-1");

        assertThat(List.of(summary.total(), summary.pass(), summary.fail(), summary.error())).containsExactly(3, 1, 1, 1);
        assertThat(summary.failures()).extracting(ValidationCaseService.BatchRunFailure::message)
            .containsExactly("expected non-empty result but query returned zero rows", "query unavailable");
        verify(validationCaseDAO, never()).findById("case-4");
        verify(permissionService, times(4)).requireCurrentUser(eq(ResourceType.SUBJECT), eq("subject-1"),
            eq(Permission.EDIT), anyString());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "P1B_MYSQL_URL", matches = "jdbc:mysql:.*")
    void mysqlDuplicateDimensionKeyDoublesTheMetricAndBlocksPublish() throws java.sql.SQLException {
        String url = System.getenv("P1B_MYSQL_URL");
        String user = System.getenv().getOrDefault("P1B_MYSQL_USER", "root");
        String password = System.getenv().getOrDefault("P1B_MYSQL_PASSWORD", "");
        try (var connection = DriverManager.getConnection(url, user, password);
             var sql = connection.createStatement()) {
            String schema = connection.getCatalog();
            String suffix = java.util.UUID.randomUUID().toString().replace("-", "");
            String factTable = "p1b_fact_" + suffix;
            String dimensionTable = "p1b_dim_" + suffix;
            sql.execute("CREATE TABLE " + factTable + " (dimension_id INT, amount DECIMAL(10,2))");
            try {
                sql.execute("CREATE TABLE " + dimensionTable + " (id INT, category VARCHAR(20))");
                sql.execute("INSERT INTO " + factTable + " VALUES (1, 100)");
                sql.execute("INSERT INTO " + dimensionTable + " VALUES (1, 'A')");

                var item = existingCase("METRIC_VALUE");
                item.setArguments(java.util.Map.of());
                item.setDimensions(List.of("category"));
                item.setExpectedValue("100");
                item.setAbsoluteTolerance("0.01");
                when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
                when(validationCaseDAO.findBySubjectIdIn(List.of("subject-1"))).thenReturn(List.of(item));
                var metric = metricDAO.findById("metric-1").orElseThrow();
                metric.setFactSchema(schema);
                metric.setFactTableName(factTable);
                metric.setMeasureExpression("SUM(f.amount)");
                metric.setAllowedDimensions(List.of("category"));
                var dimension = new MetricDimension();
                dimension.setName("category");
                dimension.setTableName(dimensionTable);
                dimension.setColumn("category");
                metric.setDimensionMappings(List.of(dimension));
                when(tableInfoDAO.findAllById(any())).thenReturn(List.of(
                    scopedTable(schema, factTable), scopedTable(schema, dimensionTable)));
                when(relationSnapshotService.buildRelationDrafts(any(), any())).thenReturn(List.of(
                    new McpServiceSnapshot.TableRelationDraft("subject-1", "fact", "ds-1", schema, factTable, "dimension_id",
                        "dimension", "ds-1", schema, dimensionTable, "id", "MANY_TO_ONE", "test", 1)));
                var source = new DataSource();
                source.setJdbcUrl(url);
                source.setUsername(user);
                source.setPassword(password);
                source.setDefaultSchema(schema);
                var sources = mock(DataSourceService.class);
                when(sources.getDataSourceInternal("ds-1")).thenReturn(Optional.of(source));
                var parameterized = new ParameterizedSqlExecutor(new ScopeValidator(subjectDAO), sources,
                    new HandlebarsStyleParser(), new SqlRenderer(), new SystemVariableResolver(),
                    new QueryExecutionPipeline(500, 2 * 1024 * 1024, 15, 500_000, new QueryTableRules(mock(TableInfoDAO.class)), TestFixtures.noRowPolicies()));
                var realQuery = new QueryMetricExecutor(parameterized, null, permissionService, null);
                when(queryMetricExecutor.execute(any())).thenAnswer(call -> realQuery.execute(call.getArgument(0)));

                var baseline = service.runCase("case-1");
                assertThat(baseline.getLastStatus()).describedAs(baseline.getLastMessage()).isEqualTo("PASS");
                assertThat(baseline.getLastEvidence().get("sample_rows"))
                    .isEqualTo(List.of(List.of("A", new java.math.BigDecimal("100.00"))));
                assertThat(service.publishValidationIssues(List.of("subject-1"))).isEmpty();
                sql.execute("INSERT INTO " + dimensionTable + " VALUES (1, 'A')");
                var doubled = service.runCase("case-1");
                assertThat(doubled.getLastStatus()).describedAs(doubled.getLastMessage()).isEqualTo("FAIL");
                assertThat(doubled.getLastEvidence().get("sample_rows"))
                    .isEqualTo(List.of(List.of("A", new java.math.BigDecimal("200.00"))));
                assertThat(service.publishValidationIssues(List.of("subject-1"))).hasSize(1);
            } finally {
                sql.execute("DROP TABLE IF EXISTS " + factTable + ", " + dimensionTable);
            }
        }
    }

    private TableInfoPO scopedTable(String schema, String name) {
        var table = new TableInfoPO();
        table.setSchema(schema);
        table.setName(name);
        table.setDataSourceId("ds-1");
        return table;
    }

    @Test
    void reconcilesAtTheInclusiveToleranceAndInvalidatesWhenBaselineChanges() {
        var item = reconciliationCase();
        item.setRelativeTolerance("0.02");
        when(validationCaseDAO.findBySubjectIdIn(List.of("subject-1"))).thenReturn(List.of(item));
        when(queryMetricExecutor.execute(any())).thenAnswer(call -> {
            var context = call.<com.dati.mcp.domain.service.ToolExecutionContext>getArgument(0);
            var args = context.args(com.dati.mcp.domain.model.param.QueryMetricArgs.class);
            assertThat(args.arguments()).isEqualTo(item.getArguments());
            return scalar(args.metric().equals("baseline") ? 100 : 102);
        });

        var result = service.runCase("case-1");
        assertThat(result.getLastStatus()).describedAs(result.getLastMessage()).isEqualTo("PASS");
        assertThat(result.getLastEvidence()).containsEntry("metric_value", "102").containsEntry("baseline_value", "100");
        assertThat(service.publishValidationIssues(List.of("subject-1"))).isEmpty();
        metricDAO.findById("metric-1").orElseThrow().setRevision(2);
        assertThat(service.publishValidationIssues(List.of("subject-1")))
            .extracting(ValidationCaseService.PublishValidationIssue::message)
            .containsExactly("Validation case close rate regression: the metric changed after its latest run");
        metricDAO.findById("metric-1").orElseThrow().setRevision(1);
        metricDAO.findById("baseline").orElseThrow().setRevision(2);
        assertThat(service.publishValidationIssues(List.of("subject-1")))
            .extracting(ValidationCaseService.PublishValidationIssue::message)
            .containsExactly("Validation case close rate regression: the baseline metric changed after its latest run");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"empty", "multiple", "null", "truncated"})
    void rejectsIncompleteBaselineResults(String problem) {
        reconciliationCase();
        List<List<Object>> rows = switch (problem) {
            case "empty" -> List.of();
            case "multiple" -> List.of(List.of(1), List.of(1));
            case "null" -> List.of(java.util.Collections.singletonList(null));
            default -> List.of(List.of(1));
        };
        when(queryMetricExecutor.execute(any())).thenReturn(scalar(1), metricExecution(new SqlExecution(
            "SELECT value", List.of(StatementResult.select(List.of("value"), rows, problem.equals("truncated"))), List.of())));

        var result = service.runCase("case-1");
        assertThat(result.getLastStatus()).isEqualTo("ERROR");
        assertThat(result.getLastMessage()).contains("baseline metric", problem);
        assertThat(result.getLastEvidence()).doesNotContainKeys("metric_value", "baseline_value");
    }

    @Test
    void deniesReconciliationBeforeExecutingEitherMetricWhenBaselineSourceIsForbidden() {
        reconciliationCase();
        org.mockito.Mockito.doAnswer(call -> {
            if ("ds-2".equals(call.getArgument(0))) {
                throw new DatiException(ErrorCode.PERMISSION_DENIED);
            }
            return null;
        }).when(permissionService).requireDataSource(anyString(), eq(Permission.VIEW));

        assertThatThrownBy(() -> service.runCase("case-1")).isInstanceOf(DatiException.class);
        verify(queryMetricExecutor, never()).execute(any());
    }

    @Test
    void recordsBothValuesWhenReconciliationFailsInTheRegressionRun() {
        var item = reconciliationCase();
        item.setAbsoluteTolerance("1");
        when(validationCaseDAO.findBySubjectId("subject-1")).thenReturn(List.of(item));
        when(queryMetricExecutor.execute(any())).thenReturn(scalar(102), scalar(100));

        assertThat(service.runCasesBySubject("subject-1").fail()).isEqualTo(1);
        assertThat(item.getLastEvidence()).containsEntry("metric_value", "102").containsEntry("baseline_value", "100");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publicationRequiresARecheckWhenRelationsChangeDuringExecution(boolean reconciliation) {
        var item = reconciliation ? reconciliationCase() : existingCase("NON_EMPTY");
        if (!reconciliation) when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        when(validationCaseDAO.findBySubjectIdIn(List.of("subject-1"))).thenReturn(List.of(item));
        var added = new McpServiceSnapshot.TableRelationDraft("subject-1", "fact", "ds-1", "sales", "orders",
            "product_id", "dim", "ds-1", "sales", "product", "id", "MANY_TO_ONE", null, 1);
        var currentRelations = new java.util.ArrayList<McpServiceSnapshot.TableRelationDraft>();
        when(relationSnapshotService.buildRelationDrafts(any(), any())).thenAnswer(call -> List.copyOf(currentRelations));
        var executed = new java.util.ArrayList<List<McpServiceSnapshot.TableRelationDraft>>();
        when(queryMetricExecutor.execute(any())).thenAnswer(call -> {
            ToolExecutionContext context = call.getArgument(0);
            executed.add(context.relations());
            if (currentRelations.isEmpty()) currentRelations.add(added);
            return scalar(100);
        });

        assertThat(service.runCase("case-1").getLastStatus()).isEqualTo("PASS");
        assertThat(service.publishValidationIssues(List.of("subject-1")))
            .extracting(ValidationCaseService.PublishValidationIssue::kind)
            .containsExactly(ValidationCaseService.PublishValidationKind.STALE);
        assertThat(executed).hasSize(reconciliation ? 2 : 1).allMatch(List::isEmpty);
        assertThat(service.runCase("case-1").getLastStatus()).isEqualTo("PASS");
        assertThat(service.publishValidationIssues(List.of("subject-1"))).isEmpty();
    }

    @Test
    void validationUsesTheExecutedOntologyAndIgnoresDisplayOnlyChanges() {
        var item = existingCase("NON_EMPTY");
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        when(validationCaseDAO.findBySubjectIdIn(List.of("subject-1"))).thenReturn(List.of(item));
        var graph = graph("Sales", "fact");
        when(ontology.buildSnapshot(List.of("subject-1"))).thenReturn(graph, graph("Renamed", "fact"), graph("Sales", "other"));
        when(queryMetricExecutor.execute(any())).thenAnswer(call -> {
            ToolExecutionContext context = call.getArgument(0);
            assertThat(context.ontology()).isEqualTo(graph);
            return scalar(100);
        });
        assertThat(service.runCase("case-1").getLastStatus()).isEqualTo("PASS");
        assertThat(service.publishValidationIssues(List.of("subject-1"))).isEmpty();
        assertThat(service.publishValidationIssues(List.of("subject-1")))
            .extracting(ValidationCaseService.PublishValidationIssue::kind)
            .containsExactly(ValidationCaseService.PublishValidationKind.STALE);
    }

    private static com.dati.semantic.domain.model.OntologyGraph graph(String name, String table) {
        return new com.dati.semantic.domain.model.OntologyGraph(List.of(
            new com.dati.semantic.domain.model.OntologyGraph.Node("subject-1", "c", "sales", name,
                null, List.of(), table, "id", null)), List.of(), List.of());
    }

    private ValidationCasePO reconciliationCase() {
        var item = existingCase("METRIC_RECONCILIATION");
        item.setBaselineMetricId("baseline");
        var baseline = new MetricPO();
        baseline.setId("baseline");
        baseline.setSubjectId("subject-1");
        baseline.setRevision(1);
        baseline.setDataSourceId("ds-2");
        baseline.setSqlTemplate("SELECT 100");
        when(metricDAO.findById("baseline")).thenReturn(Optional.of(baseline));
        lenient().when(dataSourceDAO.existsById("ds-2")).thenReturn(true);
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        return item;
    }

    private MetricExecution scalar(int value) {
        return metricExecution(new SqlExecution("SELECT value",
            List.of(StatementResult.select(List.of("value"), List.of(List.of(value)), false)), List.of()));
    }

    @Test
    void metricValueAssertionBlocksPublishWhenTheValueDoubles() {
        ValidationCasePO item = existingCase("METRIC_VALUE");
        item.setExpectedValue("100");
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        when(validationCaseDAO.findBySubjectIdIn(java.util.List.of("subject-1"))).thenReturn(java.util.List.of(item));
        when(queryMetricExecutor.execute(any())).thenReturn(
            metricExecution(new SqlExecution("SELECT 100", java.util.List.of(StatementResult.select(
                java.util.List.of("metric_value"), java.util.List.of(java.util.List.of(100)), false)), java.util.List.of())),
            metricExecution(new SqlExecution("SELECT 200", java.util.List.of(StatementResult.select(
                java.util.List.of("metric_value"), java.util.List.of(java.util.List.of(200)), false)), java.util.List.of())));

        assertThat(service.runCase("case-1").getLastStatus()).isEqualTo("PASS");
        assertThat(service.publishValidationIssues(java.util.List.of("subject-1"))).isEmpty();
        assertThat(service.runCase("case-1").getLastStatus()).isEqualTo("FAIL");
        assertThat(service.publishValidationIssues(java.util.List.of("subject-1")))
            .extracting(ValidationCaseService.PublishValidationIssue::message)
            .containsExactly("Validation case close rate regression: the latest run did not pass");
        org.mockito.Mockito.verify(queryMetricExecutor, org.mockito.Mockito.times(2)).execute(any());
    }

    @Test
    void publicationReportsANeverRunCaseApartFromAFailedRun() {
        var pending = existingCase("NON_EMPTY");
        var errored = existingCase("NON_EMPTY");
        errored.setId("case-2");
        errored.setLastStatus("ERROR");
        when(validationCaseDAO.findBySubjectIdIn(List.of("subject-1"))).thenReturn(List.of(pending, errored));

        assertThat(service.publishValidationIssues(List.of("subject-1")))
            .extracting(ValidationCaseService.PublishValidationIssue::caseId,
                ValidationCaseService.PublishValidationIssue::kind,
                ValidationCaseService.PublishValidationIssue::message)
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple("case-1", ValidationCaseService.PublishValidationKind.NOT_RUN,
                    "Validation case close rate regression has not run"),
                org.assertj.core.groups.Tuple.tuple("case-2", ValidationCaseService.PublishValidationKind.FAILED,
                    "Validation case close rate regression: the latest run did not pass"));
        try {
            org.springframework.context.i18n.LocaleContextHolder.setLocale(java.util.Locale.SIMPLIFIED_CHINESE);
            assertThat(service.publishValidationIssues(List.of("subject-1")))
                .extracting(ValidationCaseService.PublishValidationIssue::message)
                .containsExactly("校验样例“close rate regression”尚未运行", "校验样例“close rate regression”最近一次运行未通过");
        } finally {
            org.springframework.context.i18n.LocaleContextHolder.resetLocaleContext();
        }
    }

    @ParameterizedTest
    @CsvSource({"100, 0.1, 0.02, 102, PASS", "-100, 0.1, 0.02, -102.01, FAIL",
        "0, 0.1, 0.5, 0.1, PASS", "0, 0.1, 0.5, 0.1001, FAIL"})
    void usesTheGreaterToleranceWithInclusiveDecimalBounds(String expected, String absolute, String relative,
                                                            String actual, String status) {
        ValidationCasePO item = existingCase("METRIC_VALUE");
        item.setExpectedValue(expected);
        item.setAbsoluteTolerance(absolute);
        item.setRelativeTolerance(relative);
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        when(queryMetricExecutor.execute(any())).thenReturn(metricExecution(new SqlExecution("SELECT 1",
            java.util.List.of(StatementResult.select(java.util.List.of("metric_value"),
                java.util.List.of(java.util.List.of(new java.math.BigDecimal(actual))), false)), java.util.List.of())));
        assertThat(service.runCase("case-1").getLastStatus()).isEqualTo(status);
    }

    @Test
    void changingAToleranceInvalidatesPassingEvidence() {
        var item = existingCase("METRIC_VALUE");
        item.setExpectedValue("100");
        item.setLastStatus("PASS");
        item.setAbsoluteTolerance("1");
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        var patch = new ValidationCase();
        patch.setAbsoluteTolerance("0.1");
        var updated = service.updateCase("case-1", patch);
        assertThat(updated.getAbsoluteTolerance()).isEqualTo("0.1");
        assertThat(updated.getLastStatus()).isNull();
    }

    @Test
    @DisplayName("create binds the case to the subject and metric")
    void createBindsSubjectAndMetric() {
        ValidationCase item = new ValidationCase();
        item.setMetricId("metric-1");
        item.setQuestion("质量日报直通率是多少？");
        item.setName("FPY regression");

        ValidationCase created = service.createCase("subject-1", item);

        assertThat(created.getSubjectId()).isEqualTo("subject-1");
        assertThat(created.getMetricId()).isEqualTo("metric-1");
        assertThat(created.getEnabled()).isTrue();
    }
    @Test
    @DisplayName("publish gate passes only current passing validation cases")
    void publishGatePassesCurrentPassingCases() {
        ValidationCasePO item = new ValidationCasePO();
        item.setName("FPY regression");
        item.setMetricId("metric-1");
        item.setSubjectId("subject-1");
        item.setEnabled(true);
        item.setLastStatus("PASS");
        item.setLastMetricRevision(1);
        item.setLastEvidence(java.util.Map.of("relation_fingerprint", ""));
        when(validationCaseDAO.findBySubjectIdIn(java.util.List.of("subject-1"))).thenReturn(java.util.List.of(item));

        assertThat(service.publishValidationIssues(java.util.List.of("subject-1"))).isEmpty();
    }

    @Test
    @DisplayName("publish gate blocks stale validation results")
    void publishGateBlocksStaleResults() {
        ValidationCasePO item = new ValidationCasePO();
        item.setName("FPY regression");
        item.setMetricId("metric-1");
        item.setSubjectId("subject-1");
        item.setEnabled(true);
        item.setLastStatus("PASS");
        item.setLastMetricRevision(1);
        item.setLastEvidence(java.util.Map.of("relation_fingerprint", "old"));
        when(validationCaseDAO.findBySubjectIdIn(java.util.List.of("subject-1"))).thenReturn(java.util.List.of(item));

        assertThat(service.publishValidationIssues(java.util.List.of("subject-1")))
            .extracting(ValidationCaseService.PublishValidationIssue::message)
            .containsExactly("Validation case FPY regression: table relations changed after its latest run");
    }

    @Test
    @DisplayName("run passes when execution succeeds and rows are returned for NON_EMPTY")
    void runPassesNonEmpty() {
        ValidationCasePO existing = existingCase("NON_EMPTY");
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(existing));
        when(queryMetricExecutor.execute(any())).thenReturn(metricExecution(new SqlExecution("SELECT 1",
            java.util.List.of(StatementResult.select(java.util.List.of("close_rate"), java.util.List.of(java.util.List.of(28.16)), false)),
            java.util.List.of())));

        ValidationCase result = service.runCase("case-1");

        assertThat(result.getLastStatus()).isEqualTo("PASS");
        assertThat(result.getLastMetricRevision()).isEqualTo(1);
        assertThat(result.getLastEvidence().get("returned_rows")).isEqualTo(1);
    }

    @Test
    void nonEmptyDistinguishesIncompleteEvidenceFromAnEmptyResult() {
        var item = existingCase("NON_EMPTY");
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        when(validationCaseDAO.findBySubjectIdIn(List.of("subject-1"))).thenReturn(List.of(item));
        var column = List.of("payload");
        when(queryMetricExecutor.execute(any())).thenReturn(
            metricExecution(new SqlExecution("SELECT payload", List.of(StatementResult.select(column, List.of(), true)), List.of())),
            metricExecution(new SqlExecution("SELECT payload", List.of(StatementResult.select(column, List.of(List.of("a")), true)), List.of())),
            metricExecution(new SqlExecution("SELECT first; SELECT second", List.of(
                StatementResult.select(column, List.of(), false), StatementResult.select(column, List.of(), true)), List.of())));

        var incomplete = service.runCase("case-1");
        assertThat(incomplete.getLastStatus()).isEqualTo("ERROR");
        assertThat(incomplete.getLastMessage()).contains("truncated");
        assertThat(incomplete.getLastEvidence()).containsEntry("returned_rows", 0).containsEntry("truncated", true);
        assertThat(service.publishValidationIssues(List.of("subject-1"))).hasSize(1);
        assertThat(service.runCase("case-1").getLastStatus()).isEqualTo("PASS");
        assertThat(service.publishValidationIssues(List.of("subject-1"))).isEmpty();
        var empty = service.runCase("case-1");
        assertThat(empty.getLastStatus()).isEqualTo("FAIL");
        assertThat(empty.getLastEvidence()).containsEntry("returned_rows", 0).containsEntry("truncated", false);
    }

    @Test
    @DisplayName("run fails assertion when NON_EMPTY returns zero rows")
    void runFailsWhenEmpty() {
        ValidationCasePO existing = existingCase("NON_EMPTY");
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(existing));
        when(queryMetricExecutor.execute(any())).thenReturn(metricExecution(new SqlExecution("SELECT 1",
            java.util.List.of(StatementResult.select(java.util.List.of("close_rate"), java.util.List.of(), false)),
            java.util.List.of())));

        ValidationCase result = service.runCase("case-1");

        assertThat(result.getLastStatus()).isEqualTo("FAIL");
        assertThat(result.getLastMessage()).contains("expected non-empty result");
    }


    @Test
    @DisplayName("run records an error when case dimensions are not allowed by the metric")
    void runErrorsWhenDimensionNotAllowed() {
        ValidationCasePO existing = existingCase("EXECUTION_SUCCESS");
        existing.setDimensions(java.util.List.of("workshop_id"));
        MetricPO metric = new MetricPO();
        metric.setId("metric-1");
        metric.setSubjectId("subject-1");
        metric.setRevision(2);
        metric.setDataSourceId("ds-1");
        metric.setSqlTemplate("SELECT 1");
        metric.setParameters(java.util.List.of());
        metric.setAllowedDimensions(java.util.List.of("org_id"));
        metric.setTimeout(30);
        metric.setMaxRows(1000);
        when(metricDAO.findById("metric-1")).thenReturn(Optional.of(metric));
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(existing));

        ValidationCase result = service.runCase("case-1");

        assertThat(result.getLastStatus()).isEqualTo("ERROR");
        assertThat(result.getLastMessage()).contains("dimensions are not allowed");
    }


    @Test
    @DisplayName("row count assertion fails when the query result is truncated")
    void rowCountFailsWhenTruncated() {
        ValidationCasePO existing = existingCase("ROW_COUNT");
        existing.setExpectedValue("1");
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(existing));
        when(queryMetricExecutor.execute(any())).thenReturn(metricExecution(new SqlExecution("SELECT 1",
            java.util.List.of(StatementResult.select(java.util.List.of("close_rate"), java.util.List.of(java.util.List.of(28.16)), true)),
            java.util.List.of())));

        ValidationCase result = service.runCase("case-1");

        assertThat(result.getLastStatus()).isEqualTo("FAIL");
        assertThat(result.getLastMessage()).contains("truncated");
    }

    @Test
    @DisplayName("editing executable inputs clears stale validation results")
    void editingExecutableInputsClearsLastResult() {
        ValidationCasePO existing = existingCase("NON_EMPTY");
        existing.setLastStatus("PASS");
        existing.setLastMessage("execution returned rows");
        existing.setLastRunAt(java.time.Instant.now());
        existing.setLastDurationMs(12L);
        existing.setLastMetricRevision(1);
        existing.setLastEvidence(java.util.Map.of("returned_rows", 1));
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(existing));
        ValidationCase patch = new ValidationCase();
        patch.setArguments(java.util.Map.of("org_id", 4));

        ValidationCase result = service.updateCase("case-1", patch);

        assertThat(result.getLastStatus()).isNull();
        assertThat(result.getLastRunAt()).isNull();
        assertThat(result.getLastEvidence()).isEmpty();
    }

    @Test
    void redactsMetricValueExpectationsAndResultForAViewerWithoutSourceAccess() {
        var item = passingMetricValueCase();
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        when(validationCaseDAO.findBySubjectId("subject-1", Pageable.unpaged())).thenReturn(new PageImpl<>(List.of(item)));
        when(dataSourceDAO.findById("ds-1")).thenReturn(Optional.of(metricDataSource()));

        assertRedacted(service.getCase("case-1"));
        assertRedacted(service.getCases("subject-1", Pageable.unpaged()).getContent().getFirst());
        assertThat(item.getExpectedValue()).isEqualTo("123.45");
        assertThat(item.getLastStatus()).isEqualTo("PASS");
    }

    @Test
    void retainsMetricValueDetailsForAViewerWithSourceAccess() {
        var item = passingMetricValueCase();
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        when(dataSourceDAO.findById("ds-1")).thenReturn(Optional.of(metricDataSource()));
        when(permissionService.can(anyString(), anyString(), eq(ResourceType.DATA_SOURCE),
            eq("ds-1"), eq(Permission.VIEW), anyString())).thenReturn(true);

        var result = service.getCase("case-1");
        assertThat(result.getExpectedValue()).isEqualTo("123.45");
        assertThat(result.getAbsoluteTolerance()).isEqualTo("0");
        assertThat(result.getRelativeTolerance()).isEqualTo("0");
        assertThat(result.getLastStatus()).isEqualTo("PASS");
        assertThat(result.getLastEvidence()).containsKey("sample_rows");
    }

    @Test
    void metricValuePublishGateDoesNotRevealWhetherAnUnauthorizedCasePassed() {
        var item = passingMetricValueCase();
        when(validationCaseDAO.findBySubjectIdIn(List.of("subject-1"))).thenReturn(List.of(item));
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireDataSource("ds-1", Permission.VIEW);
        for (String status : List.of("PASS", "FAIL")) {
            item.setLastStatus(status);
            assertThat(service.publishValidationIssues(List.of("subject-1"))).singleElement().satisfies(issue -> {
                assertThat(issue.kind()).isEqualTo(ValidationCaseService.PublishValidationKind.ACCESS_REQUIRED);
                assertThat(issue.caseId()).isNull();
                assertThat(issue.message()).isEqualTo("A validation requires access to its metric data source");
            });
        }
    }

    @Test
    void clearsMetricValueFieldsWhenSwitchingToExecutionOnlyEvenIfSentByTheClient() {
        var item = passingMetricValueCase();
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        var patch = new ValidationCase();
        patch.setAssertionType("EXECUTION_SUCCESS");
        patch.setExpectedValue("123.45");
        patch.setAbsoluteTolerance("0");
        patch.setRelativeTolerance("0");

        var result = service.updateCase("case-1", patch);

        assertThat(result.getExpectedValue()).isNull();
        assertThat(result.getAbsoluteTolerance()).isNull();
        assertThat(result.getRelativeTolerance()).isNull();
        assertThat(result.getLastStatus()).isNull();
        assertThat(item.getExpectedValue()).isNull();
        assertThat(item.getAbsoluteTolerance()).isNull();
        assertThat(item.getRelativeTolerance()).isNull();
    }

    @Test
    void switchingToRowCountWithoutAnExpectedCountDoesNotCarryOverTheMetricValue() {
        var item = passingMetricValueCase();
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        var patch = new ValidationCase();
        patch.setAssertionType("ROW_COUNT");

        var result = service.updateCase("case-1", patch);

        assertThat(result.getExpectedValue()).isNull();
        assertThat(result.getAbsoluteTolerance()).isNull();
        assertThat(result.getRelativeTolerance()).isNull();
    }

    @Test
    void rowCountKeepsItsOwnExpectedCountButIgnoresMetricValueTolerances() {
        var item = existingCase("ROW_COUNT");
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        var patch = new ValidationCase();
        patch.setExpectedValue("4");
        patch.setAbsoluteTolerance("0");

        var result = service.updateCase("case-1", patch);

        assertThat(result.getExpectedValue()).isEqualTo("4");
        assertThat(result.getAbsoluteTolerance()).isNull();
    }

    @Test
    void cannotCreateMetricValueCaseWithoutSourceAccess() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireDataSource("ds-1", Permission.VIEW);
        var item = new ValidationCase();
        item.setMetricId("metric-1");
        item.setName("value assertion");
        item.setQuestion("What is the metric value?");
        item.setAssertionType("METRIC_VALUE");
        item.setExpectedValue("4");

        assertThatThrownBy(() -> service.createCase("subject-1", item))
            .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        verify(validationCaseDAO, never()).save(any());
    }

    @Test
    void cannotConvertToMetricValueCaseWithoutSourceAccess() {
        var item = existingCase("EXECUTION_SUCCESS");
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireDataSource("ds-1", Permission.VIEW);
        var patch = new ValidationCase();
        patch.setAssertionType("METRIC_VALUE");
        patch.setExpectedValue("4");

        assertThatThrownBy(() -> service.updateCase("case-1", patch))
            .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        assertThat(item.getAssertionType()).isEqualTo("EXECUTION_SUCCESS");
        verify(validationCaseDAO, never()).save(any());
    }

    @Test
    void cannotExposeAMetricValueExpectationByChangingTheAssertionTypeWithoutSourceAccess() {
        var item = passingMetricValueCase();
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireDataSource("ds-1", Permission.VIEW);
        var patch = new ValidationCase();
        patch.setAssertionType("ROW_COUNT");

        assertThatThrownBy(() -> service.updateCase("case-1", patch))
            .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        assertThat(item.getAssertionType()).isEqualTo("METRIC_VALUE");
    }

    @Test
    void aDeletedMetricDataSourceDoesNotExposeAssertionDetailsOnReadOrRun() {
        var item = passingMetricValueCase();
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(item));
        when(dataSourceDAO.existsById("ds-1")).thenReturn(false);
        when(dataSourceDAO.findById("ds-1")).thenReturn(Optional.empty());
        assertRedacted(service.getCase("case-1"));
        assertRedacted(service.runCase("case-1"));
        assertThat(item.getLastStatus()).isEqualTo("ERROR");
    }

    private ValidationCasePO passingMetricValueCase() {
        var item = existingCase("METRIC_VALUE");
        item.setExpectedValue("123.45");
        item.setAbsoluteTolerance("0");
        item.setRelativeTolerance("0");
        item.setLastStatus("PASS");
        item.setLastMessage("value matched");
        item.setLastRunAt(Instant.now());
        item.setLastDurationMs(4L);
        item.setLastMetricRevision(1);
        item.setLastEvidence(Map.of("relation_fingerprint", "", "sample_rows", List.of(List.of(123.45))));
        return item;
    }

    private DataSourcePO metricDataSource() {
        var source = new DataSourcePO();
        source.setId("ds-1");
        source.setCreatedBy("someone-else");
        return source;
    }

    private void assertRedacted(ValidationCase item) {
        assertThat(item.getExpectedValue()).isNull();
        assertThat(item.getAbsoluteTolerance()).isNull();
        assertThat(item.getRelativeTolerance()).isNull();
        assertThat(item.getLastStatus()).isNull();
        assertThat(item.getLastMessage()).isNull();
        assertThat(item.getLastRunAt()).isNull();
        assertThat(item.getLastDurationMs()).isNull();
        assertThat(item.getLastMetricRevision()).isNull();
        assertThat(item.getLastEvidence()).containsExactlyEntriesOf(Map.of("result_redacted", true));
    }

    @Test
    @DisplayName("stored sample rows are redacted from users without data source access")
    void sampleRowsAreRedactedWithoutDataSourceAccess() {
        ValidationCasePO existing = existingCase("NON_EMPTY");
        existing.setLastEvidence(java.util.Map.of("returned_rows", 1, "sample_rows", java.util.List.of(java.util.List.of("secret"))));
        DataSourcePO dataSource = new DataSourcePO();
        dataSource.setId("ds-1");
        dataSource.setCreatedBy("someone-else");
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(existing));
        when(dataSourceDAO.findById("ds-1")).thenReturn(Optional.of(dataSource));

        ValidationCase result = service.getCase("case-1");

        assertThat(result.getLastEvidence()).doesNotContainKey("sample_rows");
        assertThat(result.getLastEvidence()).containsEntry("sample_rows_redacted", true);
    }


    @Test
    @DisplayName("run records an error when the metric data source was deleted")
    void runErrorsWhenDataSourceDeleted() {
        ValidationCasePO existing = existingCase("EXECUTION_SUCCESS");
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(existing));
        when(dataSourceDAO.existsById("ds-1")).thenReturn(false);

        ValidationCase result = service.runCase("case-1");

        assertThat(result.getLastStatus()).isEqualTo("ERROR");
        assertThat(result.getLastMessage()).contains("Data source not found");
    }

    @Test
    @DisplayName("a deleted data source invalidates an older passing result in case reads")
    void deletedDataSourceInvalidatesOldPass() {
        ValidationCasePO existing = existingCase("EXECUTION_SUCCESS");
        existing.setLastStatus("PASS");
        existing.setLastMessage("execution succeeded");
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(existing));
        when(dataSourceDAO.findById("ds-1")).thenReturn(Optional.empty());

        ValidationCase result = service.getCase("case-1");

        assertThat(result.getLastStatus()).isEqualTo("ERROR");
        assertThat(result.getLastMessage()).contains("data source is unavailable");
    }

    @Test
    @DisplayName("question-only edits keep the existing validation result")
    void questionOnlyEditKeepsLastResult() {
        ValidationCasePO existing = existingCase("NON_EMPTY");
        existing.setLastStatus("PASS");
        existing.setLastMessage("execution returned rows");
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(existing));
        ValidationCase patch = new ValidationCase();
        patch.setQuestion("修改后的业务问法");

        ValidationCase result = service.updateCase("case-1", patch);

        assertThat(result.getLastStatus()).isEqualTo("PASS");
        assertThat(result.getLastMessage()).isEqualTo("execution returned rows");
    }

    @Test
    @DisplayName("ignored expected values for non-row-count assertions do not clear results")
    void ignoredExpectedValueKeepsLastResult() {
        ValidationCasePO existing = existingCase("NON_EMPTY");
        existing.setLastStatus("PASS");
        when(validationCaseDAO.findById("case-1")).thenReturn(Optional.of(existing));
        ValidationCase patch = new ValidationCase();
        patch.setExpectedValue("");

        ValidationCase result = service.updateCase("case-1", patch);

        assertThat(result.getLastStatus()).isEqualTo("PASS");
    }

    private ValidationCasePO existingCase(String assertionType) {
        ValidationCasePO po = new ValidationCasePO();
        po.setId("case-1");
        po.setSubjectId("subject-1");
        po.setMetricId("metric-1");
        po.setName("close rate regression");
        po.setQuestion("广西二部工单关闭率");
        po.setArguments(java.util.Map.of("org_id", 14, "start", "2026-10-01 00:00:00", "end", "2026-10-02 00:00:00"));
        po.setAssertionType(assertionType);
        po.setEnabled(true);
        return po;
    }

    private MetricExecution metricExecution(SqlExecution execution) {
        return new MetricExecution(null, java.util.Map.of(), java.util.List.of(), execution);
    }

}
