package com.dati.permission.server.controller;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.AuthenticationService;
import com.dati.mcp.domain.service.ToolResultCache;
import com.dati.permission.domain.service.DataGrantService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.repository.dao.UserDataGrantDAO;
import com.dati.permission.repository.po.UserDataGrantPO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DataGrantController.class)
@Import(DataGrantService.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("DataGrantController tests")
class DataGrantControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PermissionService permissionService;

    @MockitoBean
    private UserDataGrantDAO userDataGrantDAO;

    @MockitoBean
    private ToolResultCache toolResultCache;

    @MockitoBean
    private AuthenticationService authenticationService;

    @BeforeEach
    void setUp() {
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(user(UserRole.ADMIN)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void adminCanCreateGrantAndEvictMetricResultsAfterSave(boolean hasOtherValue) throws Exception {
        when(userDataGrantDAO.findByUserIdAndGrantKeyAndDataSourceId("u1", "line", "ds-1"))
                .thenReturn(hasOtherValue ? List.of(grant("g2", "u1", "line", "L2")) : List.of());
        when(userDataGrantDAO.save(any())).thenReturn(grant("g1", "u1", "line", "L1"));

        mockMvc.perform(post("/v1/data-grants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"user_id":"u1","data_source_id":"ds-1","grant_key":"line","grant_value":"L1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("g1"));

        var order = inOrder(permissionService, userDataGrantDAO, toolResultCache);
        order.verify(permissionService).requireAdmin();
        order.verify(userDataGrantDAO).findByUserIdAndGrantKeyAndDataSourceId("u1", "line", "ds-1");
        order.verify(userDataGrantDAO).save(argThat(po -> "u1".equals(po.getUserId())
                && "ds-1".equals(po.getDataSourceId()) && "line".equals(po.getGrantKey())
                && "L1".equals(po.getGrantValue())));
        order.verify(toolResultCache).evictMetricResults();
    }

    @Test
    void duplicateGrantReturnsExistingId() throws Exception {
        when(userDataGrantDAO.findByUserIdAndGrantKeyAndDataSourceId("u1", "line", "ds-1"))
                .thenReturn(List.of(grant("g1", "u1", "line", "L1")));

        mockMvc.perform(post("/v1/data-grants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"user_id":"u1","data_source_id":"ds-1","grant_key":"line","grant_value":"L1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("g1"));
        verify(permissionService).requireAdmin();
        verify(userDataGrantDAO, never()).save(any());
        verifyNoInteractions(toolResultCache);
    }

    @Test
    void deleteEvictsMetricResultsAfterRemovingGrant() throws Exception {
        mockMvc.perform(delete("/v1/data-grants/g1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test"))
                .andExpect(status().isOk());

        var order = inOrder(permissionService, userDataGrantDAO, toolResultCache);
        order.verify(permissionService).requireAdmin();
        order.verify(userDataGrantDAO).deleteById("g1");
        order.verify(toolResultCache).evictMetricResults();
    }

    @Test
    void listUsesBothFiltersForLookupAndAppliesSingleFiltersInMemory() throws Exception {
        var first = grant("g1", "u1", "line", "L1");
        when(userDataGrantDAO.findByUserIdAndGrantKey("u1", "line")).thenReturn(List.of(first));
        when(userDataGrantDAO.findAll()).thenReturn(List.of(first, grant("g2", "u2", "region", "R1")));

        mockMvc.perform(get("/v1/data-grants").param("user_id", "u1").param("grant_key", "line")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value("g1"))
                .andExpect(jsonPath("$[0].user_id").value("u1"))
                .andExpect(jsonPath("$[0].data_source_id").value("ds-1"))
                .andExpect(jsonPath("$[0].grant_key").value("line"))
                .andExpect(jsonPath("$[0].grant_value").value("L1"));
        verify(permissionService).requireAdmin();
        verify(userDataGrantDAO).findByUserIdAndGrantKey("u1", "line");
        mockMvc.perform(get("/v1/data-grants").param("user_id", "u1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value("g1"));
        mockMvc.perform(get("/v1/data-grants").param("grant_key", "region")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value("g2"));
        verifyNoInteractions(toolResultCache);
    }

    @Test
    void nonAdminIsDenied() throws Exception {
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(user(UserRole.USER)));

        mockMvc.perform(get("/v1/data-grants").header(HttpHeaders.AUTHORIZATION, "Bearer test"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
        mockMvc.perform(post("/v1/data-grants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"user_id":"u1","data_source_id":"ds-1","grant_key":"line","grant_value":"L1"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
        mockMvc.perform(delete("/v1/data-grants/g1").header(HttpHeaders.AUTHORIZATION, "Bearer test"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
        verifyNoInteractions(userDataGrantDAO, toolResultCache);
    }

    private static UserDataGrantPO grant(String id, String userId, String key, String value) {
        UserDataGrantPO po = new UserDataGrantPO();
        po.setId(id);
        po.setUserId(userId);
        po.setDataSourceId("ds-1");
        po.setGrantKey(key);
        po.setGrantValue(value);
        return po;
    }

    private static User user(UserRole role) {
        User user = new User();
        user.setId("user-id");
        user.setName("user");
        user.setRole(role);
        return user;
    }
}
