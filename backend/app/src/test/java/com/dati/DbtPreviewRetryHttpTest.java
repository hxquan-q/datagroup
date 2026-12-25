package com.dati;

import com.dati.auth.domain.model.UserRole;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.search.SemanticSearchEngine;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:dbt-preview-retry;MODE=MySQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DbtPreviewRetryHttpTest {
    private static final String SUBJECT = "retry-subject";
    private static final String ENDPOINT = "/v1/subjects/" + SUBJECT + "/metrics/dbt-import";
    private static final String METRIC = "inspection_weight_total";
    private static final String YAML = """
        semantic_models:
          - name: inspections
            model: factory.inspections
            measures:
              - {name: inspected_weight, agg: sum, expr: weight}
        metrics:
          - {name: inspection_weight_total, type: simple, type_params: {measure: inspected_weight}}
        """;

    @Autowired private MockMvc http;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private ApiKeyService keys;
    @Autowired private SemanticSearchEngine search;

    @Test
    void returnsConflictForRefreshedBindingAndAllowsFreshPreviewToApply() throws Exception {
        var user = new User();
        user.setName("retry-fixture");
        user.setDisplayName("Retry fixture");
        user.setRole(UserRole.ADMIN);
        String owner = users.save(UserMapper.toUserPO(user, "unused")).getId();
        String auth = "Bearer " + keys.create(owner, "test", null).plaintext();
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values ('retry-subject', 'retry-source', 'Inspection', ?, current_timestamp, current_timestamp)
            """, owner);
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values ('retry-table', 'retry-source', 'factory', 'inspections', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values ('retry-link', 'retry-subject', 'retry-table', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into column_info (id, table_id, name, column_type, created_at, updated_at)
            values ('retry-column', 'retry-table', 'weight', 'DECIMAL', current_timestamp, current_timestamp)
            """);

        String original = preview(auth);
        jdbc.update("update column_info set column_type = 'DOUBLE' where id = 'retry-column'");
        http.perform(post(ENDPOINT + "/apply").locale(Locale.SIMPLIFIED_CHINESE)
                .header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON)
                .content(applyBody(original, YAML)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("SM037"))
            .andExpect(jsonPath("$.message").value("dbt 导入预览已失效，请重新预览后再应用。"));
        assertThat(jdbc.queryForObject("select count(*) from metric where subject_id = ?", Integer.class, SUBJECT)).isZero();
        assertThat(search.search(SUBJECT, METRIC, Set.of(SemanticEntityType.METRIC), 10)).isEmpty();

        http.perform(post(ENDPOINT + "/apply").header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON).content(applyBody(original, "metrics: [")))
            .andExpect(status().isBadRequest());
        String retry = preview(auth);
        assertThat(retry).isNotEqualTo(original);
        http.perform(post(ENDPOINT + "/apply").header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON).content(applyBody(retry, YAML)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0]").value("metric:" + METRIC));
        assertThat(jdbc.queryForObject("select count(*) from metric where subject_id = ?", Integer.class, SUBJECT)).isOne();
        assertThat(search.search(SUBJECT, METRIC, Set.of(SemanticEntityType.METRIC), 10)).hasSize(1);
    }

    private String preview(String auth) throws Exception {
        var result = http.perform(post(ENDPOINT + "/preview").header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(Map.of("yaml", YAML))))
            .andExpect(status().isOk()).andReturn();
        return JsonUtils.parseJson(result.getResponse().getContentAsString()).path("token").asText();
    }

    private static String applyBody(String token, String yaml) {
        return JsonUtils.toJson(Map.of("token", token, "yaml", yaml, "selected_ids", List.of("metric:" + METRIC)));
    }
}
