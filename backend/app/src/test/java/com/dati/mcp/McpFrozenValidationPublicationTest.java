package com.dati.mcp;

import com.dati.auth.domain.model.UserRole;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.base.EncryptionUtils;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.mcp.domain.service.McpToolService;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.ValidationCase;
import com.dati.semantic.domain.service.MetricService;
import com.dati.semantic.domain.service.ValidationCaseService;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.http.HttpRequest;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1",
    "spring.datasource.url=jdbc:h2:mem:publish-evidence-fresh-meta;MODE=MySQL;DB_CLOSE_DELAY=-1"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class McpFrozenValidationPublicationTest {
    private static final String CODE = "publication-evidence-fixture";
    private static final String SUBJECT = "published-evidence-subject";
    private static final String SOURCE = "published-evidence-source";
    private static final String METRIC = "inspection_value";
    private static final String DATA_URL = "jdbc:h2:mem:publish-evidence-fresh-data";

    @Value("${local.server.port}") private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc http;
    @Autowired private UserRepository users;
    @Autowired private ApiKeyService keys;
    @Autowired private McpServiceService services;
    @Autowired private DataSourceService sources;
    @Autowired private MetricService metrics;
    @Autowired private ValidationCaseService validations;
    @Autowired private PlatformTransactionManager transactions;
    @MockitoSpyBean private McpToolService tools;

    @Test
    void rejectedPublicationDoesNotExposeUnvalidatedDraftAndCanBeRetriedAfterFreshEvidence() throws Exception {
        var owner = new User();
        owner.setName("publication-evidence-owner");
        owner.setRole(UserRole.ADMIN);
        owner.setDisplayName("Synthetic release operator");
        owner.setId(users.save(UserMapper.toUserPO(owner, "unused")).getId());
        String auth = "Bearer " + keys.create(owner.getId(), "local release test", null).plaintext();
        prepareSource(owner.getId());
        var draft = createDraft(owner);
        String live = publish(auth, draft.serviceId(), "Original count");
        jdbc.update("""
            insert into mcp_service_snapshot (id, service_id, version_number, snapshot_content, created_at, updated_at)
            select 'legacy-same-number', service_id, version_number, snapshot_content, current_timestamp, current_timestamp
            from mcp_service_snapshot where id = ?
            """, live);
        var oldHistory = history(draft.serviceId());

        http.perform(put("/v1/metrics/" + draft.metricId()).header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Weight total\",\"measure_expression\":\"SUM(f.weight)\"}"))
            .andExpect(status().isOk());
        passWith(auth, draft.caseId(), "60");
        checkReady(auth);

        // A change made before the real publication starts already goes through the normal draft gate.
        updateExpected(auth, draft.caseId(), "61");
        attempt(auth, draft.serviceId(), "Updated after console preflight")
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MS021"));
        assertThat(history(draft.serviceId())).isEqualTo(oldHistory);
        passWith(auth, draft.caseId(), "60");
        checkReady(auth);

        String serviceAuth = "Bearer " + EncryptionUtils.decrypt(jdbc.queryForObject(
            "select access_key from mcp_service where id = ?", String.class, draft.serviceId()));
        try (var client = mcp(serviceAuth)) {
            assertThat(client.initialize().meta()).containsEntry(
                "datagroup/publishedService", Map.of("code", CODE, "version", 1));
            assertThat(query(client)).isEqualTo(3);

            // The tool read follows the formal draft gate. A different committed transaction
            // updates the same editable acceptance case while the candidate is being assembled.
            var transaction = new TransactionTemplate(transactions);
            transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            var editPending = new AtomicBoolean(true);
            doAnswer(invocation -> {
                if (editPending.getAndSet(false)) {
                    transaction.executeWithoutResult(ignored -> {
                        var patch = new ValidationCase();
                        patch.setExpectedValue("61");
                        validations.updateCase(draft.caseId(), patch);
                    });
                }
                return invocation.callRealMethod();
            }).when(tools).listTools(draft.serviceId());

            attempt(auth, draft.serviceId(), "Changed during publication")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MS021"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString(" has not run")));
            assertThat(editPending).isFalse();
            assertThat(history(draft.serviceId())).isEqualTo(oldHistory);
            assertThat(active(draft.serviceId())).isEqualTo(live);
            assertThat(client.listTools(null).meta()).containsEntry(
                "datagroup/publishedService", Map.of("code", CODE, "version", 1));
            assertThat(query(client)).isEqualTo(3);

            passWith(auth, draft.caseId(), "60");
            checkReady(auth);
            String valid = publish(auth, draft.serviceId(), "Freshly verified weight");
            assertThat(active(draft.serviceId())).isEqualTo(valid).isNotEqualTo(live);
            var after = history(draft.serviceId());
            assertThat(after).hasSize(3).containsAll(oldHistory);
            assertThat(after.stream().filter(item -> item.get("id").equals(valid)).findFirst().orElseThrow())
                .containsEntry("version_number", 2);
            assertThat(client.listTools(null).meta()).containsEntry(
                "datagroup/publishedService", Map.of("code", CODE, "version", 2));
            assertThat(query(client)).isEqualTo(60);

            http.perform(put("/v1/metrics/" + draft.metricId()).header(HttpHeaders.AUTHORIZATION, auth)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"description\":\"Next inspected weight definition\"}"))
                .andExpect(status().isOk());
            passWith(auth, draft.caseId(), "60");
            checkReady(auth);
            var removalPending = new AtomicBoolean(true);
            doAnswer(invocation -> {
                if (removalPending.getAndSet(false)) {
                    transaction.executeWithoutResult(ignored -> sources.deleteDataSource(SOURCE));
                }
                return invocation.callRealMethod();
            }).when(tools).listTools(draft.serviceId());

            attempt(auth, draft.serviceId(), "Source removed during publication")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MS021"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("data source is no longer available")));
            assertThat(removalPending).isFalse();
            assertThat(active(draft.serviceId())).isEqualTo(valid);
            assertThat(history(draft.serviceId())).isEqualTo(after);
            assertThat(client.listTools(null).meta()).containsEntry(
                "datagroup/publishedService", Map.of("code", CODE, "version", 2));
        }
    }

    private List<Map<String, Object>> history(String id) {
        return jdbc.queryForList("""
            select id, version_number, snapshot_content from mcp_service_snapshot
            where service_id = ? order by version_number, id
            """, id);
    }

    private String active(String id) {
        return jdbc.queryForObject("select active_version_id from mcp_service where id = ?", String.class, id);
    }

    private String publish(String auth, String serviceId, String note) throws Exception {
        var result = attempt(auth, serviceId, note).andExpect(status().isOk()).andReturn();
        return JsonUtils.parseJson(result.getResponse().getContentAsString()).path("id").asText();
    }

    private ResultActions attempt(String auth, String serviceId, String note) throws Exception {
        return http.perform(post("/v1/mcp-services/" + serviceId + "/publish").header(HttpHeaders.AUTHORIZATION, auth)
            .contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(Map.of("release_note", note))));
    }

    private void updateExpected(String auth, String caseId, String amount) throws Exception {
        http.perform(put("/v1/validation-cases/" + caseId).header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(Map.of("expected_value", amount))))
            .andExpect(status().isOk());
    }

    private void passWith(String auth, String caseId, String amount) throws Exception {
        updateExpected(auth, caseId, amount);
        http.perform(post("/v1/validation-cases/" + caseId + "/run").header(HttpHeaders.AUTHORIZATION, auth))
            .andExpect(status().isOk()).andExpect(jsonPath("$.last_status").value("PASS"));
    }

    private void checkReady(String auth) throws Exception {
        http.perform(get("/v1/subjects/" + SUBJECT + "/publish-check").header(HttpHeaders.AUTHORIZATION, auth))
            .andExpect(status().isOk()).andExpect(jsonPath("$.blockers").isEmpty());
    }

    private McpSyncClient mcp(String auth) {
        var transport = HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + port)
            .endpoint("/" + CODE + "/mcp").openConnectionOnStartup(false)
            .requestBuilder(HttpRequest.newBuilder().header("Authorization", auth)).build();
        return McpClient.sync(transport).requestTimeout(Duration.ofSeconds(10)).build();
    }

    private static int query(McpSyncClient client) {
        var result = client.callTool(new McpSchema.CallToolRequest("query_metric", Map.of("metric", METRIC)));
        assertThat(result.isError()).isFalse();
        var read = JsonUtils.parseJson(JsonUtils.toJson(result.structuredContent())).path("execution").path("results").path(0);
        assertThat(read.path("success").asBoolean()).isTrue();
        return read.path("rows").path(0).path(0).asInt();
    }

    private record Draft(String serviceId, String metricId, String caseId) {}

    private Draft createDraft(User owner) {
        RequestContext.setUser(owner);
        try {
            var definition = new Metric();
            definition.setName("Inspection count");
            definition.setDescription("Synthetic inspection release");
            definition.setCode(METRIC);
            definition.setFactSchema("factory");
            definition.setFactTableName("inspection");
            definition.setMeasureExpression("COUNT(*)");
            String metricId = metrics.createMetric(SUBJECT, definition).getId();

            var validation = new ValidationCase();
            validation.setName("Publication acceptance");
            validation.setMetricId(metricId);
            validation.setQuestion("What is the inspection value?");
            validation.setAssertionType("METRIC_VALUE");
            validation.setExpectedValue("3");
            String caseId = validations.createCase(SUBJECT, validation).getId();
            assertThat(validations.runCase(caseId).getLastStatus()).isEqualTo("PASS");

            var service = new McpService();
            service.setName("Inspection releases");
            service.setCreatedBy(owner.getId());
            service.setCode(CODE);
            var scope = new McpServiceDataScope();
            scope.setScopeType(McpDataScopeType.SUBJECT);
            scope.setReferenceId(SUBJECT);
            return new Draft(services.createMcpService(service, List.of(scope)), metricId, caseId);
        } finally {
            RequestContext.clear();
        }
    }

    private void prepareSource(String owner) throws Exception {
        try (var connection = DriverManager.getConnection(DATA_URL + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
             var sql = connection.createStatement()) {
            sql.execute("create schema factory");
            sql.execute("create table factory.inspection (id integer primary key, weight integer not null)");
            sql.execute("insert into factory.inspection values (1, 10), (2, 20), (3, 30)");
            sql.execute("create user fixture_reader password ''");
            sql.execute("grant select on factory.inspection to fixture_reader");
        }
        jdbc.update("""
            insert into data_source (id, name, jdbc_url, type, user_name, default_schema, created_by, created_at, updated_at)
            values (?, 'Synthetic release source', ?, 'UNKNOWN', 'fixture_reader', 'factory', ?, current_timestamp, current_timestamp)
            """, SOURCE, DATA_URL, owner);
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values (?, ?, 'Synthetic release subject', ?, current_timestamp, current_timestamp)
            """, SUBJECT, SOURCE, owner);
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values ('publish-evidence-table', ?, 'factory', 'inspection', current_timestamp, current_timestamp)
            """, SOURCE);
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values ('publish-evidence-link', ?, 'publish-evidence-table', current_timestamp, current_timestamp)
            """, SUBJECT);
    }
}
