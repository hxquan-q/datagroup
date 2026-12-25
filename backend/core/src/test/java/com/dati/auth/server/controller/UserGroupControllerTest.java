package com.dati.auth.server.controller;

import com.dati.auth.domain.service.UserGroupAdminService;
import com.dati.auth.server.pojo.UserBriefVO;
import com.dati.auth.server.pojo.UserGroupVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(UserGroupController.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("UserGroupController integration tests")
class UserGroupControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserGroupAdminService userGroupAdminService;

    @Test
    void listReturnsGroupsWithBuiltInGroupFirst() throws Exception {
        UserGroupVO builtIn = new UserGroupVO();
        builtIn.setId("ALL_USERS");
        builtIn.setName("ALL_USERS");
        builtIn.setMemberCount(10);
        builtIn.setBuiltIn(true);
        UserGroupVO group = new UserGroupVO();
        group.setId("g-1");
        group.setName("质量部");
        group.setDescription("负责质量");
        group.setMemberCount(3);
        when(userGroupAdminService.listGroups("质")).thenReturn(List.of(builtIn, group));

        mockMvc.perform(get("/v1/user-groups").param("keyword", "质"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("ALL_USERS"))
                .andExpect(jsonPath("$[0].built_in").value(true))
                .andExpect(jsonPath("$[0].member_count").value(10))
                .andExpect(jsonPath("$[1].id").value("g-1"))
                .andExpect(jsonPath("$[1].name").value("质量部"))
                .andExpect(jsonPath("$[1].description").value("负责质量"))
                .andExpect(jsonPath("$[1].member_count").value(3))
                .andExpect(jsonPath("$[1].built_in").value(false));
    }

    @Test
    void createReturnsId() throws Exception {
        when(userGroupAdminService.createGroup("质量部", "负责质量")).thenReturn("g-1");

        mockMvc.perform(post("/v1/user-groups")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"质量部","description":"负责质量"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("g-1"));
    }

    @Test
    void createRejectsBlankOrOverlongName() throws Exception {
        mockMvc.perform(post("/v1/user-groups")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":" "}
                                """))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/v1/user-groups")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + "a".repeat(65) + "\"}"))
                .andExpect(status().isBadRequest());
        verify(userGroupAdminService, never()).createGroup(any(), any());
    }

    @Test
    void updateReturnsId() throws Exception {
        doNothing().when(userGroupAdminService).updateGroup("g-1", "质量二部", null);

        mockMvc.perform(put("/v1/user-groups/g-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"质量二部"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("g-1"));
        verify(userGroupAdminService).updateGroup("g-1", "质量二部", null);
    }

    @Test
    void deleteReturnsId() throws Exception {
        doNothing().when(userGroupAdminService).deleteGroup("g-1");

        mockMvc.perform(delete("/v1/user-groups/g-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("g-1"));
    }

    @Test
    void listMembersReturnsUserBriefs() throws Exception {
        UserBriefVO member = new UserBriefVO();
        member.setId("u-1");
        member.setName("alice");
        member.setDisplayName("Alice");
        when(userGroupAdminService.listMembers("g-1")).thenReturn(List.of(member));

        mockMvc.perform(get("/v1/user-groups/g-1/members"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("u-1"))
                .andExpect(jsonPath("$[0].name").value("alice"))
                .andExpect(jsonPath("$[0].display_name").value("Alice"));
    }

    @Test
    void addMembersReturnsGroupId() throws Exception {
        doNothing().when(userGroupAdminService).addMembers(eq("g-1"), eq(List.of("u-1", "u-2")));

        mockMvc.perform(post("/v1/user-groups/g-1/members")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"user_ids":["u-1","u-2"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("g-1"));
        verify(userGroupAdminService).addMembers("g-1", List.of("u-1", "u-2"));
    }

    @Test
    void addMembersRejectsEmptyList() throws Exception {
        mockMvc.perform(post("/v1/user-groups/g-1/members")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"user_ids":[]}
                                """))
                .andExpect(status().isBadRequest());
        verify(userGroupAdminService, never()).addMembers(any(), any());
    }

    @Test
    void removeMemberReturnsGroupId() throws Exception {
        doNothing().when(userGroupAdminService).removeMember("g-1", "u-1");

        mockMvc.perform(delete("/v1/user-groups/g-1/members/u-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("g-1"));
    }
}
