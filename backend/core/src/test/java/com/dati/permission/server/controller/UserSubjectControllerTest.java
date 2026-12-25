package com.dati.permission.server.controller;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.AuthenticationService;
import com.dati.permission.domain.service.AclService;
import com.dati.permission.server.pojo.UserSubjectSourceVO;
import com.dati.permission.server.pojo.UserSubjectVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(UserSubjectController.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("UserSubjectController integration tests")
class UserSubjectControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AclService aclService;

    @MockitoBean
    private AuthenticationService authenticationService;

    @BeforeEach
    void setUp() {
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(user(UserRole.ADMIN)));
    }

    @Test
    void listReturnsSubjectsWithSources() throws Exception {
        UserSubjectSourceVO personal = new UserSubjectSourceVO();
        personal.setPrincipalType("USER");
        personal.setPrincipalId("u-1");
        personal.setPrincipalName("Bob");
        UserSubjectSourceVO group = new UserSubjectSourceVO();
        group.setPrincipalType("GROUP");
        group.setPrincipalId("g-1");
        group.setPrincipalName("质量部");
        UserSubjectVO subject = new UserSubjectVO();
        subject.setSubjectId("sub-1");
        subject.setSubjectName("质量管理");
        subject.setSources(List.of(personal, group));
        when(aclService.listUserSubjects("u-1")).thenReturn(List.of(subject));

        mockMvc.perform(get("/v1/users/u-1/subjects").header(HttpHeaders.AUTHORIZATION, "Bearer test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].subject_id").value("sub-1"))
                .andExpect(jsonPath("$[0].subject_name").value("质量管理"))
                .andExpect(jsonPath("$[0].sources[0].principal_type").value("USER"))
                .andExpect(jsonPath("$[0].sources[0].principal_id").value("u-1"))
                .andExpect(jsonPath("$[0].sources[0].principal_name").value("Bob"))
                .andExpect(jsonPath("$[0].sources[1].principal_type").value("GROUP"))
                .andExpect(jsonPath("$[0].sources[1].principal_name").value("质量部"));
        verify(aclService).listUserSubjects("u-1");
    }

    @Test
    void regularUserIsRejected() throws Exception {
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(user(UserRole.USER)));

        mockMvc.perform(get("/v1/users/u-1/subjects").header(HttpHeaders.AUTHORIZATION, "Bearer test"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
        verify(aclService, never()).listUserSubjects("u-1");
    }

    private static User user(UserRole role) {
        User user = new User();
        user.setId("user-id");
        user.setName("user");
        user.setRole(role);
        return user;
    }
}
