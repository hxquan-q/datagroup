package com.dati.mcp;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.domain.service.JwtTokenHelper;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

import java.sql.DriverManager;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Service access keys and caller restrictions of a published MCP endpoint, through the real web stack. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:service-access-key-meta;MODE=MySQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class McpServiceAccessKeyHttpTest {
    private static final String SOURCE = "access-key-source";
    private static final String SUBJECT = "access-key-subject";
    private static final String DATA_URL = "jdbc:h2:mem:access-key-source";
    private static final String CODE = "access-key-fixture";
    private static final String OTHER_CODE = "access-key-other";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc http;
    @Autowired private UserRepository users;
    @Autowired private ApiKeyService keys;
    @Autowired private JwtTokenHelper tokens;

    @Test
    void publishedEndpointAcceptsOnlyItsServiceKeyAndHonoursTheCallerPolicy() throws Exception {
        User owner = user("access-key-owner", UserRole.ADMIN);
        User stranger = user("access-key-stranger", UserRole.USER);
        String ownerApiKey = "Bearer " + keys.create(owner.getId(), "console", null).plaintext();
        String strangerApiKey = "Bearer " + keys.create(stranger.getId(), "console", null).plaintext();
        prepareFixture(owner.getId());
        write(ownerApiKey, post("/v1/subjects/" + SUBJECT + "/metrics"), Map.of("name", "Inspection count",
            "code", "inspection_count", "description", "Count inspected units", "fact_schema", "factory",
            "fact_table_name", "inspection", "measure_expression", "COUNT(*)")).andExpect(status().isOk());
        String id = createAndPublish(ownerApiKey, CODE);
        String otherId = createAndPublish(ownerApiKey, OTHER_CODE);

        // A new service carries a key; only the access endpoint shows it.
        assertThat(json(http.perform(get("/v1/mcp-services/" + id).header(HttpHeaders.AUTHORIZATION, ownerApiKey)))
            .has("access_key")).isFalse();
        JsonNode access = json(http.perform(get(access(id)).header(HttpHeaders.AUTHORIZATION, ownerApiKey)));
        String key = access.path("access_key").asText();
        assertThat(key).matches("mcp_[A-Za-z0-9_-]{43}");
        assertThat(access.path("access_key_rotated_at").asText()).isNotBlank();
        assertThat(access.path("access_key_rotated_by").path("id").asText()).isEqualTo(owner.getId());
        assertThat(access.path("access_key_rotated_by").path("name").asText()).isEqualTo(owner.getName());
        assertThat(access.path("access_key_rotated_by").path("display_name").asText()).isEqualTo(owner.getDisplayName());
        assertThat(access.path("ip_allowlist").isArray()).isTrue();
        assertThat(access.path("ip_allowlist").isEmpty()).isTrue();
        assertThat(access.path("call_timeout_seconds").isNull()).isTrue();
        assertThat(access.path("last_invoked_at").isNull()).isTrue();
        assertThat(access.path("last_invoked_ip").isNull()).isTrue();

        // The service key is the only accepted credential.
        mcp(CODE, "Bearer " + key).andExpect(status().isOk());
        mcp(CODE, null).andExpect(status().isUnauthorized())
            .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
        mcp(CODE, ownerApiKey).andExpect(status().isUnauthorized());
        String jwt = "Bearer " + tokens.generateToken(owner.getId(), 0);
        http.perform(get("/v1/auth/me").header(HttpHeaders.AUTHORIZATION, jwt)).andExpect(status().isOk());
        mcp(CODE, jwt).andExpect(status().isUnauthorized());
        String otherKey = json(http.perform(get(access(otherId)).header(HttpHeaders.AUTHORIZATION, ownerApiKey)))
            .path("access_key").asText();
        mcp(OTHER_CODE, "Bearer " + otherKey).andExpect(status().isOk());
        mcp(CODE, "Bearer " + otherKey).andExpect(status().isUnauthorized());
        mcp("access-key-missing", "Bearer " + key).andExpect(status().isUnauthorized());

        // A service ACL row does not add visibility; only a queryable subject in the active snapshot does.
        jdbc.update("""
            insert into resource_acl (id, resource_id, principal_id, principal_type, resource_type, permission, created_at, updated_at)
            values ('access-key-viewer', ?, ?, 'USER', 'MCP_SERVICE', 'VIEW', current_timestamp, current_timestamp)
            """, id, stranger.getId());
        http.perform(get("/v1/mcp-services/" + id).header(HttpHeaders.AUTHORIZATION, strangerApiKey))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(get(access(id)).header(HttpHeaders.AUTHORIZATION, strangerApiKey))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(post(access(id) + "/key/rotate").header(HttpHeaders.AUTHORIZATION, strangerApiKey))
            .andExpect(status().isForbidden());
        write(strangerApiKey, put(access(id) + "/policy"), Map.of("ip_allowlist", List.of()))
            .andExpect(status().isForbidden());

        String personal = "/v1/mcp-services/" + id + "/personal";
        http.perform(get(personal).header(HttpHeaders.AUTHORIZATION, strangerApiKey))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));

        // A queryable subject in the active snapshot keeps the service in the stranger's list; its detail
        // and access settings stay administrator only.
        jdbc.update("""
            insert into resource_acl (id, resource_id, principal_id, principal_type, resource_type, permission, created_at, updated_at)
            values ('access-key-subject-viewer', ?, ?, 'USER', 'SUBJECT', 'VIEW', current_timestamp, current_timestamp)
            """, SUBJECT, stranger.getId());
        JsonNode serviceList = json(http.perform(get("/v1/mcp-services")
            .param("status", "PUBLISHED").param("page", "1").param("size", "100")
            .header(HttpHeaders.AUTHORIZATION, strangerApiKey)));
        boolean listed = false;
        for (JsonNode item : serviceList.path("data")) {
            if (id.equals(item.path("id").asText())) {
                listed = true;
            }
        }
        assertThat(listed).isTrue();
        http.perform(get(personal).header(HttpHeaders.AUTHORIZATION, strangerApiKey))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(id))
            .andExpect(jsonPath("$.topics.length()").value(1))
            .andExpect(jsonPath("$.topics[0].id").value(SUBJECT))
            .andExpect(jsonPath("$.topics[0].grant_sources[0]").value("USER"))
            .andExpect(jsonPath("$.connections").isEmpty())
            .andExpect(jsonPath("$.access_key").doesNotExist());
        http.perform(get("/v1/mcp-services/" + id).header(HttpHeaders.AUTHORIZATION, strangerApiKey))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(get(access(id)).header(HttpHeaders.AUTHORIZATION, strangerApiKey))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(post(access(id) + "/key/rotate").header(HttpHeaders.AUTHORIZATION, strangerApiKey))
            .andExpect(status().isForbidden());
        write(strangerApiKey, put(access(id) + "/policy"), Map.of("ip_allowlist", List.of()))
            .andExpect(status().isForbidden());
        mcp(CODE, "Bearer " + key).andExpect(status().isOk());

        // Rotation invalidates the previous key immediately.
        JsonNode rotated = json(http.perform(post(access(id) + "/key/rotate")
            .header(HttpHeaders.AUTHORIZATION, ownerApiKey)));
        String rotatedKey = rotated.path("access_key").asText();
        assertThat(rotatedKey).matches("mcp_[A-Za-z0-9_-]{43}").isNotEqualTo(key);
        mcp(CODE, "Bearer " + key).andExpect(status().isUnauthorized());
        mcp(CODE, "Bearer " + rotatedKey).andExpect(status().isOk());

        // The allowlist matches the resolved client address; with no trusted proxy, X-Forwarded-For is ignored.
        JsonNode policy = json(write(ownerApiKey, put(access(id) + "/policy"), Map.of(
            "ip_allowlist", List.of(" 10.0.0.0/8 ", "", "192.168.1.7"), "call_timeout_seconds", 30)));
        assertThat(policy.path("ip_allowlist").toString()).isEqualTo("[\"10.0.0.0/8\",\"192.168.1.7\"]");
        assertThat(policy.path("call_timeout_seconds").asInt()).isEqualTo(30);
        assertThat(policy.path("access_key").asText()).isEqualTo(rotatedKey);
        mcp(CODE, "Bearer " + rotatedKey).andExpect(status().isForbidden());
        mcp(CODE, "Bearer " + rotatedKey, "10.9.8.7").andExpect(status().isOk());
        mcp(CODE, "Bearer " + rotatedKey, "192.168.1.7").andExpect(status().isOk());
        http.perform(tools(CODE, "Bearer " + rotatedKey).header("X-Forwarded-For", "10.9.8.7"))
            .andExpect(status().isForbidden());

        write(ownerApiKey, put(access(id) + "/policy"), Map.of("ip_allowlist", List.of("10.0.0.0/33")))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MS028"));
        write(ownerApiKey, put(access(id) + "/policy"), Map.of("ip_allowlist", List.of(), "call_timeout_seconds", 601))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MS029"));
        write(ownerApiKey, put(access(id) + "/policy"), Map.of("call_timeout_seconds", 30))
            .andExpect(status().isBadRequest());
        assertThat(json(http.perform(get(access(id)).header(HttpHeaders.AUTHORIZATION, ownerApiKey)))
            .path("ip_allowlist").size()).isEqualTo(2);

        JsonNode cleared = json(write(ownerApiKey, put(access(id) + "/policy"), Map.of("ip_allowlist", List.of())));
        assertThat(cleared.path("ip_allowlist").isEmpty()).isTrue();
        assertThat(cleared.path("call_timeout_seconds").isNull()).isTrue();
        jdbc.update("delete from resource_acl where id = 'access-key-subject-viewer'");
        http.perform(get(personal).header(HttpHeaders.AUTHORIZATION, strangerApiKey))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        mcp(CODE, "Bearer " + rotatedKey).andExpect(status().isOk());
    }

    private String createAndPublish(String auth, String code) throws Exception {
        String id = json(write(auth, post("/v1/mcp-services"), Map.of("code", code, "name", "Access fixture " + code,
            "data_scopes", List.of(Map.of("scope_type", "SUBJECT", "reference_id", SUBJECT))))).path("id").asText();
        json(write(auth, post("/v1/mcp-services/" + id + "/publish"), Map.of("release_note", "First release")));
        return id;
    }

    private static String access(String id) {
        return "/v1/mcp-services/" + id + "/access";
    }

    private static MockHttpServletRequestBuilder tools(String code, String authorization) {
        var request = post("/" + code + "/mcp").header("MCP-Protocol-Version", "2025-11-25")
            .contentType(MediaType.APPLICATION_JSON).content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}");
        return authorization == null ? request : request.header(HttpHeaders.AUTHORIZATION, authorization);
    }

    private ResultActions mcp(String code, String authorization) throws Exception {
        return http.perform(tools(code, authorization));
    }

    private ResultActions mcp(String code, String authorization, String peer) throws Exception {
        return http.perform(tools(code, authorization).with(request -> {
            request.setRemoteAddr(peer);
            return request;
        }));
    }

    private ResultActions write(String auth, MockHttpServletRequestBuilder request, Map<String, ?> body) throws Exception {
        return http.perform(request.header(HttpHeaders.AUTHORIZATION, auth)
            .contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(body)));
    }

    private static JsonNode json(ResultActions result) throws Exception {
        return JsonUtils.parseJson(result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private User user(String login, UserRole role) {
        var user = new User();
        user.setName(login);
        user.setDisplayName(login + " display");
        user.setRole(role);
        user.setId(users.save(UserMapper.toUserPO(user, "unused")).getId());
        return user;
    }

    private void prepareFixture(String owner) throws Exception {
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
            values (?, 'Synthetic access source', ?, 'UNKNOWN', 'fixture_reader', 'factory', ?, current_timestamp, current_timestamp)
            """, SOURCE, DATA_URL, owner);
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values (?, ?, 'Access subject', ?, current_timestamp, current_timestamp)
            """, SUBJECT, SOURCE, owner);
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values ('access-key-table', ?, 'factory', 'inspection', current_timestamp, current_timestamp)
            """, SOURCE);
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values ('access-key-link', ?, 'access-key-table', current_timestamp, current_timestamp)
            """, SUBJECT);
    }
}
