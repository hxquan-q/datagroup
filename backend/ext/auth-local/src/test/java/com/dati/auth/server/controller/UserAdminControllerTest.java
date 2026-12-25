package com.dati.auth.server.controller;

import com.dati.auth.authentication.User;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.po.UserPO;
import com.dati.base.RequestContext;
import com.dati.permission.domain.service.PermissionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(UserAdminController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("UserAdminController tests")
class UserAdminControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private BCryptPasswordEncoder passwordEncoder;

    @MockitoBean
    private PermissionService permissionService;

    @BeforeEach
    void setUp() {
        User user = new User();
        user.setId("admin-1");
        user.setName("admin");
        RequestContext.setUser(user);
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    void adminCreatesUser() throws Exception {
        when(permissionService.isAdmin(any(User.class))).thenReturn(true);
        when(userRepository.findByName("operator")).thenReturn(Optional.empty());
        when(passwordEncoder.encode("secret123")).thenReturn("hash");
        UserPO saved = new UserPO();
        saved.setId("u-new");
        when(userRepository.save(any())).thenReturn(saved);

        mockMvc.perform(post("/v1/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"operator","display_name":"Line Operator","password":"secret123"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("u-new"));
    }

    @Test
    void nonAdminIsDenied() throws Exception {
        when(permissionService.isAdmin(any(User.class))).thenReturn(false);

        mockMvc.perform(post("/v1/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"x","password":"secret123"}
                                """))
                .andExpect(status().isForbidden());
    }

    @Test
    void duplicateNameRejected() throws Exception {
        when(permissionService.isAdmin(any(User.class))).thenReturn(true);
        when(userRepository.findByName("operator")).thenReturn(Optional.of(new UserPO()));

        mockMvc.perform(post("/v1/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"operator","password":"secret123"}
                                """))
                .andExpect(status().isBadRequest());
    }
}
