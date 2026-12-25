package com.dati.mcp;

import com.dati.auth.domain.model.UserRole;
import com.dati.auth.authentication.User;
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
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.service.MetricService;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.net.http.HttpRequest;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1", "spring.datasource.url=jdbc:h2:mem:mcp-real-agent-meta;MODE=MySQL;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("test")
class PublishedMcpAgentWorkflowTest {
    private static final String CODE = "agent-quality-fixture";
    private static final String METRIC = "inspection_count";
    private static final String SUBJECT = "agent-quality-subject";
    private static final String SOURCE = "agent-quality-source";
    private static final String DATA_URL = "jdbc:h2:mem:mcp-real-agent-data";
    private static final String READER = "fixture_reader";

    @Value("${local.server.port}") private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private McpServiceService services;
    @Autowired private McpServicePublishService publisher;
    @Autowired private MetricService metrics;

    /**
     * The service key identifies no user, so a metric restricted per user by its permission dimension is refused
     * with an explicit tool error; the owner's own grants are never borrowed for the key.
     */
    @Test
    void sdkDiscoversPublishedSemanticsAndIsRefusedAPerUserMetricWithTheServiceKey() throws Exception {
        var actor = new User();
        actor.setName("agent-quality-owner");
        actor.setRole(UserRole.ADMIN);
        actor.setDisplayName("Local quality fixture");
        actor.setId(users.save(UserMapper.toUserPO(actor, "unused")).getId());
        prepareMetadata(actor.getId());
        prepareReadOnlySource();

        var expectedMeta = Map.of("code", CODE, "version", 1);
        publishFixture(actor);
        String serviceKey = EncryptionUtils.decrypt(
            jdbc.queryForObject("select access_key from mcp_service where code = ?", String.class, CODE));
        var transport = HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + port)
            .endpoint("/" + CODE + "/mcp")
            .openConnectionOnStartup(false)
            .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + serviceKey))
            .connectTimeout(Duration.ofSeconds(5))
            .build();
        try (var client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(10)).build()) {
            var init = client.initialize();
            assertThat(init.serverInfo().name()).isEqualTo("Published inspection metrics");
            assertThat(init.meta()).containsEntry("datagroup/publishedService", expectedMeta);
            // The SDK's single-page method retains protocol result metadata.
            var tools = client.listTools(null);
            assertThat(tools.meta()).containsEntry("datagroup/publishedService", expectedMeta);
            assertThat(tools.tools()).extracting(McpSchema.Tool::name)
                .contains("search_semantics", "inspect_metric", "query_metric")
                .doesNotContain("execute_sql");

            var catalog = client.callTool(new McpSchema.CallToolRequest("search_semantics", Map.of("keywords", List.of())));
            assertThat(catalog.isError()).isFalse();
            assertThat(catalog.meta()).containsEntry("datagroup/publishedService", expectedMeta);
            assertThat(JsonUtils.toJson(catalog.structuredContent())).contains(METRIC).doesNotContain("match_reasons");
            var question = new McpSchema.CallToolRequest("search_semantics", Map.of("keywords", List.of("Count inspections by plant")));
            for (int i = 0; i < 2; i++) {
                var matches = client.callTool(question);
                assertThat(matches.meta()).containsEntry("datagroup/publishedService", expectedMeta);
                assertThat(JsonUtils.toJson(matches.structuredContent())).contains(METRIC, "match_reasons", "NAME_PHRASE");
            }

            var inspected = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", METRIC)));
            assertThat(inspected.isError()).isFalse();
            assertThat(inspected.meta()).containsEntry("datagroup/publishedService", expectedMeta);
            var detail = JsonUtils.parseJson(JsonUtils.toJson(inspected.structuredContent())).path("metric");
            assertThat(detail.path("code").asText()).isEqualTo(METRIC);
            assertThat(detail.path("permission_dimension").asText()).isEqualTo("plant");

            var queried = client.callTool(new McpSchema.CallToolRequest("query_metric", Map.of("metric", METRIC)));
            assertThat(queried.isError()).isTrue();
            assertThat(queried.meta()).containsEntry("datagroup/publishedService", expectedMeta);
            assertThat(queried.meta()).containsEntry("datagroup/errorCode", "USER_IDENTITY_REQUIRED");
            assertThat(queried.structuredContent()).isNull();
            assertThat(queried.content()).singleElement().isInstanceOfSatisfying(McpSchema.TextContent.class,
                text -> assertThat(text.text()).contains(METRIC, "plant", "service key"));

            var missing = client.callTool(new McpSchema.CallToolRequest("query_metric", Map.of("metric", "inspection_coun")));
            assertThat(missing.isError()).isTrue();
            assertThat(missing.content()).singleElement().isInstanceOfSatisfying(McpSchema.TextContent.class,
                text -> assertThat(text.text()).contains("Metric not found", "search_semantics", METRIC));
        }
    }

    private void prepareReadOnlySource() throws Exception {
        try (var connection = DriverManager.getConnection(DATA_URL + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
             var sql = connection.createStatement()) {
            sql.execute("create schema factory");
            sql.execute("create table factory.inspections (id integer primary key, plant_code varchar(12) not null)");
            sql.execute("insert into factory.inspections values (1, 'NORTH'), (2, 'NORTH'), (3, 'NORTH'), (4, 'SOUTH')");
            sql.execute("create user fixture_reader password ''");
            sql.execute("grant select on factory.inspections to fixture_reader");
        }
    }

    private void prepareMetadata(String owner) {
        jdbc.update("""
            insert into data_source (id, name, jdbc_url, type, user_name, default_schema, created_by, created_at, updated_at)
            values (?, 'Synthetic inspections', ?, 'UNKNOWN', ?, 'factory', ?, current_timestamp, current_timestamp)
            """, SOURCE, DATA_URL, READER, owner);
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values (?, ?, 'Quality fixture', ?, current_timestamp, current_timestamp)
            """, SUBJECT, SOURCE, owner);
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values ('agent-inspections', ?, 'factory', 'inspections', current_timestamp, current_timestamp)
            """, SOURCE);
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values ('agent-quality-link', ?, 'agent-inspections', current_timestamp, current_timestamp)
            """, SUBJECT);
        jdbc.update("""
            insert into column_info (id, table_id, name, column_type, created_at, updated_at)
            values ('agent-plant-col', 'agent-inspections', 'plant_code', 'VARCHAR', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into user_data_grant (id, user_id, grant_key, grant_value, data_source_id, created_at, updated_at)
            values ('agent-north-plant', ?, 'plant', 'NORTH', ?, current_timestamp, current_timestamp)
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
            metric.setPermissionDimension("plant");
            metric.setAllowedDimensions(List.of("plant"));
            var plant = new MetricDimension();
            plant.setName("plant");
            plant.setTableName("inspections");
            plant.setColumn("plant_code");
            metric.setDimensionMappings(List.of(plant));
            metrics.createMetric(SUBJECT, metric);

            var service = new McpService();
            service.setCode(CODE);
            service.setName("Published inspection metrics");
            service.setCreatedBy(actor.getId());
            var scope = new McpServiceDataScope();
            scope.setScopeType(McpDataScopeType.SUBJECT);
            scope.setReferenceId(SUBJECT);
            String id = services.createMcpService(service, List.of(scope));
            assertThat(publisher.publish(id, "Synthetic first release").getVersionNumber()).isEqualTo(1);
        } finally {
            RequestContext.clear();
        }
    }
}
