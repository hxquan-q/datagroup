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
import com.dati.mcp.domain.service.ToolResultCache;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.service.MetricService;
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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1",
    "spring.datasource.url=jdbc:h2:mem:mcp-restore-cache-meta;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "dati.cache.metric-realtime.ttl=PT10M"
})
@ActiveProfiles("test")
class McpRestoredSnapshotCacheWorkflowTest {
    private static final String CODE = "restore-quality-fixture";
    private static final String METRIC = "quality_total";
    private static final String SUBJECT = "restore-cache-subject";
    private static final String SOURCE = "restore-cache-source";
    private static final String DATA_URL = "jdbc:h2:mem:mcp-restore-cache-data";
    private static final String CACHE_TIER = "metricRealtime";

    @Value("${local.server.port}") private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private ApiKeyService keys;
    @Autowired private McpServiceService services;
    @Autowired private McpServicePublishService publisher;
    @Autowired private McpToolService tools;
    @Autowired private MetricService metrics;
    @Autowired private ToolResultCache cache;

    @Test
    void exactRestoreUsesTheChosenToolSetAndFreshMetricResultsAfterWarmingTheOldRelease() throws Exception {
        var actor = new User();
        actor.setName("cache-recovery-owner");
        actor.setRole(UserRole.ADMIN);
        actor.setDisplayName("Local recovery fixture");
        actor.setId(users.save(UserMapper.toUserPO(actor, "unused")).getId());
        String auth = "Bearer " + keys.create(actor.getId(), "loopback restore test", null).plaintext();
        prepareSources(actor.getId());

        var trail = publishVersions(actor);
        jdbc.update("update mcp_service_snapshot set version_number = 1 where id = ?", trail.target());
        assertThat(jdbc.queryForList(
            "select id from mcp_service_snapshot where service_id = ? and version_number = 1",
            String.class, trail.service())).containsExactlyInAnyOrder(trail.first(), trail.target());
        String serviceAuth = "Bearer " + EncryptionUtils.decrypt(jdbc.queryForObject(
            "select access_key from mcp_service where id = ?", String.class, trail.service()));

        try (var existing = client(serviceAuth)) {
            assertThat(existing.initialize().meta()).containsEntry(
                "datagroup/publishedService", Map.of("code", CODE, "version", 3));
            assertThat(existing.listTools(null).tools()).extracting(McpSchema.Tool::name)
                .contains("inspect_metric", "query_metric").doesNotContain("search_semantics", "execute_sql");
            assertThat(metricName(existing)).isEqualTo("Current count");
            long oldHits = cache.stats().get(CACHE_TIER).hitCount();
            assertThat(query(existing)).isEqualTo(3);
            assertThat(query(existing)).isEqualTo(3);
            assertThat(cache.stats().get(CACHE_TIER).hitCount()).isGreaterThan(oldHits);

            String restored = restore(auth, trail);
            assertThat(jdbc.queryForObject("select active_version_id from mcp_service where id = ?",
                String.class, trail.service())).isEqualTo(restored);

            // The same established client and identical query must not use the cached v3 result.
            long oldMisses = cache.stats().get(CACHE_TIER).missCount();
            assertThat(query(existing)).isEqualTo(60);
            assertThat(cache.stats().get(CACHE_TIER).missCount()).isGreaterThan(oldMisses);
            assertThat(metricName(existing)).isEqualTo("Chosen weight");
            var discovered = existing.listTools(null);
            assertThat(discovered.meta()).containsEntry(
                "datagroup/publishedService", Map.of("code", CODE, "version", 4));
            assertThat(discovered.tools()).extracting(McpSchema.Tool::name)
                .contains("inspect_metric", "query_metric", "search_semantics").doesNotContain("execute_sql");
            long freshHits = cache.stats().get(CACHE_TIER).hitCount();
            assertThat(query(existing)).isEqualTo(60);
            assertThat(cache.stats().get(CACHE_TIER).hitCount()).isGreaterThan(freshHits);
        }
        try (var next = client(serviceAuth)) {
            assertThat(next.initialize().meta()).containsEntry(
                "datagroup/publishedService", Map.of("code", CODE, "version", 4));
            assertThat(query(next)).isEqualTo(60);
        }
    }

