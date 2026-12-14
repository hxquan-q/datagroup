package com.dati;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.common.JsonUtils;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:validation-evidence-meta;MODE=MySQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PublishValidationEvidenceHttpTest {
    private static final String SOURCE = "evidence-datasource";
    private static final String SUBJECT = "evidence-subject";
    private static final String SERVICE = "evidence-service";
    private static final String SUBJECT_PATH = "/v1/subjects/" + SUBJECT;
    private static final String SERVICE_PATH = "/v1/mcp-services/" + SERVICE;
    private static final String DATA_URL = "jdbc:h2:mem:validation-evidence-source";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc http;
    @Autowired private UserRepository users;
    @Autowired private ApiKeyService keys;

    @Test
    void preflightIdentifiesRealCasesWithoutLosingAuthorizedIssuesOrExposingRestrictedResults() throws Exception {
        String owner = user("publish-evidence-owner");
        String viewer = user("publish-evidence-viewer");
        String unscoped = key(user("publish-evidence-unscoped"));
        String ownerKey = key(owner);
        String viewerKey = key(viewer);
        prepareFixture(owner, viewer);

        String metric = id(write(ownerKey, SUBJECT_PATH + "/metrics", Map.of(
            "name", "Inspection count", "code", "inspection_count", "description", "Count inspected units",
            "fact_schema", "factory", "fact_table_name", "inspection", "measure_expression", "COUNT(*)")));
        String original = id(write(ownerKey, SERVICE_PATH + "/publish", Map.of("release_note", "Initial release")));

        String restricted = createCase(ownerKey, metric, "Restricted acceptance", "METRIC_VALUE", true, "9876");
        String stale = createCase(ownerKey, metric, "Stale acceptance", "EXECUTION_SUCCESS", true, null);
        String legacy = createCase(ownerKey, metric, "Legacy acceptance", "EXECUTION_SUCCESS", true, null);
        String disabled = createCase(ownerKey, metric, "Disabled acceptance", "EXECUTION_SUCCESS", false, null);
        String pending = createCase(ownerKey, metric, "Pending acceptance", "EXECUTION_SUCCESS", true, null);
        run(ownerKey, restricted, "FAIL");
        run(ownerKey, stale, "PASS");
        http.perform(put("/v1/metrics/" + metric).header(HttpHeaders.AUTHORIZATION, ownerKey)
                .contentType(MediaType.APPLICATION_JSON).content("{\"description\":\"Refined definition\"}"))
            .andExpect(status().isOk());
        run(ownerKey, legacy, "PASS");
        jdbc.update("update validation_case set last_evidence = null where id = ?", legacy);

        var ownerReport = report(ownerKey);
        assertThat(issueIds(ownerReport.path("blockers"), "VALIDATION_FAILED")).containsExactly(restricted);
        assertThat(issueIds(ownerReport.path("blockers"), "VALIDATION_STALE")).containsExactlyInAnyOrder(stale, legacy);
        assertThat(issueIds(ownerReport.path("blockers"), "VALIDATION_NOT_RUN")).containsExactly(pending);
        assertThat(issueIds(ownerReport.path("warnings"), "VALIDATION_STALE")).isEmpty();
        assertThat(ownerReport.toString()).doesNotContain(disabled, "9876", "sample_rows");
        assertThat(ownerReport.toString()).contains("Validation case Restricted acceptance: the latest run did not pass",
            "Validation case Stale acceptance: the metric changed after its latest run",
            "Validation case Legacy acceptance: table relations changed after its latest run",
            "Validation case Pending acceptance has not run");
        assertThat(staleById(ownerKey)).containsExactlyInAnyOrderEntriesOf(Map.of(
            restricted, false, stale, true, legacy, true, disabled, false, pending, false));
        http.perform(get("/v1/validation-cases/" + legacy).header(HttpHeaders.AUTHORIZATION, ownerKey))
            .andExpect(status().isOk()).andExpect(jsonPath("$.stale").value(true));

        var viewerReport = report(viewerKey);
        assertThat(issueIds(viewerReport.path("blockers"), "VALIDATION_FAILED")).isEmpty();
        assertThat(issueIds(viewerReport.path("blockers"), "VALIDATION_STALE")).containsExactlyInAnyOrder(stale, legacy);
        assertThat(issueIds(viewerReport.path("blockers"), "VALIDATION_NOT_RUN")).containsExactly(pending);
        assertThat(issueIds(viewerReport.path("warnings"), "VALIDATION_STALE")).isEmpty();
        assertThat(issueIds(viewerReport.path("blockers"), "VALIDATION_ACCESS_REQUIRED")).containsExactly("");
        assertThat(viewerReport.toString()).doesNotContain(restricted, "Restricted acceptance", "9876",
            "the latest run did not pass");
        http.perform(get("/v1/validation-cases/" + stale).header(HttpHeaders.AUTHORIZATION, viewerKey))
            .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(stale));
        http.perform(get("/v1/validation-cases/" + restricted).header(HttpHeaders.AUTHORIZATION, viewerKey))
            .andExpect(status().isOk()).andExpect(jsonPath("$.last_evidence.result_redacted").value(true));
        write(viewerKey, "/v1/validation-cases/" + stale + "/run", Map.of()).andExpect(status().isForbidden());
        http.perform(get(SUBJECT_PATH + "/publish-check").header(HttpHeaders.AUTHORIZATION, unscoped))
            .andExpect(status().isForbidden());

        write(ownerKey, SERVICE_PATH + "/publish", Map.of("release_note", "Blocked draft"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MS021"));
        assertThat(activeVersionId()).isEqualTo(original);
        assertThat(history()).containsExactly(1);

        http.perform(put("/v1/validation-cases/" + restricted).header(HttpHeaders.AUTHORIZATION, ownerKey)
                .contentType(MediaType.APPLICATION_JSON).content("{\"expected_value\":\"3\"}"))
            .andExpect(status().isOk());
        for (String item : List.of(restricted, stale, legacy, pending)) run(ownerKey, item, "PASS");
        var fresh = report(ownerKey);
        assertThat(fresh.path("blockers").isEmpty()).isTrue();
        assertThat(issueIds(fresh.path("warnings"), "VALIDATION_STALE")).isEmpty();
        assertThat(staleById(viewerKey)).containsExactlyInAnyOrderEntriesOf(Map.of(
            restricted, false, stale, false, legacy, false, disabled, false, pending, false));
        var freshViewer = report(viewerKey);
        assertThat(issueIds(freshViewer.path("blockers"), "VALIDATION_ACCESS_REQUIRED")).containsExactly("");
        assertThat(freshViewer.toString()).doesNotContain(restricted);
        String released = id(write(ownerKey, SERVICE_PATH + "/publish", Map.of("release_note", "Validated draft")));
        assertThat(released).isEqualTo(activeVersionId()).isNotEqualTo(original);
        assertThat(history()).containsExactly(2, 1);

        http.perform(delete("/v1/data-sources/" + SOURCE).header(HttpHeaders.AUTHORIZATION, ownerKey))
            .andExpect(status().isOk());
        var unavailable = report(ownerKey);
        assertThat(issueIds(unavailable.path("blockers"), "VALIDATION_ACCESS_REQUIRED")).containsExactly("");
        assertThat(unavailable.toString()).contains("validation data source is no longer available")
            .doesNotContain(restricted, "9876");
        assertThat(issueIds(unavailable.path("blockers"), "METRIC_TABLE_OUT_OF_SCOPE")).containsExactly(metric);
        http.perform(delete("/v1/validation-cases/" + restricted).header(HttpHeaders.AUTHORIZATION, ownerKey))
            .andExpect(status().isOk());
        var executionOnly = report(ownerKey);
        assertThat(issueIds(executionOnly.path("blockers"), "VALIDATION_ACCESS_REQUIRED")).containsExactly("");
        assertThat(executionOnly.toString()).doesNotContain(stale, legacy);
        write(ownerKey, SERVICE_PATH + "/publish", Map.of("release_note", "Unavailable source"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MS021"));
        assertThat(activeVersionId()).isEqualTo(released);
        assertThat(history()).containsExactly(2, 1);
    }

    private String createCase(String auth, String metric, String name, String type, boolean enabled, String expected)
        throws Exception {
        var fields = new java.util.HashMap<String, Object>(Map.of("name", name, "metric_id", metric,
            "question", "How many units passed inspection?", "assertion_type", type, "enabled", enabled));
        if (expected != null) fields.put("expected_value", expected);
        return id(write(auth, SUBJECT_PATH + "/validation-cases", fields));
    }

    private void run(String auth, String id, String expectation) throws Exception {
        write(auth, "/v1/validation-cases/" + id + "/run", Map.of()).andExpect(status().isOk())
            .andExpect(jsonPath("$.last_status").value(expectation));
    }

    private JsonNode report(String auth) throws Exception {
        return JsonUtils.parseJson(http.perform(get(SUBJECT_PATH + "/publish-check")
            .header(HttpHeaders.AUTHORIZATION, auth)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
    }

    private Map<String, Boolean> staleById(String auth) throws Exception {
        var page = JsonUtils.parseJson(http.perform(get(SUBJECT_PATH + "/validation-cases").param("size", "100")
            .header(HttpHeaders.AUTHORIZATION, auth)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
        var result = new java.util.HashMap<String, Boolean>();
        page.path("data").forEach(item -> result.put(item.path("id").asText(), item.path("stale").asBoolean()));
        return result;
    }

    private static List<String> issueIds(JsonNode issues, String code) {
        var result = new ArrayList<String>();
        for (var item : issues) {
            if (code.equals(item.path("code").asText())) {
                result.add(item.path("resource_id").asText(""));
            }
        }
        return result;
    }

    private String activeVersionId() {
        return jdbc.queryForObject("select active_version_id from mcp_service where id = ?", String.class, SERVICE);
    }

    private List<Integer> history() {
        return jdbc.queryForList("select version_number from mcp_service_snapshot where service_id = ? order by version_number desc",
            Integer.class, SERVICE);
    }

    private ResultActions write(String auth, String path, Map<String, ?> body) throws Exception {
        return http.perform(post(path).header(HttpHeaders.AUTHORIZATION, auth)
            .contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(body)));
    }

    private String id(ResultActions result) throws Exception {
        return JsonUtils.parseJson(result.andExpect(status().isOk()).andReturn()
            .getResponse().getContentAsString()).path("id").asText();
    }

    private String user(String login) {
        var user = new User();
        user.setName(login);
        user.setDisplayName(login);
        return users.save(UserMapper.toUserPO(user, "unused")).getId();
    }

    private String key(String userId) {
        return "Bearer " + keys.create(userId, "local preflight evidence", null).plaintext();
    }

    private void prepareFixture(String owner, String viewer) throws Exception {
        try (var connection = DriverManager.getConnection(DATA_URL + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
             var sql = connection.createStatement()) {
            sql.execute("create schema factory");
            sql.execute("create table factory.inspection (unit_id integer primary key)");
            sql.execute("insert into factory.inspection values (1), (2), (3)");
            sql.execute("create user fixture_reader password ''");
            sql.execute("grant select on factory.inspection to fixture_reader");
        }
        jdbc.update("""
            insert into data_source (id, name, jdbc_url, type, user_name, default_schema, created_by, created_at, updated_at)
            values (?, 'Synthetic evidence source', ?, 'UNKNOWN', 'fixture_reader', 'factory', ?, current_timestamp, current_timestamp)
            """, SOURCE, DATA_URL, owner);
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values (?, ?, 'Evidence subject', ?, current_timestamp, current_timestamp)
            """, SUBJECT, SOURCE, owner);
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values ('evidence-table', ?, 'factory', 'inspection', current_timestamp, current_timestamp)
            """, SOURCE);
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values ('evidence-link', ?, 'evidence-table', current_timestamp, current_timestamp)
            """, SUBJECT);
        jdbc.update("""
            insert into resource_acl (id, resource_id, principal_id, principal_type, resource_type, permission, created_at, updated_at)
            values ('evidence-viewer-grant', ?, ?, 'USER', 'SUBJECT', 'VIEW', current_timestamp, current_timestamp)
            """, SUBJECT, viewer);
        jdbc.update("""
            insert into mcp_service (id, code, name, status, created_by, created_at, updated_at)
            values (?, ?, 'Evidence release service', 'DRAFT', ?, current_timestamp, current_timestamp)
            """, SERVICE, SERVICE, owner);
        jdbc.update("""
            insert into mcp_service_data_scope (id, service_id, scope_type, reference_id, created_at, updated_at)
            values ('evidence-release-scope', ?, 'SUBJECT', ?, current_timestamp, current_timestamp)
            """, SERVICE, SUBJECT);
    }
}
