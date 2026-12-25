package com.dati.mcp;

import com.dati.auth.domain.model.UserRole;
import com.dati.auth.authentication.User;
import com.dati.semantic.domain.service.AssistantGovernedQuery;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.base.EncryptionUtils;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.service.McpServicePublishService;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.mcp.domain.service.McpToolTestService;
import com.dati.mcp.server.pojo.MetricInspection;
import com.dati.mcp.server.pojo.ToolTestRequest;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.ValidationCase;
import com.dati.semantic.domain.service.MetricService;
import com.dati.semantic.domain.service.SubjectPublishGate;
import com.dati.semantic.domain.service.ValidationCaseService;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpRequest;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1",
    "spring.datasource.url=jdbc:h2:mem:join-meta;MODE=MySQL;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("test")
class PublishedMultiHopMetricTest {
    private static final String DATA = "jdbc:h2:mem:join-business";
    private static final String CODE = "sales-joins";
    private static final String SUBJECT = "sales-subject";

    @Value("${local.server.port}") private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private AssistantGovernedQuery assistant;
    @Autowired private McpServiceService services;
    @Autowired private McpServicePublishService publisher;
    @Autowired private MetricService metrics;
    @Autowired private ValidationCaseService validations;
    @Autowired private McpToolTestService preview;
    @Autowired private SubjectPublishGate gate;

