package com.dati.mcp;

import com.dati.auth.domain.model.UserRole;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.base.EncryptionUtils;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.service.McpServicePublishService;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.mcp.domain.service.McpToolService;
import com.dati.mcp.domain.service.SystemVariableResolver;
import com.dati.mcp.domain.service.ToolResultCache;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.MetricParameter;
import com.dati.semantic.domain.service.MetricService;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.convention.TestBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1", "spring.datasource.url=jdbc:h2:mem:mcp-metric-input-meta;MODE=MySQL;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class McpMetricInputRecoveryTest {
    private static final String CODE = "metric-input-fixture";
    private static final String DISCOVERY_CODE = "metric-discovery-fixture";
    private static final String CACHE_CODE = "metric-cache-fixture";
    private static final String CACHE_METRIC = "cached_default_outcome";
    private static final String CLOCK_METRIC = "current_day_total";
    private static final String METRIC = "inspection_count";
    private static final String GROUP_METRIC = "inspection_group_count";
    private static final String LABEL_METRIC = "inspection_labeled_count";
    private static final String CASE_METRIC = "inspection_case_labels";
    private static final String DEFAULT_METRIC = "inspection_default_outcome";
    private static final String REQUIRED_WINDOW_METRIC = "inspection_required_window";
    private static final String COATING_WINDOW_METRIC = "coating_review_window";
    private static final String PACKING_WINDOW_METRIC = "packing_review_window";
    private static final String SUBJECT = "metric-input-subject";
    private static final String SOURCE = "metric-input-source";
    private static final String DATA_URL = "jdbc:h2:mem:mcp-metric-input-data";
    private static final String EXISTING_DATA_URL = DATA_URL + ";IFEXISTS=TRUE";
    private static final String READER = "fixture_reader";
    private static final String END_ONLY_METRIC = "completion_end_only";
    private static final String END_GROUP_METRIC = "completion_by_end_label";
    private static final String EXACT_SEARCH_CODE = "metric-exact-search-fixture";
    private static final String EXACT_ALIAS_METRIC = "rank_z_approved_load";
    private static final String EXACT_CODE_METRIC = "rank_zz_finished_load";

    @Value("${local.server.port}") private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private ApiKeyService keys;
    @Autowired private McpServiceService services;
    @Autowired private McpServicePublishService publisher;
    @Autowired private McpToolService tools;
    @Autowired private MetricService metrics;
    @Autowired private ToolResultCache resultCache;
    @TestBean(name = "systemVariableResolver", methodName = "controlledSystemVariables", enforceOverride = true)
    private SystemVariableResolver systemVariables;

    private String apiKey;
    private User actor;

    @BeforeAll
    void publishMetricFixture() throws Exception {
        actor = new User();
        actor.setName("metric-input-owner");
        actor.setRole(UserRole.ADMIN);
        actor.setDisplayName("Local metric operator");
        actor.setId(users.save(UserMapper.toUserPO(actor, "unused")).getId());
        apiKey = keys.create(actor.getId(), "loopback metric input", null).plaintext();
        prepareMetadata(actor.getId());
        prepareReadOnlySource();
        publishFixture(actor);
    }

    @Test
    void sdkDistinguishesInvalidMetricInputsFromAValidEmptyWindowAndCanRetry() {
        try (var client = connectMcp()) {
            assertThat(client.initialize().meta()).containsEntry(
                "datagroup/publishedService", Map.of("code", CODE, "version", 1));
            var tools = client.listTools(null);
            assertThat(tools.tools()).filteredOn(tool -> List.of("query_metric", "inspect_metric").contains(tool.name()))
                .hasSize(2).allSatisfy(tool -> assertThat(tool.annotations().readOnlyHint()).isTrue());
            var inspection = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", METRIC)));
            assertThat(inspection.isError()).isFalse();
            var inspected = JsonUtils.parseJson(JsonUtils.toJson(inspection.structuredContent()));
            assertThat(inspected.path("filterable_fields").toString()).contains("plant", "start_time", "end_time");

            assertToolError(query(client, List.of("station"), Map.of()), "Dimensions are not allowed", "allowed dimensions: plant");
            assertToolError(query(client, List.of("plant"), Map.of("start_time", "2026-02-30")), "start_time", "ISO");
            assertToolError(query(client, List.of("plant"), Map.of("start_time", "2026-06-01", "end_time", "2026-05-01")),
                "start_time must be before end_time");
            var empty = query(client, List.of("plant"), Map.of("start_time", "2026-03-01", "end_time", "2026-04-01"));
            assertThat(empty.isError()).isFalse();
            var noRows = select(empty);
            assertThat(noRows.path("success").asBoolean()).isTrue();
            assertThat(noRows.path("rows").isArray()).isTrue();
            assertThat(noRows.path("rows").size()).isZero();

            assertToolError(query(client, List.of("plant"), Map.of("start_time", "", "end_time", "2026-06-01")),
                "start_time", "ISO");
            assertToolError(query(client, List.of("plant"), Map.of("end_time", "  ")), "end_time", "ISO");
            var corrected = query(client, List.of("plant"), Map.of("start_time", "2026-05-01", "end_time", "2026-06-01"));
            assertThat(corrected.isError()).isFalse();
            var may = select(corrected);
            assertThat(may.path("success").asBoolean()).isTrue();
            assertThat(may.path("rows").size()).isEqualTo(1);
            assertThat(may.path("rows").path(0).path(0).asText()).isEqualTo("NORTH");
            assertThat(may.path("rows").path(0).path(1).asInt()).isEqualTo(2);

            var unbounded = query(client, List.of("plant"), Map.of());
            assertThat(unbounded.isError()).isFalse();
            assertThat(select(unbounded).path("rows").path(0).path(1).asInt()).isEqualTo(3);
        }
    }

    @Test
    void sdkDistinguishesTheEndDateBusinessFilterFromAnActualWindowBound() {
        try (var client = connectMcp()) {
            client.initialize();
            var cutoff = Map.<String, Object>of("end_time", "2026-05-07");

            var businessDimension = query(client, END_GROUP_METRIC, List.of("plant"), cutoff);
            assertThat(businessDimension.isError()).isFalse();
            assertThat(select(businessDimension).path("rows").toString())
                .as("an end-date dimension selects this date without also excluding it").isEqualTo("[[\"NORTH\",1]]");
            var freeStart = query(client, END_GROUP_METRIC, List.of("plant"), Map.of("start_time", "2026-05-07"));
            assertThat(freeStart.isError()).isFalse();
            assertThat(select(freeStart).path("rows").toString()).isEqualTo("[[\"NORTH\",2]]");
            var both = query(client, END_GROUP_METRIC, List.of("plant"),
                Map.of("start_time", "2026-05-07", "end_time", "2026-05-07"));
            assertThat(both.isError()).isFalse();
            assertThat(select(both).path("rows")).isEqualTo(select(businessDimension).path("rows"));
            var typo = query(client, END_GROUP_METRIC, List.of("plant"), Map.of("deadline_typo", "2026-05-07"));
            assertToolError(typo, "end_time (dimension filter)", "start_time (window start, inclusive)");
            assertThat(typo.meta()).containsEntry("datagroup/errorCode", "PARAM_INVALID");
            var limited = query(client, END_ONLY_METRIC, List.of("plant"), cutoff);
            assertThat(limited.isError()).isFalse();
            assertThat(select(limited).path("rows").toString()).isEqualTo("[[\"NORTH\",1]]");

            var inspected = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", END_GROUP_METRIC)));
            assertThat(inspected.isError()).isFalse();
            var details = JsonUtils.parseJson(JsonUtils.toJson(inspected.structuredContent()));
            assertThat(details.path("filterable_fields").toString()).contains("\"start_time\"", "\"end_time\"");
            assertThat(details.path("dimensions").path(1).path("name").asText()).isEqualTo("end_time");
            assertThat(details.path("available_grains").size()).isZero();

            var search = client.callTool(new McpSchema.CallToolRequest("search_semantics", Map.of("keywords", List.of(END_ONLY_METRIC))));
            assertThat(search.isError()).isFalse();
            var hit = JsonUtils.parseJson(JsonUtils.toJson(search.structuredContent())).path("metrics").path(0);
            var example = hit.path("call_example");
            assertThat(example.path("metric").asText()).isEqualTo(hit.path("metric_id").asText());
            assertThat(example.path("arguments").path("end_time").asText()).isEqualTo("2026-05-07");
            assertThat(example.path("arguments").has("start_time")).isFalse();
            var copied = client.callTool(new McpSchema.CallToolRequest("query_metric", JsonUtils.toMap(example.toString())));
            assertThat(copied.isError()).isFalse();
            assertThat(select(copied).path("rows").toString()).isEqualTo("[[1]]");
            var copyResult = JsonUtils.parseJson(JsonUtils.toJson(copied.structuredContent()));
            assertThat(copyResult.path("time_grain").isNull()).isTrue();
            assertThat(copyResult.has("applied_defaults")).isFalse();

            var suggested = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", END_ONLY_METRIC)));
            assertThat(suggested.isError()).isFalse();
            var inspectExample = JsonUtils.parseJson(JsonUtils.toJson(suggested.structuredContent()))
                .path("example").path("arguments");
            assertThat(inspectExample.path("arguments")).isEqualTo(example.path("arguments"));
            assertThat(client.callTool(new McpSchema.CallToolRequest("query_metric",
                JsonUtils.toMap(inspectExample.toString()))).isError()).isFalse();
            assertToolError(query(client, END_ONLY_METRIC, List.of("plant"), Map.of()), "Missing required parameter: end_time");
        }
    }

    @Test
    void sdkKeepsPublishedMeasureDescriptionsWithCopiedResultsForSameNamedMetrics() {
        String serviceCode = "metric-result-context-fixture";
        var descriptions = List.of("Total elapsed time in minutes; each inspection contributes one hour.",
            "Total number of completed inspections.");
        asOwner(() -> {
            var metric = new Metric();
            metric.setName("Completed work");
            metric.setFactSchema("factory");
            metric.setFactTableName("inspections");
            metric.setDimensionMappings(List.of(
                new MetricDimension("plant", "factory", "inspections", "plant_code", "Plant")));
            metric.setCode("result_context_a_minutes");
            metric.setDescription(descriptions.get(0));
            metric.setMeasureExpression("SUM(60)");
            metrics.createMetric(SUBJECT, metric);
            metric.setCode("result_context_b_count");
            metric.setDescription(descriptions.get(1));
            metric.setMeasureExpression("COUNT(*)");
            metrics.createMetric(SUBJECT, metric);
            metric.setCode("result_context_c_unit_undocumented");
            metric.setDescription(null);
            metrics.createMetric(SUBJECT, metric);
            return publishService(serviceCode);
        });
        try (var client = connectMcp(serviceCode)) {
            client.initialize();
            var search = client.callTool(new McpSchema.CallToolRequest("search_semantics",
                Map.of("keywords", List.of("result_context_"))));
            assertThat(search.isError()).isFalse();
            var hits = JsonUtils.parseJson(JsonUtils.toJson(search.structuredContent())).path("metrics");
            assertThat(hits.size()).isEqualTo(3);
            for (int i = 0; i < hits.size(); i++) {
                var hit = hits.path(i);
                String metricId = hit.path("metric_id").asText();
                assertThat(hit.path("name").asText()).isEqualTo("Completed work");
                assertThat(metricId).isNotBlank();
                assertThat(hit.path("call_example").path("metric").asText()).isEqualTo(metricId);
                var inspected = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", metricId)));
                assertThat(inspected.isError()).isFalse();
                var definition = JsonUtils.parseJson(JsonUtils.toJson(inspected.structuredContent())).path("metric");
                var copied = client.callTool(new McpSchema.CallToolRequest("query_metric",
                    JsonUtils.toMap(hit.path("call_example").toString())));
                assertThat(copied.isError()).isFalse();
                assertThat(select(copied).path("columns").toString()).isEqualTo("[\"metric_value\"]");
                assertThat(select(copied).path("rows").path(0).path(0).asInt()).isEqualTo(i == 0 ? 180 : 3);
                var reported = JsonUtils.parseJson(JsonUtils.toJson(copied.structuredContent())).path("metric");
                assertThat(reported.path("metric_id").asText()).isEqualTo(metricId);
                assertThat(reported.path("code")).isEqualTo(definition.path("code"));
                if (i < descriptions.size()) {
                    assertThat(definition.path("description").asText()).isEqualTo(descriptions.get(i));
                    assertThat(reported.path("description").asText()).as("copied results retain the published measurement context")
                        .isEqualTo(descriptions.get(i));
                } else {
                    assertThat(definition.hasNonNull("description")).isFalse();
                    assertThat(reported.hasNonNull("description")).isFalse();
                }
                assertThat(reported.has("unit")).isFalse();
            }
        }
    }

    @Test
    void sdkCanRetryTheSameValidQueryAfterTheDataSourceRestarts() throws Exception {
        try (var client = connectMcp()) {
            var expectedVersion = Map.of("code", CODE, "version", 1);
            assertThat(client.initialize().meta()).containsEntry("datagroup/publishedService", expectedVersion);
            // Resolve a cold query independently of the successful windows used in other tests.
            Map<String, Object> arguments = Map.of("start_time", "2026-05-05", "end_time", "2026-05-15");
            try (var admin = DriverManager.getConnection(EXISTING_DATA_URL, "sa", "");
                 var statement = admin.createStatement()) {
                statement.execute("SHUTDOWN");
            }
            try {
                var offline = query(client, List.of("plant"), arguments);
                assertToolError(offline, "data source is unavailable", "retry the same request");
                assertThat(offline.meta()).containsEntry("datagroup/errorCode", "DATA_SOURCE_UNAVAILABLE");
                assertThat(offline.content()).singleElement().isInstanceOfSatisfying(McpSchema.TextContent.class,
                    text -> assertThat(text.text()).doesNotContain("HikariPool", "jdbc:", "fixture_reader",
                        "inspect_metric", "DB_CLOSE_ON_EXIT", "2026-05-05"));
                assertThat(offline.structuredContent()).isNull();
                var inspection = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", METRIC)));
                assertThat(inspection.isError()).isFalse();
            } finally {
                prepareReadOnlySource();
            }

            var retried = query(client, List.of("plant"), arguments);
            assertThat(retried.isError()).isFalse();
            var rows = select(retried);
            assertThat(rows.path("success").asBoolean()).isTrue();
            assertThat(rows.path("rows").size()).isEqualTo(1);
            assertThat(rows.path("rows").path(0).path(0).asText()).isEqualTo("NORTH");
            assertThat(rows.path("rows").path(0).path(1).asInt()).isEqualTo(1);
            assertThat(client.listTools(null).meta()).containsEntry("datagroup/publishedService", expectedVersion);
        }
    }

    @Test
    void sdkUsesOnlyExecutableGroupingFromInspectionAndActualResultColumns() {
        try (var client = connectMcp()) {
            client.initialize();
            var inspection = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", GROUP_METRIC)));
            assertThat(inspection.isError()).isFalse();
            var inspected = JsonUtils.parseJson(JsonUtils.toJson(inspection.structuredContent()));

            var exampleArgs = JsonUtils.toMap(inspected.path("example").path("arguments").toString());
            var example = client.callTool(new McpSchema.CallToolRequest("query_metric", exampleArgs));
            assertThat(example.isError()).as("the example from inspect_metric is executable: %s", example.content()).isFalse();
            assertThat(select(example).path("columns").toString()).isEqualTo("[\"plant\",\"metric_value\"]");
            assertThat(select(example).path("rows").toString()).isEqualTo("[[\"NORTH\",3]]");

            assertThat(inspected.path("groupable_dimensions").toString()).isEqualTo("[\"plant\"]");
            assertThat(inspected.path("filterable_fields").toString()).contains("plant", "outcome", "start_time", "end_time");
            assertToolError(query(client, GROUP_METRIC, List.of("outcome"), Map.of()), "Dimensions are not allowed", "outcome");
            assertToolError(query(client, GROUP_METRIC, List.of("retired_group"), Map.of()), "No structured table/column mapping");

            var filtered = client.callTool(new McpSchema.CallToolRequest("query_metric",
                Map.of("metric", GROUP_METRIC, "arguments", Map.of("outcome", "PASS"))));
            assertThat(filtered.isError()).isFalse();
            assertThat(select(filtered).path("columns").toString()).isEqualTo("[\"metric_value\"]");
            assertThat(select(filtered).path("rows").toString()).isEqualTo("[[2]]");

            var empty = query(client, GROUP_METRIC, List.of("plant"), Map.of("outcome", "NOT_OBSERVED"));
            assertThat(empty.isError()).isFalse();
            assertThat(select(empty).path("columns").toString()).isEqualTo("[\"plant\",\"metric_value\"]");
            assertThat(select(empty).path("rows").size()).isZero();

            assertThat(inspected.path("available_grains").isArray()).isTrue();
            assertThat(inspected.path("available_grains").size()).isZero();
            var noH2Trend = client.callTool(new McpSchema.CallToolRequest("query_metric", Map.of("metric", GROUP_METRIC,
                "time_grain", "day", "arguments", Map.of("start_time", "2026-05-01", "end_time", "2026-06-01"))));
            assertToolError(noH2Trend, "time_grain is only supported for MySQL data sources");
        }
    }

    @Test
    void sdkResultDimensionsMatchColumnsForRepeatedGroupingAndHalfOpenDates() {
        try (var client = connectMcp()) {
            client.initialize();
            Map<String, Object> dates = Map.of("start_time", "2026-05-07", "end_time", "2026-06-01");
            var doubled = query(client, List.of("plant", "plant"), dates);
            assertThat(doubled.isError()).isFalse();
            var select = select(doubled);
            assertThat(select.path("columns").toString()).isEqualTo("[\"plant\",\"metric_value\"]");
            assertThat(select.path("rows").toString()).isEqualTo("[[\"NORTH\",1]]");

            var result = JsonUtils.parseJson(JsonUtils.toJson(doubled.structuredContent()));
            assertThat(result.path("dimensions").toString()).isEqualTo("[\"plant\"]");
            assertThat(result.path("parameters").path("dimensions").toString()).isEqualTo("[\"plant\"]");

            var canonical = query(client, List.of("plant"), dates);
            assertThat(canonical.isError()).isFalse();
            assertThat(select(canonical)).isEqualTo(select);
        }
    }

    @Test
    void sdkDistinguishesDeclaredMetricGrainFromActualTimeBucketing() {
        try (var client = connectMcp()) {
            client.initialize();
            var inspection = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", METRIC)));
            assertThat(inspection.isError()).isFalse();
            var inspected = JsonUtils.parseJson(JsonUtils.toJson(inspection.structuredContent()));
            assertThat(inspected.path("metric").path("grain").asText()).isEqualTo("day");
            assertThat(inspected.path("available_grains").size()).isZero();
            assertThat(inspected.path("example").path("arguments").has("time_grain")).isFalse();

            Map<String, Object> may = Map.of("start_time", "2026-05-01", "end_time", "2026-06-01");
            var aggregate = client.callTool(new McpSchema.CallToolRequest("query_metric",
                Map.of("metric", METRIC, "arguments", may)));
            assertThat(aggregate.isError()).isFalse();
            var result = JsonUtils.parseJson(JsonUtils.toJson(aggregate.structuredContent()));
            assertThat(result.path("metric").path("grain").asText()).isEqualTo("day");
            assertThat(select(aggregate).path("columns").toString()).isEqualTo("[\"metric_value\"]");
            assertThat(select(aggregate).path("rows").toString()).isEqualTo("[[2]]");
            assertThat(result.path("time_grain").isNull()).as("the aggregate has explicitly no applied time bucket").isTrue();
            assertThat(aggregate.content()).singleElement().isInstanceOfSatisfying(McpSchema.TextContent.class,
                text -> assertThat(JsonUtils.parseJson(text.text()).path("time_grain").isNull()).isTrue());

            Map<String, Object> july = Map.of("start_time", "2026-07-01", "end_time", "2026-08-01");
            var empty = query(client, List.of("plant"), july);
            assertThat(empty.isError()).isFalse();
            assertThat(select(empty).path("columns").toString()).isEqualTo("[\"plant\",\"metric_value\"]");
            assertThat(select(empty).path("rows").size()).isZero();
            assertThat(JsonUtils.parseJson(JsonUtils.toJson(empty.structuredContent())).path("time_grain").isNull()).isTrue();

            var unsupported = client.callTool(new McpSchema.CallToolRequest("query_metric",
                Map.of("metric", METRIC, "time_grain", "day", "arguments", may)));
            assertToolError(unsupported, "time_grain is only supported for MySQL data sources");
            assertThat(unsupported.meta()).containsEntry("datagroup/errorCode", "PARAM_INVALID");
            assertThat(unsupported.structuredContent()).isNull();
        }
    }

    @Test
    void sdkRejectsAmbiguousMeasureColumnsButKeepsFilteringAndRetrying() {
        try (var client = connectMcp()) {
            client.initialize();
            var attempted = query(client, LABEL_METRIC, List.of("metric_value"), Map.of("metric_value", "PASS"));
            assertThat(attempted.isError()).as("ambiguous result must be rejected; labels and rows were %s",
                attempted.isError() ? "" : select(attempted)).isTrue();
            assertToolError(attempted, "conflicts with a metric output column", "metric_value",
                "omit it from dimensions", "filter");
            assertThat(attempted.meta()).containsEntry("datagroup/errorCode", "PARAM_INVALID");
            assertThat(attempted.structuredContent()).isNull();

            var upperCase = query(client, LABEL_METRIC, List.of("METRIC_VALUE"), Map.of());
            assertToolError(upperCase, "conflicts with a metric output column", "METRIC_VALUE");

            var emptyWithAmbiguousLabels = query(client, LABEL_METRIC, List.of("metric_value"),
                Map.of("metric_value", "NOT_OBSERVED"));
            assertToolError(emptyWithAmbiguousLabels, "conflicts with a metric output column");

            var inspection = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", LABEL_METRIC)));
            assertThat(inspection.isError()).isFalse();
            var inspected = JsonUtils.parseJson(JsonUtils.toJson(inspection.structuredContent()));
            assertThat(inspected.path("groupable_dimensions").toString()).isEqualTo("[\"plant\",\"bucket_start\"]");
            assertThat(inspected.path("filterable_fields").toString()).contains("metric_value", "METRIC_VALUE");
            assertThat(inspected.path("example").path("arguments").path("dimensions").toString()).isEqualTo("[\"plant\"]");

            var retried = client.callTool(new McpSchema.CallToolRequest("query_metric", Map.of("metric", LABEL_METRIC,
                "dimensions", List.of("plant"), "arguments", Map.of("metric_value", "PASS"),
                "order_by", Map.of("field", "metric_value", "direction", "desc"))));
            assertThat(retried.isError()).isFalse();
            assertThat(select(retried).path("columns").toString()).isEqualTo("[\"plant\",\"metric_value\"]");
            assertThat(select(retried).path("rows").toString()).isEqualTo("[[\"NORTH\",2]]");

            var empty = query(client, LABEL_METRIC, List.of("plant"), Map.of("metric_value", "NOT_OBSERVED"));
            assertThat(empty.isError()).isFalse();
            assertThat(select(empty).path("columns").toString()).isEqualTo("[\"plant\",\"metric_value\"]");
            assertThat(select(empty).path("rows").size()).isZero();

            var ordinaryBucketName = query(client, LABEL_METRIC, List.of("bucket_start"), Map.of("metric_value", "PASS"));
            assertThat(ordinaryBucketName.isError()).isFalse();
            assertThat(select(ordinaryBucketName).path("columns").toString()).isEqualTo("[\"bucket_start\",\"metric_value\"]");
            assertThat(select(ordinaryBucketName).path("rows").size()).isEqualTo(2);
        }
    }

    @Test
    void sdkRejectsCaseFoldedGroupingLabelsWithoutLosingEitherFilter() {
        try (var client = connectMcp()) {
            client.initialize();
            var inspection = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", CASE_METRIC)));
            assertThat(inspection.isError()).isFalse();
            var inspected = JsonUtils.parseJson(JsonUtils.toJson(inspection.structuredContent()));
            assertThat(inspected.path("groupable_dimensions").toString()).isEqualTo("[\"state\",\"State\"]");
            assertThat(inspected.path("filterable_fields").toString()).contains("\"state\"", "\"State\"");

            var exampleArgs = JsonUtils.toMap(inspected.path("example").path("arguments").toString());
            var example = client.callTool(new McpSchema.CallToolRequest("query_metric", exampleArgs));
            assertThat(example.isError()).isFalse();
            assertThat(select(example).path("columns").toString()).isEqualTo("[\"state\",\"metric_value\"]");

            Map<String, Object> filters = Map.of("state", "PASS", "State", "FINAL");
            var both = query(client, CASE_METRIC, List.of("state", "State"), filters);
            assertThat(both.isError()).as("case-folded duplicate labels must be rejected; result was %s",
                both.isError() ? "" : select(both)).isTrue();
            assertToolError(both, "state", "State", "same output column label", "choose one grouping");
            assertThat(both.meta()).containsEntry("datagroup/errorCode", "PARAM_INVALID");
            assertThat(both.structuredContent()).isNull();

            var lower = query(client, CASE_METRIC, List.of("state"), filters);
            assertThat(lower.isError()).isFalse();
            assertThat(select(lower).path("columns").toString()).isEqualTo("[\"state\",\"metric_value\"]");
            assertThat(select(lower).path("rows").toString()).isEqualTo("[[\"PASS\",1]]");

            var upper = query(client, CASE_METRIC, List.of("State"), filters);
            assertThat(upper.isError()).isFalse();
            assertThat(select(upper).path("columns").toString()).isEqualTo("[\"state\",\"metric_value\"]");
            assertThat(select(upper).path("rows").toString()).isEqualTo("[[\"FINAL\",1]]");
            var result = JsonUtils.parseJson(JsonUtils.toJson(upper.structuredContent()));
            assertThat(result.path("dimensions").toString()).isEqualTo("[\"State\"]");

            var empty = query(client, CASE_METRIC, List.of("State"), Map.of("state", "NOT_OBSERVED", "State", "FINAL"));
            assertThat(empty.isError()).isFalse();
            assertThat(select(empty).path("columns").toString()).isEqualTo("[\"state\",\"metric_value\"]");
            assertThat(select(empty).path("rows").size()).isZero();
        }
    }

    @Test
    void sdkExplainsOnlyPublishedDefaultsThatActuallyFilteredTheResult() {
        try (var client = connectMcp()) {
            client.initialize();
            assertThat(client.listTools(null).tools()).filteredOn(tool -> tool.name().equals("query_metric"))
                .singleElement().satisfies(tool -> assertThat(tool.annotations().readOnlyHint()).isTrue());
            var inspection = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", DEFAULT_METRIC)));
            assertThat(inspection.isError()).isFalse();
            var inspected = JsonUtils.parseJson(JsonUtils.toJson(inspection.structuredContent()));
            assertThat(inspected.path("parameters").toString()).contains("outcome", "PASS");

            var omitted = query(client, DEFAULT_METRIC, List.of("plant"), Map.of());
            assertThat(omitted.isError()).isFalse();
            assertThat(select(omitted).path("rows").toString()).isEqualTo("[[\"NORTH\",2]]");
            var payload = JsonUtils.parseJson(JsonUtils.toJson(omitted.structuredContent()));
            assertThat(payload.path("applied_defaults").toString())
                .as("the count is narrowed by the published default, which must be explained")
                .isEqualTo("{\"outcome\":\"PASS\"}");
            assertThat(omitted.content()).singleElement().isInstanceOfSatisfying(McpSchema.TextContent.class,
                text -> assertThat(JsonUtils.parseJson(text.text()).path("applied_defaults"))
                    .isEqualTo(payload.path("applied_defaults")));

            var nullArgs = new HashMap<String, Object>();
            nullArgs.put("outcome", null);
            var missing = query(client, DEFAULT_METRIC, List.of("plant"), nullArgs);
            assertThat(missing.isError()).isFalse();
            assertThat(select(missing)).isEqualTo(select(omitted));
            assertThat(JsonUtils.parseJson(JsonUtils.toJson(missing.structuredContent())).path("applied_defaults"))
                .isEqualTo(payload.path("applied_defaults"));

            var explicit = query(client, DEFAULT_METRIC, List.of("plant"), Map.of("outcome", "FAIL"));
            assertThat(explicit.isError()).isFalse();
            assertThat(select(explicit).path("rows").toString()).isEqualTo("[[\"NORTH\",1]]");
            assertThat(JsonUtils.parseJson(JsonUtils.toJson(explicit.structuredContent())).has("applied_defaults")).isFalse();

            var sameAsDefault = query(client, DEFAULT_METRIC, List.of("plant"), Map.of("outcome", "PASS"));
            assertThat(sameAsDefault.isError()).isFalse();
            assertThat(select(sameAsDefault)).isEqualTo(select(omitted));
            assertThat(JsonUtils.parseJson(JsonUtils.toJson(sameAsDefault.structuredContent())).has("applied_defaults")).isFalse();

            var clearFilter = query(client, DEFAULT_METRIC, List.of("plant"), Map.of("outcome", ""));
            assertThat(clearFilter.isError()).isFalse();
            assertThat(select(clearFilter).path("rows").toString()).isEqualTo("[[\"NORTH\",3]]");
            assertThat(JsonUtils.parseJson(JsonUtils.toJson(clearFilter.structuredContent())).has("applied_defaults")).isFalse();

            var empty = query(client, DEFAULT_METRIC, List.of("plant"), Map.of("stage", "NOT_OBSERVED"));
            assertThat(empty.isError()).isFalse();
            assertThat(select(empty).path("columns").toString()).isEqualTo("[\"plant\",\"metric_value\"]");
            assertThat(select(empty).path("rows").size()).isZero();
            assertThat(JsonUtils.parseJson(JsonUtils.toJson(empty.structuredContent())).path("applied_defaults"))
                .isEqualTo(payload.path("applied_defaults"));
        }
    }

    @Test
    void sdkRequiresExplicitWindowParametersEvenWhenInspectionShowsSuggestions() {
        try (var client = connectMcp()) {
            client.initialize();
            var inspection = client.callTool(new McpSchema.CallToolRequest("inspect_metric",
                Map.of("metric", REQUIRED_WINDOW_METRIC)));
            assertThat(inspection.isError()).isFalse();
            var inspected = JsonUtils.parseJson(JsonUtils.toJson(inspection.structuredContent()));
            var start = inspected.path("parameters").path(0);
            assertThat(start.path("name").asText()).isEqualTo("start_time");
            assertThat(start.path("required").asBoolean()).isTrue();
            assertThat(start.path("default_value").asText()).isEqualTo("2026-05-07");

            var missingStart = query(client, REQUIRED_WINDOW_METRIC, List.of("plant"), Map.of("end_time", "2026-06-01"));
            assertThat(missingStart.isError()).as("a required start must not be filled silently; returned result was %s",
                missingStart.isError() ? "" : select(missingStart)).isTrue();
            assertToolError(missingStart, "Missing required parameter: start_time", "Accepted arguments");
            assertThat(missingStart.meta()).containsEntry("datagroup/errorCode", "PARAM_MISSING");
            assertThat(missingStart.structuredContent()).isNull();

            var missingEnd = query(client, REQUIRED_WINDOW_METRIC, List.of("plant"), Map.of("start_time", "2026-05-07"));
            assertToolError(missingEnd, "Missing required parameter: end_time");
            var missingBoth = query(client, REQUIRED_WINDOW_METRIC, List.of("plant"), Map.of());
            assertToolError(missingBoth, "Missing required parameter: start_time");

            var partial = new HashMap<String, Object>();
            partial.put("start_time", null);
            partial.put("end_time", "2026-06-01");
            assertToolError(query(client, REQUIRED_WINDOW_METRIC, List.of("plant"), partial), "Missing required parameter: start_time");

            var exampleArgs = JsonUtils.toMap(inspected.path("example").path("arguments").toString());
            var retried = client.callTool(new McpSchema.CallToolRequest("query_metric", exampleArgs));
            assertThat(retried.isError()).isFalse();
            assertThat(select(retried).path("rows").toString()).isEqualTo("[[\"NORTH\",1]]");
            assertThat(JsonUtils.parseJson(JsonUtils.toJson(retried.structuredContent())).has("applied_defaults")).isFalse();

            var alternate = query(client, REQUIRED_WINDOW_METRIC, List.of("plant"),
                Map.of("start_time", "2026-05-01", "end_time", "2026-06-01"));
            assertThat(alternate.isError()).isFalse();
            assertThat(select(alternate).path("rows").toString()).isEqualTo("[[\"NORTH\",2]]");
            var empty = query(client, REQUIRED_WINDOW_METRIC, List.of("plant"),
                Map.of("start_time", "2026-04-01", "end_time", "2026-05-01"));
            assertThat(empty.isError()).isFalse();
            assertThat(select(empty).path("columns").toString()).isEqualTo("[\"plant\",\"metric_value\"]");
            assertThat(select(empty).path("rows").size()).isZero();
        }
    }

    @Test
    void sdkCopiesRunnableTimeWindowsFromMultiKeywordDiscoveryForSameNamedMetrics() {
        try (var client = connectMcp()) {
            client.initialize();
            var search = client.callTool(new McpSchema.CallToolRequest("search_semantics",
                Map.of("keywords", List.of("  COATING LOT ", "Packing lot", "no matching phrase"))));
            assertThat(search.isError()).isFalse();
            var found = JsonUtils.parseJson(JsonUtils.toJson(search.structuredContent())).path("metrics");
            assertThat(found.size()).isEqualTo(2);
            assertThat(found.path(0).path("code").asText()).isEqualTo(COATING_WINDOW_METRIC);
            assertThat(found.path(1).path("code").asText()).isEqualTo(PACKING_WINDOW_METRIC);
            assertThat(found.path(0).path("name").asText()).isEqualTo(found.path(1).path("name").asText());
            assertThat(found.path(0).path("metric_id").asText()).isNotEqualTo(found.path(1).path("metric_id").asText());

            for (int i = 0; i < found.size(); i++) {
                var metric = found.path(i);
                var example = metric.path("call_example");
                assertThat(example.path("metric").asText()).isEqualTo(metric.path("metric_id").asText());
                var copied = client.callTool(new McpSchema.CallToolRequest("query_metric", JsonUtils.toMap(example.toString())));
                assertThat(copied.isError()).as("discovery example for %s; error code: %s", metric.path("code").asText(),
                    copied.meta() == null ? null : copied.meta().get("datagroup/errorCode")).isFalse();
                assertThat(select(copied).path("columns").toString()).isEqualTo("[\"metric_value\"]");
                assertThat(select(copied).path("rows").path(0).path(0).asInt()).isEqualTo(i + 1);
                var result = JsonUtils.parseJson(JsonUtils.toJson(copied.structuredContent()));
                assertThat(result.path("metric").path("metric_id").asText()).isEqualTo(example.path("metric").asText());
                assertThat(result.path("time_grain").isNull()).isTrue();
                assertThat(result.has("applied_defaults")).isFalse();
                assertThat(example.path("arguments").path("start_time").asText()).isEqualTo(i == 0 ? "2026-05-07" : "2026-05-01");
                assertThat(example.path("arguments").path("end_time").asText()).isEqualTo(i == 0 ? "2026-05-08" : "2026-06-01");

                var inspected = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", example.path("metric").asText())));
                assertThat(inspected.isError()).isFalse();
                var inspectExample = JsonUtils.parseJson(JsonUtils.toJson(inspected.structuredContent()))
                    .path("example").path("arguments");
                assertThat(inspectExample.path("metric").asText()).isEqualTo(example.path("metric").asText());
                assertThat(inspectExample.path("arguments")).isEqualTo(example.path("arguments"));
                assertThat(client.callTool(new McpSchema.CallToolRequest("query_metric",
                    JsonUtils.toMap(inspectExample.toString()))).isError()).isFalse();
            }
        }
    }

    @Test
    void sdkFindsExactPublishedAliasesAndCodesBeforePartialSearchHitsFillTheLimit() {
        asOwner(this::publishExactSearchFixture);
        try (var client = connectMcp(EXACT_SEARCH_CODE)) {
            client.initialize();

            var broad = client.callTool(new McpSchema.CallToolRequest("search_semantics",
                Map.of("keywords", List.of("packing throughput"))));
            assertThat(broad.isError()).isFalse();
            var broadBody = JsonUtils.parseJson(JsonUtils.toJson(broad.structuredContent()));
            var partial = broadBody.path("metrics");
            assertThat(partial.size()).isEqualTo(10);
            assertThat(broadBody.path("total_metrics").asInt()).isEqualTo(20);
            assertThat(broadBody.path("offset").asInt()).isEqualTo(0);
            assertThat(broadBody.path("has_more").asBoolean()).isTrue();
            assertThat(partial.path(0).path("code").asText()).isEqualTo("rank_a_partial_01");
            assertThat(partial.path(9).path("code").asText()).isEqualTo("rank_a_partial_10");

            var page2 = client.callTool(new McpSchema.CallToolRequest("search_semantics",
                Map.of("keywords", List.of("packing throughput"), "limit", 10, "offset", 10)));
            assertThat(page2.isError()).isFalse();
            var page2Body = JsonUtils.parseJson(JsonUtils.toJson(page2.structuredContent()));
            assertThat(page2Body.path("metrics").size()).isEqualTo(10);
            assertThat(page2Body.path("total_metrics").asInt()).isEqualTo(20);
            assertThat(page2Body.path("offset").asInt()).isEqualTo(10);
            assertThat(page2Body.path("has_more").asBoolean()).isFalse();
            assertThat(page2Body.path("metrics").path(0).path("code").asText()).isEqualTo("rank_a_partial_11");
            assertThat(page2Body.path("metrics").path(9).path("code").asText()).isEqualTo("rank_a_partial_20");

            var narrowed = client.callTool(new McpSchema.CallToolRequest("search_semantics",
                Map.of("keywords", List.of("packing throughput", "  APPROVED PACKING TOTAL  ",
                    "RANK_ZZ_FINISHED_LOAD", "not a published phrase"))));
            assertThat(narrowed.isError()).isFalse();
            var narrowedBody = JsonUtils.parseJson(JsonUtils.toJson(narrowed.structuredContent()));
            var ranked = narrowedBody.path("metrics");
            assertThat(ranked.size()).isEqualTo(10);
            assertThat(narrowedBody.path("total_metrics").asInt()).isEqualTo(22);
            assertThat(narrowedBody.path("has_more").asBoolean()).isTrue();
            var target = ranked.path(0);
            assertThat(target.path("code").asText()).as("an exact alias must survive the discovery limit").isEqualTo(EXACT_ALIAS_METRIC);
            assertThat(ranked.path(1).path("code").asText()).isEqualTo(EXACT_CODE_METRIC);
            assertThat(ranked.path(2).path("code").asText()).isEqualTo("rank_a_partial_01");

            String targetId = target.path("metric_id").asText();
            assertThat(target.path("call_example").path("metric").asText()).isEqualTo(targetId);
            var inspection = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", targetId)));
            assertThat(inspection.isError()).isFalse();
            var definition = JsonUtils.parseJson(JsonUtils.toJson(inspection.structuredContent()));
            assertThat(definition.path("metric").path("metric_id").asText()).isEqualTo(targetId);
            assertThat(definition.path("metric").path("code").asText()).isEqualTo(EXACT_ALIAS_METRIC);

            var copied = client.callTool(new McpSchema.CallToolRequest("query_metric",
                JsonUtils.toMap(target.path("call_example").toString())));
            assertThat(copied.isError()).isFalse();
            assertThat(select(copied).path("rows").toString()).isEqualTo("[[2]]");
            var info = JsonUtils.parseJson(JsonUtils.toJson(copied.structuredContent()));
            assertThat(info.path("applied_defaults").path("outcome").asText()).isEqualTo("PASS");
            var corrected = query(client, targetId, List.of(), Map.of("outcome", "FAIL"));
            assertThat(corrected.isError()).isFalse();
            assertThat(select(corrected).path("rows").toString()).isEqualTo("[[1]]");
        }
    }

    @Test
    void sdkCopiesAWindowExampleThatUsesAnOptionalPublishedDateDefault() {
        String serviceCode = "metric-example-window-default-fixture";
        String metricCode = "cutoff_with_optional_window_start";
        asOwner(() -> {
            var metric = new Metric();
            metric.setCode(metricCode);
            metric.setName("Completions before the requested cutoff");
            metric.setFactSchema("factory");
            metric.setFactTableName("inspections");
            metric.setMeasureExpression("COUNT(*)");
            metric.setTimeField("completed_on");
            metric.setDimensionMappings(List.of(
                new MetricDimension("plant", "factory", "inspections", "plant_code", "Plant")));
            metric.setParameters(List.of(
                new MetricParameter("start_time", "DateTime", false, "2026-06-01", "Default start"),
                new MetricParameter("end_time", "DateTime", true, null, "Exclusive cutoff")));
            metrics.createMetric(SUBJECT, metric);
            return publishService(serviceCode);
        });
        try (var client = connectMcp(serviceCode)) {
            client.initialize();
            var direct = query(client, metricCode, List.of(), Map.of("end_time", "2026-06-02"));
            assertThat(direct.isError()).isFalse();
            assertThat(select(direct).path("rows").toString()).isEqualTo("[[1]]");
            var directResult = JsonUtils.parseJson(JsonUtils.toJson(direct.structuredContent()));
            assertThat(directResult.path("applied_defaults").path("start_time").asText()).isEqualTo("2026-06-01");

            var search = client.callTool(new McpSchema.CallToolRequest("search_semantics", Map.of("keywords", List.of(metricCode))));
            assertThat(search.isError()).isFalse();
            var hits = JsonUtils.parseJson(JsonUtils.toJson(search.structuredContent())).path("metrics");
            assertThat(hits.size()).isEqualTo(1);
            var example = hits.path(0).path("call_example");
            assertThat(example.path("arguments").has("start_time")).isFalse();
            var copied = client.callTool(new McpSchema.CallToolRequest("query_metric", JsonUtils.toMap(example.toString())));
            assertThat(copied.isError()).as("the copyable cutoff must work with the published default; error: %s",
                copied.meta() == null ? null : copied.meta().get("datagroup/errorCode")).isFalse();
            assertThat(example.path("arguments").path("end_time").asText()).isEqualTo("2026-06-02");
            assertThat(select(copied)).isEqualTo(select(direct));
            var copiedResult = JsonUtils.parseJson(JsonUtils.toJson(copied.structuredContent()));
            assertThat(copiedResult.path("applied_defaults")).isEqualTo(directResult.path("applied_defaults"));

            var inspection = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", metricCode)));
            assertThat(inspection.isError()).isFalse();
            var inspected = JsonUtils.parseJson(JsonUtils.toJson(inspection.structuredContent()));
            var inspectExample = inspected.path("example").path("arguments");
            assertThat(inspectExample.path("arguments")).isEqualTo(example.path("arguments"));
            var inspectedCopy = client.callTool(new McpSchema.CallToolRequest("query_metric", JsonUtils.toMap(inspectExample.toString())));
            assertThat(inspectedCopy.isError()).isFalse();
            assertThat(select(inspectedCopy)).isEqualTo(select(direct));
            assertToolError(query(client, metricCode, List.of(), Map.of()), "Missing required parameter: end_time");
        }
    }

    /** The owner holds a NORTH plant grant; the service key identifies no user and never borrows it. */
    @Test
    void sdkIsRefusedAMetricRestrictedPerUserWithTheServiceKey() {
        String serviceCode = "metric-per-user-fixture";
        String metricCode = "per_user_plant_total";
        asOwner(() -> {
            var metric = new Metric();
            metric.setCode(metricCode);
            metric.setName("Total in the caller's plants");
            metric.setFactSchema("factory");
            metric.setFactTableName("inspections");
            metric.setMeasureExpression("COUNT(*)");
            metric.setPermissionDimension("plant");
            metric.setDimensionMappings(List.of(
                new MetricDimension("plant", "factory", "inspections", "plant_code", "Plant")));
            metrics.createMetric(SUBJECT, metric);
            return publishService(serviceCode);
        });
        try (var client = connectMcp(serviceCode)) {
            client.initialize();
            var inspected = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", metricCode)));
            assertThat(inspected.isError()).isFalse();
            var refused = query(client, metricCode, List.of(), Map.of());
            assertToolError(refused, metricCode, "plant", "service key");
            assertThat(refused.meta()).containsEntry("datagroup/errorCode", "USER_IDENTITY_REQUIRED");
        }
    }

    @Test
    void sdkOnlySeesMeaningfulDescriptionChangesAfterPublication() throws Exception {
        String code = "description-draft-lifecycle";
        String name = "Published inspection service";
        String route = "/v1/mcp-services";
        try (var http = HttpClient.newHttpClient()) {
            var create = serviceHttp(http, "POST", route, Map.of("code", code, "name", "Inspection draft",
                "data_scopes", List.of(Map.of("scope_type", "SUBJECT", "reference_id", SUBJECT))));
            assertThat(create.statusCode()).isEqualTo(200);
            String id = JsonUtils.parseJson(create.body()).path("id").asText();
            assertThat(id).isNotBlank();
            route += "/" + id;
            assertThat(serviceJson(http, "GET", route, null).path("status").asText()).isEqualTo("DRAFT");
            assertThat(serviceJson(http, "PUT", route, Map.of("name", name)).path("id").asText()).isEqualTo(id);
            assertThat(serviceJson(http, "GET", route + "/diff", null).path("active_version_number").isNull()).isTrue();
            var draftDiff = serviceJson(http, "GET", route + "/diff", null);
            assertThat(hasChange(draftDiff, "BASIC_INFO", "ADDED")).isTrue();
            assertThat(hasChange(draftDiff, "DATA_SCOPE", "ADDED")).isTrue();

            String serviceKey = serviceJson(http, "GET", route + "/access", null).path("access_key").asText();
            assertThat(serviceKey).isEqualTo(serviceKey(code));
            var unavailable = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/" + code + "/mcp"))
                .header("Authorization", "Bearer " + serviceKey).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(Map.of("jsonrpc", "2.0", "id", 1,
                    "method", "initialize", "params", Map.of("protocolVersion", "2025-11-25", "capabilities", Map.of(),
                        "clientInfo", Map.of("name", "fixture", "version", "1")))))).build(),
                HttpResponse.BodyHandlers.ofString());
            assertThat(unavailable.statusCode()).isEqualTo(404);

            var first = serviceJson(http, "POST", route + "/publish", Map.of("release_note", "Initial release"));
            assertThat(serviceJson(http, "GET", route, null).path("active_version_id")).isEqualTo(first.path("id"));
            assertServiceDiscovery(code, name, null, 1);
            assertThat(serviceJson(http, "GET", route + "/diff", null).path("has_changes").asBoolean()).isFalse();

            serviceJson(http, "PUT", route, Map.of("name", name, "description", ""));
            var noChange = serviceJson(http, "GET", route + "/diff", null);
            assertThat(noChange.path("has_changes").asBoolean())
                .as("resaving an empty public description must not require another release").isFalse();
            assertThat(noChange.path("active_version_number").asInt()).isEqualTo(1);
            serviceJson(http, "PUT", route, Map.of("description", "   "));
            assertThat(serviceJson(http, "GET", route + "/diff", null).path("has_changes").asBoolean()).isFalse();
            assertServiceDiscovery(code, name, null, 1);

            String description = "Published quality inspection definitions";
            serviceJson(http, "PUT", route, Map.of("description", description));
            assertThat(serviceJson(http, "GET", route, null).path("description").asText()).isEqualTo(description);
            assertThat(hasChange(serviceJson(http, "GET", route + "/diff", null), "BASIC_INFO", "MODIFIED")).isTrue();
            assertServiceDiscovery(code, name, null, 1);
            var second = serviceJson(http, "POST", route + "/publish", Map.of("release_note", "Described release"));
            var live = serviceJson(http, "GET", route, null);
            assertThat(live.path("active_version_id")).isEqualTo(second.path("id"));
            assertThat(live.path("active_version_number").asInt()).isEqualTo(2);
            assertServiceDiscovery(code, name, description, 2);

            serviceJson(http, "PUT", route, Map.of("description", ""));
            assertThat(hasChange(serviceJson(http, "GET", route + "/diff", null), "BASIC_INFO", "MODIFIED")).isTrue();
            assertServiceDiscovery(code, name, description, 2);
            serviceJson(http, "POST", route + "/publish", Map.of("release_note", "Cleared description"));
            assertServiceDiscovery(code, name, null, 3);
            assertThat(serviceJson(http, "GET", route + "/diff", null).path("has_changes").asBoolean()).isFalse();
        }
    }

    private static boolean hasChange(tools.jackson.databind.JsonNode diff, String objectType, String action) {
        for (tools.jackson.databind.JsonNode change : diff.path("changes")) {
            if (objectType.equals(change.path("object_type").asText())
                && action.equals(change.path("action").asText())) {
                return true;
            }
        }
        return false;
    }

    private HttpResponse<String> serviceHttp(HttpClient http, String method, String path, Map<String, ?> body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + apiKey).timeout(Duration.ofSeconds(10));
        if (body != null) request.header("Content-Type", "application/json");
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(body)));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private tools.jackson.databind.JsonNode serviceJson(HttpClient http, String method, String path, Map<String, ?> body) throws Exception {
        var response = serviceHttp(http, method, path, body);
        assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(200);
        return JsonUtils.parseJson(response.body());
    }

    private void assertServiceDiscovery(String code, String name, String description, int version) {
        try (var client = connectMcp(code)) {
            var initialized = client.initialize();
            assertThat(initialized.serverInfo().name()).isEqualTo(name);
            assertThat(initialized.serverInfo().description()).isEqualTo(description);
            assertThat(initialized.meta()).containsEntry("datagroup/publishedService", Map.of("code", code, "version", version));
            assertThat(client.listTools(null).meta()).containsEntry("datagroup/publishedService", Map.of("code", code, "version", version));
            var inspected = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", METRIC)));
            assertThat(inspected.isError()).isFalse();
            assertThat(JsonUtils.parseJson(JsonUtils.toJson(inspected.structuredContent()))
                .path("metric").path("code").asText()).isEqualTo(METRIC);
        }
    }

    @Test
    void sdkKeepsDiscoveryAlignedWithThePublishedQueryTool() {
        var id = asOwner(() -> publishService(DISCOVERY_CODE, McpToolType.SEARCH_METADATA));
        try (var client = connectMcp(DISCOVERY_CODE)) {
            assertThat(client.initialize().meta()).containsEntry(
                "datagroup/publishedService", Map.of("code", DISCOVERY_CODE, "version", 1));
            assertDiscoveryVersion(client, 1, true);
            assertRunnableExample(client);

            setQueryEnabled(id, false);
            assertDiscoveryVersion(client, 1, true);
            assertRunnableExample(client);

            asOwner(() -> publisher.publish(id, "Publish catalog without query"));
            assertDiscoveryVersion(client, 2, false);
            var inspected = inspectDiscoveredMetric(client);
            assertThat(inspected.path("metric").path("code").asText()).isEqualTo(METRIC);
            assertThat(inspected.hasNonNull("example")).as(
                "published catalog must not give a copyable example for an absent query tool: %s",
                inspected.path("example")).isFalse();
            for (String searchTool : List.of("search_semantics", "search_tables_and_terms")) {
                var searched = searchDiscoveredMetric(client, searchTool);
                assertThat(searched.path("code").asText()).isEqualTo(METRIC);
                assertThat(searched.hasNonNull("call_example")).isFalse();
            }
            assertThatThrownBy(() -> client.callTool(new McpSchema.CallToolRequest("query_metric", Map.of("metric", METRIC))))
                .isInstanceOf(McpError.class).hasMessageContaining("Unknown tool: query_metric");

            setQueryEnabled(id, true);
            assertDiscoveryVersion(client, 2, false);
            assertThat(inspectDiscoveredMetric(client).hasNonNull("example")).isFalse();
            asOwner(() -> publisher.publish(id, "Restore metric queries to catalog"));
            assertDiscoveryVersion(client, 3, true);
            assertRunnableExample(client);
        }
    }

    @Test
    void sdkKeepsCachedDefaultProvenanceAndUsesTheCurrentDayInRepeatedQueries() {
        var fixture = asOwner(this::publishCacheFixture);
        var day = ((DateControlledSystemVariables) systemVariables).date;

        try (var client = connectMcp(CACHE_CODE)) {
            assertThat(client.initialize().meta()).containsEntry(
                "datagroup/publishedService", Map.of("code", CACHE_CODE, "version", 1));
            Map<String, Object> explicit = Map.of("outcome", "PASS");
            assertDefaultResult(query(client, CACHE_METRIC, List.of("plant"), Map.of()), "PASS", 2);
            assertDefaultResult(query(client, CACHE_METRIC, List.of("plant"), explicit), null, 2);
            var hits = resultCache.stats().get("metricRealtime").hitCount();
            assertDefaultResult(query(client, CACHE_METRIC, List.of("plant"), explicit), null, 2);
            assertDefaultResult(query(client, CACHE_METRIC, List.of("plant"), Map.of()), "PASS", 2);
            assertThat(resultCache.stats().get("metricRealtime").hitCount()).isGreaterThanOrEqualTo(hits + 2);

            asOwner(() -> {
                var patch = new Metric();
                patch.setDimensionMappings(null);
                patch.setAllowedDimensions(null);
                patch.setParameters(List.of(new MetricParameter("outcome", "String", false, "FAIL", "Inspection outcome")));
                return metrics.updateMetric(fixture.metricId(), patch);
            });
            assertDefaultResult(query(client, CACHE_METRIC, List.of("plant"), Map.of()), "PASS", 2);
            asOwner(() -> publisher.publish(fixture.serviceId(), "Publish the revised outcome default"));
            assertThat(client.listTools(null).meta()).containsEntry(
                "datagroup/publishedService", Map.of("code", CACHE_CODE, "version", 2));
            assertDefaultResult(query(client, CACHE_METRIC, List.of("plant"), Map.of()), "FAIL", 1);
            assertDefaultResult(query(client, CACHE_METRIC, List.of("plant"), explicit), null, 2);
            assertDefaultResult(query(client, CACHE_METRIC, List.of("plant"), Map.of()), "FAIL", 1);

            var empty = query(client, CACHE_METRIC, List.of("plant"), Map.of("outcome", "NOT_OBSERVED"));
            assertThat(empty.isError()).isFalse();
            assertThat(select(empty).path("rows").size()).isZero();
            assertThat(select(query(client, CACHE_METRIC, List.of("plant"), Map.of("outcome", "NOT_OBSERVED"))))
                .isEqualTo(select(empty));

            Map<String, Object> window = Map.of("start_time", "2026-05-01", "end_time", "2026-06-01");
            day.set("2026-05-01");
            var current = query(client, CLOCK_METRIC, List.of(), window);
            assertThat(current.isError()).isFalse();
            assertThat(select(current).path("rows").path(0).path(0).asInt()).isEqualTo(1);
            day.set("2026-05-02");
            var next = query(client, CLOCK_METRIC, List.of(), window);
            assertThat(next.isError()).isFalse();
            assertThat(select(next).path("rows").path(0).path(0).asInt())
                .as("same explicit request now uses the next day without a data change or republish").isZero();
        } finally {
            day.set(null);
        }
    }

    private static SystemVariableResolver controlledSystemVariables() {
        return new DateControlledSystemVariables();
    }

    private static final class DateControlledSystemVariables extends SystemVariableResolver {
        private final AtomicReference<String> date = new AtomicReference<>();

        @Override
        public Map<String, Object> resolve() {
            var variables = super.resolve();
            var controlledDate = date.get();
            if (controlledDate == null) {
                return variables;
            }
            var controlled = new HashMap<>(variables);
            controlled.put("_date", controlledDate);
            return controlled;
        }
    }

    private static void assertDefaultResult(McpSchema.CallToolResult response, String expectedDefault, int count) {
        assertThat(response.isError()).isFalse();
        var result = JsonUtils.parseJson(JsonUtils.toJson(response.structuredContent()));
        if (expectedDefault == null) {
            assertThat(result.has("applied_defaults")).isFalse();
        } else {
            assertThat(result.path("applied_defaults").path("outcome").asText()).isEqualTo(expectedDefault);
        }
        var rows = select(response).path("rows");
        assertThat(rows.size()).isEqualTo(1);
        assertThat(rows.path(0).path(0).asText()).isEqualTo("NORTH");
        assertThat(rows.path(0).path(1).asInt()).isEqualTo(count);
    }

    private CacheFixture publishCacheFixture() {
        var metric = new Metric();
        metric.setName("Inspections with an outcome default");
        metric.setCode(CACHE_METRIC);
        metric.setFactSchema("factory");
        metric.setFactTableName("inspections");
        metric.setAllowedDimensions(List.of("plant"));
        metric.setTimeField("completed_on");
        metric.setDimensionMappings(List.of(
            new MetricDimension("plant", "factory", "inspections", "plant_code", "Plant"),
            new MetricDimension("outcome", "factory", "inspections", "outcome_code", "Inspection outcome")));
        metric.setMeasureExpression("COUNT(*)");
        metric.setParameters(List.of(new MetricParameter("outcome", "String", false, "PASS", "Inspection outcome")));
        var defaultId = metrics.createMetric(SUBJECT, metric).getId();

        var clockMetric = new Metric();
        clockMetric.setCode(CLOCK_METRIC);
        clockMetric.setName("Inspections on the current day");
        clockMetric.setSqlTemplate("""
            SELECT COUNT(*) AS inspection_count FROM factory.inspections
            WHERE completed_on >= CAST({{start_time}} AS DATE)
              AND completed_on < CAST({{end_time}} AS DATE)
              AND completed_on = CAST({{_date}} AS DATE)
            """);
        clockMetric.setParameters(List.of(
            new MetricParameter("start_time", "String", true, null, "Window start"),
            new MetricParameter("end_time", "String", true, null, "Exclusive end")));
        metrics.createMetric(SUBJECT, clockMetric);
        return new CacheFixture(publishService(CACHE_CODE), defaultId);
    }

    private record CacheFixture(String serviceId, String metricId) {}

    private void setQueryEnabled(String id, boolean enabled) {
        asOwner(() -> {
            tools.updatePrebuiltTool(id, McpToolType.QUERY_METRIC, null, enabled);
            return null;
        });
    }

    private void assertDiscoveryVersion(McpSyncClient client, int version, boolean queryEnabled) {
        var list = client.listTools(null);
        assertThat(list.meta()).containsEntry("datagroup/publishedService", Map.of("code", DISCOVERY_CODE, "version", version));
        assertThat(list.tools()).extracting(McpSchema.Tool::name).contains("inspect_metric", "search_semantics", "search_tables_and_terms");
        assertThat(list.tools().stream().anyMatch(tool -> tool.name().equals("query_metric"))).isEqualTo(queryEnabled);
    }

    private void assertRunnableExample(McpSyncClient client) {
        var example = inspectDiscoveredMetric(client).path("example");
        assertThat(example.path("tool").asText()).isEqualTo("query_metric");
        var called = client.callTool(new McpSchema.CallToolRequest("query_metric", JsonUtils.toMap(example.path("arguments").toString())));
        assertThat(called.isError()).isFalse();
        assertThat(select(called).path("rows").toString()).isEqualTo("[[\"NORTH\",3]]");
        for (String searchTool : List.of("search_semantics", "search_tables_and_terms")) {
            assertThat(searchDiscoveredMetric(client, searchTool).hasNonNull("call_example")).isTrue();
        }
    }

    private static tools.jackson.databind.JsonNode inspectDiscoveredMetric(McpSyncClient client) {
        var response = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", METRIC)));
        assertThat(response.isError()).isFalse();
        return JsonUtils.parseJson(JsonUtils.toJson(response.structuredContent()));
    }

    private static tools.jackson.databind.JsonNode searchDiscoveredMetric(McpSyncClient client, String searchTool) {
        var response = client.callTool(new McpSchema.CallToolRequest(searchTool, Map.of("keywords", List.of(METRIC))));
        assertThat(response.isError()).isFalse();
        return JsonUtils.parseJson(JsonUtils.toJson(response.structuredContent())).path("metrics").path(0);
    }

    private <T> T asOwner(Supplier<T> action) {
        RequestContext.setUser(actor);
        try {
            return action.get();
        } finally {
            RequestContext.clear();
        }
    }

    private McpSyncClient connectMcp() {
        return connectMcp(CODE);
    }

    private String serviceKey(String code) {
        return EncryptionUtils.decrypt(
            jdbc.queryForObject("select access_key from mcp_service where code = ?", String.class, code));
    }

    private McpSyncClient connectMcp(String code) {
        var transport = HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + port)
            .endpoint("/" + code + "/mcp").openConnectionOnStartup(false)
            .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + serviceKey(code))).build();
        return McpClient.sync(transport).initializationTimeout(Duration.ofSeconds(60))
            .requestTimeout(Duration.ofSeconds(60)).build();
    }

    private static McpSchema.CallToolResult query(McpSyncClient client, List<String> dimensions, Map<String, Object> arguments) {
        return query(client, METRIC, dimensions, arguments);
    }

    private static McpSchema.CallToolResult query(McpSyncClient client, String metric, List<String> dimensions, Map<String, Object> arguments) {
        return client.callTool(new McpSchema.CallToolRequest("query_metric",
            Map.of("metric", metric, "dimensions", dimensions, "arguments", arguments)));
    }

    private static void assertToolError(McpSchema.CallToolResult result, String... expectedFragments) {
        assertThat(result.isError()).isTrue();
        assertThat(result.content()).singleElement().isInstanceOfSatisfying(McpSchema.TextContent.class,
            text -> assertThat(text.text()).contains(expectedFragments));
    }

    private static tools.jackson.databind.JsonNode select(McpSchema.CallToolResult result) {
        return JsonUtils.parseJson(JsonUtils.toJson(result.structuredContent())).path("execution").path("results").path(0);
    }

    private void prepareReadOnlySource() throws Exception {
        try (var connection = DriverManager.getConnection(DATA_URL + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
             var sql = connection.createStatement()) {
            sql.execute("create schema factory");
            sql.execute("create table factory.inspections (id integer primary key, plant_code varchar(12) not null, completed_on date not null, outcome_code varchar(12) not null, review_stage varchar(12) not null)");
            sql.execute("insert into factory.inspections values (1, 'NORTH', DATE '2026-05-01', 'PASS', 'FINAL'), (2, 'NORTH', DATE '2026-05-07', 'FAIL', 'FINAL'), (3, 'NORTH', DATE '2026-06-01', 'PASS', 'PILOT')");
            sql.execute("create user fixture_reader password ''");
            sql.execute("grant select on factory.inspections to fixture_reader");
        }
    }

    private void prepareMetadata(String owner) {
        jdbc.update("""
            insert into data_source (id, name, jdbc_url, type, user_name, default_schema, created_by, created_at, updated_at)
            values (?, 'Synthetic inspections', ?, 'UNKNOWN', ?, 'factory', ?, current_timestamp, current_timestamp)
            """, SOURCE, EXISTING_DATA_URL, READER, owner);
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values (?, ?, 'Quality fixture', ?, current_timestamp, current_timestamp)
            """, SUBJECT, SOURCE, owner);
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values ('metric-input-inspections', ?, 'factory', 'inspections', current_timestamp, current_timestamp)
            """, SOURCE);
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values ('metric-input-link', ?, 'metric-input-inspections', current_timestamp, current_timestamp)
            """, SUBJECT);
        jdbc.update("""
            insert into column_info (id, table_id, name, column_type, created_at, updated_at)
            values ('metric-input-plant-col', 'metric-input-inspections', 'plant_code', 'VARCHAR', current_timestamp, current_timestamp),
                   ('metric-input-time-col', 'metric-input-inspections', 'completed_on', 'DATE', current_timestamp, current_timestamp),
                   ('metric-input-outcome-col', 'metric-input-inspections', 'outcome_code', 'VARCHAR', current_timestamp, current_timestamp),
                   ('metric-input-review-col', 'metric-input-inspections', 'review_stage', 'VARCHAR', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into user_data_grant (id, user_id, grant_key, grant_value, data_source_id, created_at, updated_at)
            values ('metric-input-north-plant', ?, 'plant', 'NORTH', ?, current_timestamp, current_timestamp)
            """, owner, SOURCE);
    }

    private void publishFixture(User actor) {
        RequestContext.setUser(actor);
        try {
            var metric = new Metric();
            metric.setName("Inspections");
            metric.setDescription("Number of completed quality inspections");
            metric.setCode(METRIC);
            metric.setFactSchema("factory");
            metric.setFactTableName("inspections");
            metric.setMeasureExpression("COUNT(*)");
            metric.setTimeField("completed_on");
            metric.setGrain("day");
            metric.setAllowedDimensions(List.of("plant"));
            var plant = new MetricDimension();
            plant.setName("plant");
            plant.setTableName("inspections");
            plant.setColumn("plant_code");
            var outcome = new MetricDimension("outcome", "factory", "inspections", "outcome_code", "Inspection outcome");
            metric.setDimensionMappings(List.of(plant, outcome));
            metrics.createMetric(SUBJECT, metric);
            metric.setCode(END_ONLY_METRIC);
            metric.setName("Completions before the requested day");
            metric.setParameters(List.of(new MetricParameter("end_time", "DateTime", true, "2026-05-07", "Exclusive cutoff")));
            metrics.createMetric(SUBJECT, metric);

            metric.setCode(END_GROUP_METRIC);
            metric.setName("Completions grouped by end date");
            metric.setParameters(List.of());
            metric.setAllowedDimensions(List.of("plant", "end_time"));
            metric.setDimensionMappings(List.of(plant,
                new MetricDimension("end_time", "factory", "inspections", "completed_on", "End date group")));
            metrics.createMetric(SUBJECT, metric);

            metric.setDimensionMappings(List.of(plant, outcome));
            metric.setCode(GROUP_METRIC);
            metric.setName("Inspections with a retired grouping");
            metric.setAllowedDimensions(List.of("retired_group", "plant"));
            metrics.createMetric(SUBJECT, metric);
            metric.setCode(LABEL_METRIC);
            metric.setName("Inspections with legacy grouping labels");
            metric.setAllowedDimensions(List.of("metric_value", "METRIC_VALUE", "plant", "bucket_start"));
            metric.setDimensionMappings(List.of(plant,
                new MetricDimension("metric_value", "factory", "inspections", "outcome_code", "Outcome category"),
                new MetricDimension("METRIC_VALUE", "factory", "inspections", "outcome_code", "Alternative outcome name"),
                new MetricDimension("bucket_start", "factory", "inspections", "completed_on", "Completion date")));
            metrics.createMetric(SUBJECT, metric);
            metric.setCode(CASE_METRIC);
            metric.setName("Inspections by outcome or review stage");
            metric.setAllowedDimensions(List.of("state", "State"));
            metric.setDimensionMappings(List.of(plant,
                new MetricDimension("state", "factory", "inspections", "outcome_code", "Inspection outcome"),
                new MetricDimension("State", "factory", "inspections", "review_stage", "Review stage")));
            metrics.createMetric(SUBJECT, metric);
            metric.setCode(DEFAULT_METRIC);
            metric.setName("Inspections with a published outcome default");
            metric.setAllowedDimensions(List.of("plant"));
            metric.setDimensionMappings(List.of(plant, outcome,
                new MetricDimension("stage", "factory", "inspections", "review_stage", "Review stage")));
            metric.setParameters(List.of(
                new MetricParameter("outcome", "String", false, "PASS", "Inspection outcome"),
                new MetricParameter("unused", "String", false, "NOT_APPLIED", "Unused parameter")));
            metrics.createMetric(SUBJECT, metric);
            metric.setCode(REQUIRED_WINDOW_METRIC);
            metric.setName("Inspections within an explicitly requested window");
            metric.setParameters(List.of(
                new MetricParameter("start_time", "DateTime", true, "2026-05-07", "Window start"),
                new MetricParameter("end_time", "DateTime", true, "2026-06-01", "Exclusive window end")));
            metrics.createMetric(SUBJECT, metric);

            metric.setCode(COATING_WINDOW_METRIC);
            metric.setName("Reviewed units");
            metric.setAliases(List.of("coating lot"));
            metric.setParameters(List.of(
                new MetricParameter("start_time", "DateTime", true, "2026-05-07", "Window start"),
                new MetricParameter("end_time", "DateTime", true, null, "Exclusive window end")));
            metrics.createMetric(SUBJECT, metric);

            metric.setCode(PACKING_WINDOW_METRIC);
            metric.setAliases(List.of("packing lot"));
            metric.setParameters(List.of(
                new MetricParameter("start_time", "DateTime", true, "2026-05-01", "Window start"),
                new MetricParameter("end_time", "DateTime", true, "2026-06-01", "Exclusive window end")));
            metrics.createMetric(SUBJECT, metric);

            publishService(CODE);
        } finally {
            RequestContext.clear();
        }
    }

    private String publishExactSearchFixture() {
        var metric = new Metric();
        metric.setFactSchema("factory");
        metric.setFactTableName("inspections");
        metric.setMeasureExpression("COUNT(*)");
        metric.setAllowedDimensions(List.of("plant"));
        metric.setDimensionMappings(List.of(
            new MetricDimension("plant", "factory", "inspections", "plant_code", "Plant"),
            new MetricDimension("outcome", "factory", "inspections", "outcome_code", "Inspection outcome")));
        for (int i = 1; i <= 20; i++) {
            metric.setCode("rank_a_partial_%02d".formatted(i));
            metric.setName("Packing throughput variant " + i);
            metrics.createMetric(SUBJECT, metric);
        }

        metric.setCode(EXACT_ALIAS_METRIC);
        metric.setName("Approved loads");
        metric.setAliases(List.of("approved packing total"));
        metric.setParameters(List.of(new MetricParameter("outcome", "String", false, "PASS", "Inspection outcome")));
        metrics.createMetric(SUBJECT, metric);
        metric.setCode(EXACT_CODE_METRIC);
        metric.setName("Finished loads");
        metric.setAliases(List.of());
        metric.setParameters(List.of());
        metrics.createMetric(SUBJECT, metric);
        return publishService(EXACT_SEARCH_CODE);
    }

    private String publishService(String code, McpToolType... additionalTools) {
        var service = new McpService();
        service.setCode(code);
        service.setName("Published inspection metrics");
        service.setCreatedBy(actor.getId());
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId(SUBJECT);
        String id = services.createMcpService(service, List.of(scope));
        for (McpToolType tool : additionalTools) {
            tools.updatePrebuiltTool(id, tool, null, true);
        }
        assertThat(publisher.publish(id, "Synthetic first release").getVersionNumber()).isEqualTo(1);
        return id;
    }
}