    private String restore(String auth, Trail trail) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(origin() + "/v1/mcp-services/" + trail.service() + "/rollback"))
            .header("Authorization", auth).header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(8))
            .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(Map.of(
                "target_version_number", 1, "target_snapshot_id", trail.target())))).build();
        try (var http = HttpClient.newHttpClient()) {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            return JsonUtils.parseJson(response.body()).path("id").asText();
        }
    }

    private String origin() {
        return "http://127.0.0.1:" + port;
    }

    private McpSyncClient client(String auth) {
        var transport = HttpClientStreamableHttpTransport.builder(origin())
            .endpoint("/" + CODE + "/mcp").openConnectionOnStartup(false)
            .requestBuilder(HttpRequest.newBuilder().header("Authorization", auth)).build();
        return McpClient.sync(transport).requestTimeout(Duration.ofSeconds(8)).build();
    }

    private String metricName(McpSyncClient client) {
        var result = client.callTool(new McpSchema.CallToolRequest("inspect_metric", Map.of("metric", METRIC)));
        assertThat(result.isError()).isFalse();
        return JsonUtils.parseJson(JsonUtils.toJson(result.structuredContent())).path("metric").path("name").asText();
    }

    private int query(McpSyncClient client) {
        var result = client.callTool(new McpSchema.CallToolRequest("query_metric", Map.of("metric", METRIC)));
        assertThat(result.isError()).isFalse();
        var select = JsonUtils.parseJson(JsonUtils.toJson(result.structuredContent())).path("execution").path("results").path(0);
        assertThat(select.path("success").asBoolean()).isTrue();
        return select.path("rows").path(0).path(0).asInt();
    }

    private record Trail(String service, String first, String target) {}

    private Trail publishVersions(User actor) {
        RequestContext.setUser(actor);
        try {
            var metric = metric("Initial count", "COUNT(*)");
            metric.setCode(METRIC);
            metric.setFactSchema("factory");
            metric.setFactTableName("inspections");
            var draft = metrics.createMetric(SUBJECT, metric);
            var service = new McpService();
            service.setCode(CODE);
            service.setName("Published quality metrics");
            service.setCreatedBy(actor.getId());
            var scope = new McpServiceDataScope();
            scope.setScopeType(McpDataScopeType.SUBJECT);
            scope.setReferenceId(SUBJECT);
            String id = services.createMcpService(service, List.of(scope));
            String first = publisher.publish(id, "Original count").getId();
            metrics.updateMetric(draft.getId(), metric("Chosen weight", "SUM(f.weight)"));
            String target = publisher.publish(id, "Selected weight and semantic search").getId();
            metrics.updateMetric(draft.getId(), metric("Current count", "COUNT(*)"));
            tools.updatePrebuiltTool(id, McpToolType.SEARCH_SEMANTICS, null, false);
            assertThat(publisher.publish(id, "Current count without search").getVersionNumber()).isEqualTo(3);
            return new Trail(id, first, target);
        } finally {
            RequestContext.clear();
        }
    }

    private static Metric metric(String name, String expression) {
        var draft = new Metric();
        draft.setName(name);
        draft.setDescription("Synthetic quality metric");
        draft.setMeasureExpression(expression);
        return draft;
    }

    private void prepareSources(String owner) throws Exception {
        try (var connection = DriverManager.getConnection(DATA_URL + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
             var sql = connection.createStatement()) {
            sql.execute("create schema factory");
            sql.execute("create table factory.inspections (id integer primary key, weight integer not null)");
            sql.execute("insert into factory.inspections values (1, 10), (2, 20), (3, 30)");
            sql.execute("create user fixture_reader password ''");
            sql.execute("grant select on factory.inspections to fixture_reader");
        }
        jdbc.update("""
            insert into data_source (id, name, jdbc_url, type, user_name, default_schema, created_by, created_at, updated_at)
            values (?, 'Synthetic recovery source', ?, 'UNKNOWN', 'fixture_reader', 'factory', ?, current_timestamp, current_timestamp)
            """, SOURCE, DATA_URL, owner);
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values (?, ?, 'Synthetic recovery subject', ?, current_timestamp, current_timestamp)
            """, SUBJECT, SOURCE, owner);
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values ('restore-cache-table', ?, 'factory', 'inspections', current_timestamp, current_timestamp)
            """, SOURCE);
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values ('restore-cache-link', ?, 'restore-cache-table', current_timestamp, current_timestamp)
            """, SUBJECT);
    }
}