    @Test
    void discoversAndExecutesTheFrozenThreeStepPathAfterTheDraftChanges() throws Exception {
        var owner = new User();
        owner.setName("join-owner");
        owner.setRole(UserRole.ADMIN);
        owner.setDisplayName("Sales owner");
        owner.setId(users.save(UserMapper.toUserPO(owner, "unused")).getId());
        prepareSource(owner.getId());
        RequestContext.setUser(owner);
        try {
            var metric = new Metric();
            metric.setName("Sales amount");
            metric.setDescription("Sales amount by category");
            metric.setCode("sales_amount");
            metric.setConceptId("c-sales");
            metric.setFactSchema("dw");
            metric.setFactTableName("sales");
            metric.setMeasureExpression("SUM(f.amount)");
            metric.setAllowedDimensions(List.of("category"));
            metric.setDimensionMappings(List.of(new MetricDimension("category", "dw", "category", "label", null)));
            String metricId = metrics.createMetric(SUBJECT, metric).getId();
            var plan = metrics.getMetricJoinPlan(metricId);
            assertThat(plan.joinPaths()).singleElement().satisfies(path ->
                assertThat(path.steps()).extracting(MetricInspection.JoinStep::tableRelationId)
                    .containsExactly("r1", "r2", "r3"));

            metric.setCode("restricted_sales");
            metric.setName("Restricted revenue");
            metric.setPermissionDimension("category");
            var restricted = metrics.createMetric(SUBJECT, metric);
            var reader = new User();
            reader.setName("join-reader");
            reader.setRole(UserRole.USER);
            reader.setId(users.save(UserMapper.toUserPO(reader, "unused")).getId());
            jdbc.update("""
                insert into resource_acl (id, resource_id, principal_id, principal_type, resource_type, permission, created_at, updated_at)
                values ('join-reader-acl', ?, ?, 'USER', 'SUBJECT', 'VIEW', current_timestamp, current_timestamp)
                """, SUBJECT, reader.getId());
            jdbc.update("""
                insert into user_data_grant (id, user_id, grant_key, grant_value, data_source_id, created_at, updated_at)
                values ('bikes', ?, 'category', 'Bikes', 'sales-ds', current_timestamp, current_timestamp)
                """, reader.getId());
            var validation = new ValidationCase();
            validation.setName("Bikes sales");
            validation.setMetricId(metricId);
            validation.setQuestion("How much was sold in Bikes?");
            validation.setArguments(Map.of("category", "Bikes"));
            validation.setAssertionType("METRIC_VALUE");
            validation.setExpectedValue("100");
            String caseId = validations.createCase(SUBJECT, validation).getId();
            var checked = validations.runCase(caseId);
            assertThat(checked.getLastStatus()).as(checked.getLastMessage()).isEqualTo("PASS");

            var service = new McpService();
            service.setName("Sales joins");
            service.setCode(CODE);
            service.setCreatedBy(owner.getId());
            var scope = new McpServiceDataScope();
            scope.setScopeType(McpDataScopeType.SUBJECT);
            scope.setReferenceId(SUBJECT);
            var id = services.createMcpService(service, List.of(scope));
            var inspected = preview.test(id, "INSPECT_METRIC", new ToolTestRequest(Map.of("metric", metricId)));
            assertThat(((MetricInspection) inspected.data()).joinPaths()).isEqualTo(plan.joinPaths());
            var active = publisher.publish(id, "Sales by category");
            assertThat(active.getContent().getRelations()).allMatch(r -> r.dimensionKeyUnique());
            assertThat(gate.inspectFrozenPermissionBindings(active.getContent())).isEmpty();
            jdbc.update("delete from column_info where id = 'dimproduct-sub_id'");
            assertThat(gate.inspectFrozenPermissionBindings(active.getContent()))
                .extracting(SubjectPublishGate.Issue::resourceId).containsExactly(restricted.getId());
            column("dimproduct", "sub_id");
            assertThat(gate.inspectFrozenPermissionBindings(active.getContent())).isEmpty();

            var args = Map.<String, Object>of("metric", restricted.getId(), "dimensions", List.of("category"));
            var ownerContext = RequestContext.snapshot();
            RequestContext.setUser(reader);
            try {
                assertBikesOnly(id, args);
                jdbc.update("""
                    insert into row_policy (id, data_source_id, schema_name, table_name, predicate, enabled, created_at, updated_at)
                    values ('exclude-product', 'sales-ds', 'dw', 'dimproduct', 'id <> 1', true, current_timestamp, current_timestamp)
                    """);
                assertThat(assistant.query(id, args)).singleElement().satisfies(result -> assertThat(result.rows()).isEmpty());
                jdbc.update("delete from row_policy where id = 'exclude-product'");
                assertBikesOnly(id, args);
            } finally {
                RequestContext.restore(ownerContext);
            }

            jdbc.update("delete from semantic_concept_relation where id = 'e-r2'");
            assertThat(metrics.getMetricJoinPlan(metricId).joinPaths()).isEmpty();
            assertThat(gate.inspectDraft(SUBJECT).blockers()).extracting(SubjectPublishGate.Issue::code)
                .contains("VALIDATION_STALE");
            try (var client = client(id)) {
                client.initialize();
                assertThat(client.listTools(null).tools()).extracting(McpSchema.Tool::name)
                    .contains("search_semantics", "inspect_metric", "query_metric");
                var catalog = call(client, "search_semantics", Map.of("keywords", List.of("sales_amount")));
                String discovered = catalog.path("metrics").path(0).path("metric_id").asText();
                assertThat(discovered).isEqualTo(metricId);
                var inspection = call(client, "inspect_metric", Map.of("metric", discovered));
                var steps = inspection.path("join_paths").path(0).path("steps");
                assertThat(steps.size()).isEqualTo(3);
                for (int i = 0; i < 3; i++) {
                    assertThat(steps.path(i).path("table_relation_id").asText()).isEqualTo("r" + (i + 1));
                    assertThat(steps.path(i).path("dimension_table").asText())
                        .isEqualTo(List.of("dimproduct", "subcategory", "category").get(i));
                }
                var result = call(client, "query_metric", Map.of("metric", discovered, "dimensions", List.of("category")));
                var rows = result.path("execution").path("results").path(0).path("rows");
                assertThat(rows.size()).isEqualTo(3);
                var totals = new HashMap<String, Integer>();
                for (var row : rows) totals.put(row.path(0).isNull() ? "unclassified" : row.path(0).asText(), row.path(1).asInt());
                assertThat(totals).containsExactlyInAnyOrderEntriesOf(Map.of("Bikes", 100, "Accessories", 50, "unclassified", 25));
                assertThat(totals.values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(175);
                var denied = client.callTool(new McpSchema.CallToolRequest("query_metric", args));
                assertThat(denied.isError()).isTrue();
                assertThat(denied.meta()).containsEntry("datagroup/errorCode", "USER_IDENTITY_REQUIRED");
                var restored = publisher.rollback(id, active.getVersionNumber(), active.getId(), "Restore sales graph");
                assertThat(restored.getVersionNumber()).isEqualTo(2);
                assertThat(restored.getContent().getRelations()).isEqualTo(active.getContent().getRelations());
                var afterRestore = call(client, "inspect_metric", Map.of("metric", discovered));
                assertThat(afterRestore.path("join_paths")).isEqualTo(inspection.path("join_paths"));
            }
        } finally {
            RequestContext.clear();
        }
    }

    private void assertBikesOnly(String id, Map<String, Object> args) {
        assertThat(assistant.query(id, args)).singleElement().satisfies(result ->
            assertThat(result.rows()).containsExactly(List.of("Bikes", 100L)));
    }

    private McpSyncClient client(String serviceId) {
        var key = EncryptionUtils.decrypt(jdbc.queryForObject(
            "select access_key from mcp_service where id = ?", String.class, serviceId));
        var transport = HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + port)
            .endpoint("/" + CODE + "/mcp").openConnectionOnStartup(false)
            .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + key)).build();
        return McpClient.sync(transport).requestTimeout(Duration.ofSeconds(10)).build();
    }

    private static JsonNode call(McpSyncClient client, String name, Map<String, Object> args) {
        var result = client.callTool(new McpSchema.CallToolRequest(name, args));
        assertThat(result.isError()).as(name).isFalse();
        return JsonUtils.parseJson(JsonUtils.toJson(result.structuredContent()));
    }

    private void prepareSource(String owner) throws Exception {
        try (var connection = DriverManager.getConnection(DATA + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
             var sql = connection.createStatement()) {
            sql.execute("create schema dw");
            sql.execute("create table dw.sales (id int primary key, product_id int, amount int)");
            sql.execute("insert into dw.sales values (1,1,60),(2,1,40),(3,2,50),(4,3,25)");
            sql.execute("create table dw.dimproduct (id int primary key, sub_id int)");
            sql.execute("insert into dw.dimproduct values (1,11),(2,12),(3,null)");
            sql.execute("create table dw.subcategory (id int primary key, category_id int)");
            sql.execute("insert into dw.subcategory values (11,21),(12,22)");
            sql.execute("create table dw.category (id int primary key, label varchar)");
            sql.execute("insert into dw.category values (21,'Bikes'),(22,'Accessories')");
        }
        jdbc.update("""
            insert into data_source (id, name, jdbc_url, type, user_name, default_schema, created_by, created_at, updated_at)
            values ('sales-ds', 'Sales', ?, 'UNKNOWN', 'sa', 'dw', ?, current_timestamp, current_timestamp)
            """, DATA, owner);
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values (?, 'sales-ds', 'Sales', ?, current_timestamp, current_timestamp)
            """, SUBJECT, owner);
        for (String table : List.of("sales", "dimproduct", "subcategory", "category")) {
            jdbc.update("""
                insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
                values (?, 'sales-ds', 'dw', ?, current_timestamp, current_timestamp)
                """, table, table);
            jdbc.update("""
                insert into subject_table (id, subject_id, table_id, created_at, updated_at)
                values (?, ?, ?, current_timestamp, current_timestamp)
                """, "st-" + table, SUBJECT, table);
            jdbc.update("""
                insert into semantic_concept (id, subject_id, code, name, definition, synonyms, subject_table_id, primary_key_column)
                values (?, ?, ?, ?, ?, '[]' format json, ?, 'id')
                """, "c-" + table, SUBJECT, table, table, table, "st-" + table);
            column(table, "id");
        }
        column("category", "label");
        column("sales", "amount");
        relation("r1", "sales", "dimproduct", "product_id");
        relation("r2", "dimproduct", "subcategory", "sub_id");
        relation("r3", "subcategory", "category", "category_id");
    }

    private void column(String table, String column) {
        jdbc.update("""
            insert into column_info (id, table_id, name, column_type, is_primary_key, created_at, updated_at)
            values (?, ?, ?, ?, ?, current_timestamp, current_timestamp)
            """, table + "-" + column, table, column, column.equals("label") ? "VARCHAR" : "INTEGER", column.equals("id"));
    }

    private void relation(String id, String from, String to, String key) {
        column(from, key);
        jdbc.update("""
            insert into table_relation (id, subject_id, fact_table_id, dimension_table_id, fact_column,
                dimension_column, cardinality, revision, created_at, updated_at)
            values (?, ?, ?, ?, ?, 'id', 'MANY_TO_ONE', 1, current_timestamp, current_timestamp)
            """, id, SUBJECT, from, to, key);
        jdbc.update("""
            insert into semantic_concept_relation (id, subject_id, from_concept_id, to_concept_id, name,
                cardinality, definition, table_relation_id)
            values (?, ?, ?, ?, ?, 'MANY_TO_ONE', ?, ?)
            """, "e-" + id, SUBJECT, "c-" + from, "c-" + to, id, id, id);
    }
}
