package com.dati.permission.server.controller;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.repository.dao.UserDataGrantDAO;
import com.dati.permission.repository.po.UserDataGrantPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import com.dati.mcp.domain.service.ToolResultCache;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DataGrantController.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("DataGrantController tests")
class DataGrantControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserDataGrantDAO userDataGrantDAO;

    @MockitoBean
    private PermissionService permissionService;

    @MockitoBean
    private ToolResultCache toolResultCache;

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
    void adminCanCreateGrant() throws Exception {
        when(permissionService.isAdmin(any(User.class))).thenReturn(true);
        when(userDataGrantDAO.findByUserIdAndGrantKeyAndDataSourceId("u1", "line", "ds-1")).thenReturn(List.of());
        UserDataGrantPO saved = new UserDataGrantPO();
        saved.setId("g1");
        saved.setUserId("u1");
        saved.setDataSourceId("ds-1");
        saved.setGrantKey("line");
        saved.setGrantValue("L1");
        when(userDataGrantDAO.save(any())).thenReturn(saved);

        mockMvc.perform(post("/v1/data-grants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"user_id":"u1","data_source_id":"ds-1","grant_key":"line","grant_value":"L1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("g1"));
    }

    @Test
    void duplicateGrantReturnsExistingId() throws Exception {
        when(permissionService.isAdmin(any(User.class))).thenReturn(true);
        UserDataGrantPO existing = new UserDataGrantPO();
        existing.setId("g1");
        existing.setUserId("u1");
        existing.setDataSourceId("ds-1");
        existing.setGrantKey("line");
        existing.setGrantValue("L1");
        when(userDataGrantDAO.findByUserIdAndGrantKeyAndDataSourceId("u1", "line", "ds-1")).thenReturn(List.of(existing));

        mockMvc.perform(post("/v1/data-grants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"user_id":"u1","data_source_id":"ds-1","grant_key":"line","grant_value":"L1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("g1"));
    }

    @Test
    void nonAdminIsDenied() throws Exception {
        when(permissionService.isAdmin(any(User.class))).thenReturn(false);

        mockMvc.perform(get("/v1/data-grants"))
                .andExpect(status().isForbidden());
    }
}
