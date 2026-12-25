package com.dati;

import com.dati.auth.domain.model.UserRole;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.TermPO;
import com.dati.semantic.search.SemanticSearchEngine;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:term-ambiguity;MODE=MySQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class TermBatchAmbiguityHttpTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc http;
    @Autowired private UserRepository users;
    @Autowired private ApiKeyService keys;
    @Autowired private SemanticSearchEngine search;
    @Autowired private TermDAO termDAO;

    @Test
    void reportsAnAmbiguousItemAndCommitsTheUnambiguousTerm() throws Exception {
        var user = new User();
        user.setName("term-editor");
        user.setDisplayName("Term editor");
        user.setRole(UserRole.ADMIN);
        String owner = users.save(UserMapper.toUserPO(user, "unused")).getId();
        String auth = "Bearer " + keys.create(owner, "term test", null).plaintext();
        jdbc.update("insert into subject(id,datasource_id,name,created_by,created_at,updated_at) values('glossary','src','Glossary',?,current_timestamp,current_timestamp)", owner);
        jdbc.update("insert into mcp_service(id,code,name,status,created_by,created_at,updated_at) values('terms','terms','Terms','DRAFT',?,current_timestamp,current_timestamp)", owner);
        jdbc.update("insert into mcp_service_data_scope(id,service_id,scope_type,reference_id,created_at,updated_at) values('scope','terms','SUBJECT','glossary',current_timestamp,current_timestamp)");
        http.perform(post("/v1/subjects/glossary/terms").header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(Map.of("name", "Order", "description", "Sales definition"))))
            .andExpect(status().isOk());
        http.perform(post("/v1/subjects/glossary/terms").header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(Map.of("name", "Order", "description", "Manufacturing definition"))))
            .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("select count(*) from term where subject_id='glossary' and name='Order'", Long.class))
            .isEqualTo(1L);
        TermPO historicalDuplicate = new TermPO();
        historicalDuplicate.setSubjectId("glossary");
        historicalDuplicate.setName("Order");
        historicalDuplicate.setDescription("Manufacturing definition");
        historicalDuplicate.setAliases(List.of());
        historicalDuplicate.setDeleted(false);
        historicalDuplicate.setCreatedBy(owner);
        historicalDuplicate.setUpdatedBy(owner);
        termDAO.saveAndFlush(historicalDuplicate);
        assertThat(jdbc.queryForObject("select count(*) from term where subject_id='glossary' and name='Order'", Long.class))
            .isEqualTo(2L);
        String path = "/v1/mcp-services/terms/tools/UPSERT_TERM";
        http.perform(put(path).header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true}")).andExpect(status().isOk());
        var items = List.of(Map.of("subject_name", "Glossary", "name", "Order", "description", "Replacement"),
            Map.of("subject_name", "Glossary", "name", "Shipment", "description", "Shipment definition"));
        http.perform(post(path + "/test").header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(Map.of("arguments", Map.of("terms", items)))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.results[0].success").value(false))
            .andExpect(jsonPath("$.data.results[0].error.message").value(org.hamcrest.Matchers.containsString("ambiguous")))
            .andExpect(jsonPath("$.data.results[1].success").value(true));
        http.perform(post("/v1/subjects/glossary/metrics/gitops-import").header(HttpHeaders.AUTHORIZATION, auth)
                .contentType("application/x-yaml").content("""
                    terms:
                      - name: Incomplete import
                        description: Must roll back
                      - name: Order
                        description: Ambiguous
                    """))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SM016"));
        assertThat(search.search("glossary", "Incomplete import", Set.of(SemanticEntityType.TERM), 10)).isEmpty();
        assertThat(jdbc.queryForList("select description from term where subject_id='glossary'", String.class))
            .containsExactlyInAnyOrder("Sales definition", "Manufacturing definition", "Shipment definition");
        String sales = jdbc.queryForObject("select id from term where description='Sales definition'", String.class);
        http.perform(put("/v1/terms/" + sales).header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Sales order\",\"aliases\":[\"SO\"]}"))
            .andExpect(status().isOk());
        for (String keyword : List.of("Sales order", "SO")) {
            assertThat(search.search("glossary", keyword, Set.of(SemanticEntityType.TERM), 10))
                .extracting(document -> document.getId()).contains("term:" + sales);
            http.perform(get("/v1/subjects/glossary/terms").header(HttpHeaders.AUTHORIZATION, auth).param("keyword", keyword))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].id").value(sales));
        }
    }
}
