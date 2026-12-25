package com.dati;

import com.dati.auth.domain.model.UserRole;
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

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:mcp-exact-recovery;MODE=MySQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class McpSnapshotRecoveryHttpTest {
    private static final String SERVICE = "recover-service";
    private static final String OTHER_SERVICE = "another-service";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc http;
    @Autowired private UserRepository users;
    @Autowired private ApiKeyService keys;

    @Test
    void restoresTheExactHistoryEntryWhenOldVersionsShareANumber() throws Exception {
        String owner = user("restore-fixture-owner", UserRole.ADMIN);
        String token = key(owner);
        String observer = key(user("restore-fixture-observer", UserRole.USER));
        createFixture(owner, SERVICE);
        createFixture(owner, OTHER_SERVICE);
        String first = publish(token, SERVICE, "First release");
        rename(token, "Different saved draft");
        String second = publish(token, SERVICE, "Second release");
        rename(token, "Current draft");
        String active = publish(token, SERVICE, "Current release");
        String foreign = publish(token, OTHER_SERVICE, "Separate release");

        // The history represents an installation with an older duplicate issuance.
        jdbc.update("update mcp_service_snapshot set version_number = 1 where id = ?", second);
        http.perform(get(route(SERVICE) + "/snapshots").header(HttpHeaders.AUTHORIZATION, token))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(active));
        http.perform(get(route(SERVICE)).header(HttpHeaders.AUTHORIZATION, token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.active_version_id").value(active));
        assertThat(jdbc.queryForList("select id from mcp_service_snapshot where service_id = ? and version_number = 1",
            String.class, SERVICE)).containsExactlyInAnyOrder(first, second);

        restore(token, Map.of("target_version_number", 1)).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("MS027"));
        restore(token, Map.of("target_version_number", 1, "target_snapshot_id", foreign))
            .andExpect(status().isNotFound());
        restore(token, Map.of("target_version_number", 2, "target_snapshot_id", second))
            .andExpect(status().isNotFound());
        restore(observer, Map.of("target_version_number", 1, "target_snapshot_id", second))
            .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("select active_version_id from mcp_service where id = ?", String.class, SERVICE))
            .isEqualTo(active);
        assertThat(jdbc.queryForList("select version_number from mcp_service_snapshot where service_id = ?",
            Integer.class, SERVICE)).containsExactlyInAnyOrderElementsOf(List.of(3, 1, 1));

        restore(token, Map.of("target_version_number", 1, "target_snapshot_id", second)).andExpect(status().isOk());
        http.perform(get(route(SERVICE)).header(HttpHeaders.AUTHORIZATION, token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Different saved draft"))
            .andExpect(jsonPath("$.active_version_number").value(4));
        restore(token, Map.of("target_version_number", 3)).andExpect(status().isOk());
        http.perform(get(route(SERVICE)).header(HttpHeaders.AUTHORIZATION, token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Current draft"))
            .andExpect(jsonPath("$.active_version_number").value(5));
    }

    private String publish(String key, String service, String note) throws Exception {
        var result = http.perform(post(route(service) + "/publish").header(HttpHeaders.AUTHORIZATION, key)
                .contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(Map.of("release_note", note))))
            .andExpect(status().isOk()).andReturn();
        return JsonUtils.parseJson(result.getResponse().getContentAsString()).path("id").asText();
    }

    private void rename(String key, String name) throws Exception {
        http.perform(put(route(SERVICE)).header(HttpHeaders.AUTHORIZATION, key)
                .contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(Map.of("name", name))))
            .andExpect(status().isOk());
    }

    private ResultActions restore(String key, Map<String, ?> body) throws Exception {
        return http.perform(post(route(SERVICE) + "/rollback").header(HttpHeaders.AUTHORIZATION, key)
            .contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(body)));
    }

    private static String route(String service) {
        return "/v1/mcp-services/" + service;
    }

    private String user(String login, UserRole role) {
        var user = new User();
        user.setName(login);
        user.setDisplayName(login);
        user.setRole(role);
        return users.save(UserMapper.toUserPO(user, "unused")).getId();
    }

    private String key(String owner) {
        return "Bearer " + keys.create(owner, "restore test", null).plaintext();
    }

    private void createFixture(String owner, String service) {
        String subject = service + "-subject";
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values (?, 'restore-source', 'Synthetic subject', ?, current_timestamp, current_timestamp)
            """, subject, owner);
        jdbc.update("""
            insert into mcp_service (id, code, name, status, created_by, created_at, updated_at)
            values (?, ?, 'Original draft', 'DRAFT', ?, current_timestamp, current_timestamp)
            """, service, service, owner);
        jdbc.update("""
            insert into mcp_service_data_scope (id, service_id, scope_type, reference_id, created_at, updated_at)
            values (?, ?, 'SUBJECT', ?, current_timestamp, current_timestamp)
            """, service + "-scope", service, subject);
    }
}
