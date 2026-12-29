package com.dati.auth.server.controller;

import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.domain.service.UserAccountService;
import com.dati.auth.server.pojo.CreateUserRequest;
import com.dati.auth.server.pojo.UpdateUserRequest;
import com.dati.auth.server.pojo.UserAccountVO;
import com.dati.auth.server.pojo.UserDepartmentCountVO;
import com.dati.auth.server.pojo.UserGroupBriefVO;
import com.dati.base.pojo.PageResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(UserAdminController.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("UserAdminController tests")
class UserAdminControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserAccountService userAccountService;

    @Test
    @DisplayName("Create forwards the request and returns the new user id")
    void adminCreatesUser() throws Exception {
        when(userAccountService.createUser(any())).thenReturn("u-new");

        mockMvc.perform(post("/v1/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"operator","display_name":"Line Operator","password":"secret123",
                                 "role":"USER","org":"acme","dept":"platform","group_ids":["g-1"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("u-new"));

        ArgumentCaptor<CreateUserRequest> request = ArgumentCaptor.forClass(CreateUserRequest.class);
        verify(userAccountService).createUser(request.capture());
        assertThat(request.getValue().getName()).isEqualTo("operator");
        assertThat(request.getValue().getDisplayName()).isEqualTo("Line Operator");
        assertThat(request.getValue().getPassword()).isEqualTo("secret123");
        assertThat(request.getValue().getRole()).isEqualTo(UserRole.USER);
        assertThat(request.getValue().getOrg()).isEqualTo("acme");
        assertThat(request.getValue().getDept()).isEqualTo("platform");
        assertThat(request.getValue().getGroupIds()).containsExactly("g-1");
    }

    @Test
    @DisplayName("Create rejects a blank login name")
    void createRejectsBlankName() throws Exception {
        mockMvc.perform(post("/v1/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"  ","password":"secret123"}
                                """))
                .andExpect(status().isBadRequest());

        verify(userAccountService, never()).createUser(any());
    }

    @Test
    @DisplayName("List forwards filters and pagination and returns account rows")
    void listForwardsFilters() throws Exception {
        UserGroupBriefVO group = new UserGroupBriefVO();
        group.setId("g-1");
        group.setName("质量部");
        UserAccountVO vo = new UserAccountVO();
        vo.setId("u-1");
        vo.setName("alice");
        vo.setDisplayName("Alice");
        vo.setRole(UserRole.USER);
        vo.setStatus(UserStatus.ACTIVE);
        vo.setOrg("acme");
        vo.setDept("platform");
        vo.setGroups(List.of(group));
        PageResponse<UserAccountVO> page = PageResponse.of(
                new org.springframework.data.domain.PageImpl<>(List.of(vo),
                        org.springframework.data.domain.PageRequest.of(0, 20), 1));
        when(userAccountService.listUsers(any(), eq("ali"), eq(UserRole.USER), eq(UserStatus.ACTIVE),
                eq("g-1"), eq("acme"), eq("platform"), eq(false), eq(false))).thenReturn(page);

        mockMvc.perform(get("/v1/users")
                        .param("keyword", "ali")
                        .param("role", "USER")
                        .param("status", "ACTIVE")
                        .param("group_id", "g-1")
                        .param("org", "acme")
                        .param("dept", "platform")
                        .param("page", "1")
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("u-1"))
                .andExpect(jsonPath("$.data[0].name").value("alice"))
                .andExpect(jsonPath("$.data[0].display_name").value("Alice"))
                .andExpect(jsonPath("$.data[0].role").value("USER"))
                .andExpect(jsonPath("$.data[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.data[0].org").value("acme"))
                .andExpect(jsonPath("$.data[0].dept").value("platform"))
                .andExpect(jsonPath("$.data[0].groups[0].id").value("g-1"))
                .andExpect(jsonPath("$.data[0].groups[0].name").value("质量部"))
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    @DisplayName("List forwards unassigned flags and composes them with org")
    void listForwardsUnassignedFlags() throws Exception {
        when(userAccountService.listUsers(any(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq(true), eq(true))).thenReturn(PageResponse.of(new org.springframework.data.domain.PageImpl<>(
                        List.of(), org.springframework.data.domain.PageRequest.of(0, 20), 0)));
        mockMvc.perform(get("/v1/users")
                        .param("unassigned_org", "true")
                        .param("unassigned_dept", "true")
                        .param("page", "1")
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        verify(userAccountService).listUsers(any(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq(true), eq(true));

        when(userAccountService.listUsers(any(), isNull(), isNull(), isNull(), isNull(), eq("acme"), isNull(),
                eq(false), eq(true))).thenReturn(PageResponse.of(new org.springframework.data.domain.PageImpl<>(
                        List.of(), org.springframework.data.domain.PageRequest.of(0, 10), 0)));
        mockMvc.perform(get("/v1/users")
                        .param("org", "acme")
                        .param("unassigned_dept", "true"))
                .andExpect(status().isOk());
        verify(userAccountService).listUsers(any(), isNull(), isNull(), isNull(), isNull(), eq("acme"), isNull(),
                eq(false), eq(true));
    }

    @Test
    @DisplayName("Department tree returns org, dept and user_count rows in service order")
    void departmentTreeReturnsOrgDeptAndUserCount() throws Exception {
        when(userAccountService.departmentTree()).thenReturn(List.of(
                new UserDepartmentCountVO("acme", "platform", 3L),
                new UserDepartmentCountVO("acme", null, 1L),
                new UserDepartmentCountVO(null, null, 2L)));

        mockMvc.perform(get("/v1/users/department-tree"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].org").value("acme"))
                .andExpect(jsonPath("$[0].dept").value("platform"))
                .andExpect(jsonPath("$[0].user_count").value(3))
                .andExpect(jsonPath("$[1].org").value("acme"))
                .andExpect(jsonPath("$[1].dept").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$[1].user_count").value(1))
                .andExpect(jsonPath("$[2].org").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$[2].dept").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$[2].user_count").value(2));
        verify(userAccountService).departmentTree();
    }

    @Test
    @DisplayName("Update forwards editable fields and ignores a login name in the body")
    void updateForwardsEditableFields() throws Exception {
        mockMvc.perform(put("/v1/users/u-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"hacked","display_name":"Renamed","role":"ADMIN",
                                 "org":"beta","dept":"sales","group_ids":["g-2"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("u-1"));

        ArgumentCaptor<UpdateUserRequest> request = ArgumentCaptor.forClass(UpdateUserRequest.class);
        verify(userAccountService).updateUser(eq("u-1"), request.capture());
        assertThat(request.getValue().getDisplayName()).isEqualTo("Renamed");
        assertThat(request.getValue().getRole()).isEqualTo(UserRole.ADMIN);
        assertThat(request.getValue().getOrg()).isEqualTo("beta");
        assertThat(request.getValue().getDept()).isEqualTo("sales");
        assertThat(request.getValue().getGroupIds()).containsExactly("g-2");
    }

    @Test
    @DisplayName("Status change forwards the requested status")
    void changeStatusForwardsStatus() throws Exception {
        mockMvc.perform(put("/v1/users/u-1/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status":"DISABLED"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("u-1"));

        verify(userAccountService).changeStatus("u-1", UserStatus.DISABLED);
    }

    @Test
    @DisplayName("Password reset forwards the new password")
    void resetPasswordForwardsPassword() throws Exception {
        mockMvc.perform(put("/v1/users/u-1/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"password":"ResetPass123"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("u-1"));

        verify(userAccountService).resetPassword("u-1", "ResetPass123");
    }

    @Test
    @DisplayName("Status change rejects a missing status")
    void changeStatusRejectsMissingStatus() throws Exception {
        mockMvc.perform(put("/v1/users/u-1/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        verify(userAccountService, never()).changeStatus(any(), any());
    }
}
