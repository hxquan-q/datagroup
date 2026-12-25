package com.dati;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:data-source-access;MODE=MySQL;DB_CLOSE_DELAY=-1"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class DataSourceAccessHttpTest {

    @Autowired private MockMvc http;
    @Autowired private UserRepository users;
    @Autowired private ApiKeyService keys;

    private static String userKey;
    private static String adminKey;

    @BeforeEach
    void setUp() {
        if (userKey == null) {
            userKey = key("data-source-user", UserRole.USER);
            adminKey = key("data-source-admin", UserRole.ADMIN);
        }
    }

    private String key(String login, UserRole role) {
        var user = new User();
        user.setName(login);
        user.setDisplayName(login);
        user.setRole(role);
        var saved = users.save(UserMapper.toUserPO(user, "unused"));
        return "Bearer " + keys.create(saved.getId(), "data source access test", null).plaintext();
    }

    @Test
    void disallowedConnectionParameterReturnsDs024WithoutItsValue() throws Exception {
        http.perform(post("/v1/data-sources/test-connection")
                        .header(HttpHeaders.AUTHORIZATION, adminKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"type":"MYSQL","jdbc_url":"jdbc:mysql://db.example:3306/app?allowLoadLocalInfile=true","username":"reader"}
                            """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DS024"))
                .andExpect(jsonPath("$.message", containsString("allowLoadLocalInfile")))
                .andExpect(jsonPath("$.message", not(containsString("true"))));
    }

    @Test
    void connectionProbeCreateAndUpdateRequireAnAdministrator() throws Exception {
        http.perform(post("/v1/data-sources/test-connection")
                        .header(HttpHeaders.AUTHORIZATION, userKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"type":"MYSQL","jdbc_url":"jdbc:mysql://db.example:3306/app","username":"reader"}
                            """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));

        http.perform(post("/v1/data-sources")
                        .header(HttpHeaders.AUTHORIZATION, userKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"name":"Denied source","type":"MYSQL","jdbc_url":"jdbc:mysql://db.example:3306/app","username":"reader"}
                            """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));

        http.perform(put("/v1/data-sources/{id}", "missing-source")
                        .header(HttpHeaders.AUTHORIZATION, userKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Renamed\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
    }
}
