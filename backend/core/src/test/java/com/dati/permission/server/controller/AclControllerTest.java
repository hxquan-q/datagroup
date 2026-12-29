package com.dati.permission.server.controller;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.AuthenticationService;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceAcl;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.AclService;
import com.dati.permission.server.pojo.BatchGrantResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AclController.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("AclController integration tests")
class AclControllerTest {

    private static final Instant GRANTED_AT = Instant.parse("2026-12-20T08:00:00Z");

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
    void grantReturnsId() throws Exception {
        when(aclService.grant(ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u2")).thenReturn("acl-1");
        mockMvc.perform(post("/v1/acls/SUBJECT/sub-1")
                        .header("Authorization", "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"principal_type":"USER","principal_id":"u2"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("acl-1"));
        verify(aclService).grant(ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u2");
    }

    @Test
    void grantRejectsUnknownResourceType() throws Exception {
        mockMvc.perform(post("/v1/acls/TEAM/sub-1")
                        .header("Authorization", "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"principal_type":"USER","principal_id":"u2"}
                                """))
                .andExpect(status().isBadRequest());
        verify(aclService, never()).grant(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void grantRejectsUnknownPrincipalType() throws Exception {
        mockMvc.perform(post("/v1/acls/SUBJECT/sub-1")
                        .header("Authorization", "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"principal_type":"TEAM","principal_id":"t1"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void grantRejectsBlankPrincipalId() throws Exception {
        mockMvc.perform(post("/v1/acls/SUBJECT/sub-1")
                        .header("Authorization", "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"principal_type":"USER","principal_id":" "}
                                """))
                .andExpect(status().isBadRequest());
        verify(aclService, never()).grant(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void grantAllowsPublicGroupPrincipal() throws Exception {
        when(aclService.grant(ResourceType.SUBJECT, "sub-1", PrincipalType.GROUP, "ALL_USERS")).thenReturn("acl-9");
        mockMvc.perform(post("/v1/acls/SUBJECT/sub-1")
                        .header("Authorization", "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"principal_type":"GROUP","principal_id":"ALL_USERS"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("acl-9"));
    }

    @Test
    void revokeReturnsId() throws Exception {
        doNothing().when(aclService).revoke(ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u2");
        mockMvc.perform(delete("/v1/acls/SUBJECT/sub-1/USER/u2").header("Authorization", "Bearer test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("sub-1"));
    }

    @Test
    void revokeRejectsUnknownPrincipalType() throws Exception {
        mockMvc.perform(delete("/v1/acls/SUBJECT/sub-1/TEAM/t1").header("Authorization", "Bearer test"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void listReturnsEntriesWithPrincipalAndGrantorDetails() throws Exception {
        ResourceAcl acl = new ResourceAcl();
        acl.setId("acl-1");
        acl.setPrincipalType(PrincipalType.USER);
        acl.setPrincipalId("u2");
        acl.setPrincipalName("Bob");
        acl.setLoginName("bob");
        acl.setPermission(Permission.VIEW);
        acl.setCreatedBy("admin-1");
        acl.setCreatedByName("管理员");
        acl.setCreatedAt(GRANTED_AT);
        ResourceAcl groupAcl = new ResourceAcl();
        groupAcl.setId("acl-2");
        groupAcl.setPrincipalType(PrincipalType.GROUP);
        groupAcl.setPrincipalId("g-1");
        groupAcl.setPrincipalName("质量部");
        groupAcl.setMemberCount(3);
        groupAcl.setPermission(Permission.VIEW);
        groupAcl.setCreatedBy("admin-1");
        groupAcl.setCreatedByName("管理员");
        groupAcl.setCreatedAt(GRANTED_AT);
        when(aclService.list(ResourceType.SUBJECT, "sub-1")).thenReturn(List.of(acl, groupAcl));

        mockMvc.perform(get("/v1/acls/SUBJECT/sub-1").header("Authorization", "Bearer test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].principal_type").value("USER"))
                .andExpect(jsonPath("$[0].principal_id").value("u2"))
                .andExpect(jsonPath("$[0].principal_name").value("Bob"))
                .andExpect(jsonPath("$[0].login_name").value("bob"))
                .andExpect(jsonPath("$[0].member_count").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$[0].permission").value("VIEW"))
                .andExpect(jsonPath("$[0].created_by").value("admin-1"))
                .andExpect(jsonPath("$[0].created_by_name").value("管理员"))
                .andExpect(jsonPath("$[0].created_at").exists())
                .andExpect(jsonPath("$[1].principal_name").value("质量部"))
                .andExpect(jsonPath("$[1].member_count").value(3));
    }

    @Test
    void listByPrincipalReturnsSubjectGrants() throws Exception {
        ResourceAcl acl = new ResourceAcl();
        acl.setId("acl-1");
        acl.setResourceId("sub-1");
        acl.setResourceName("质量管理");
        acl.setPermission(Permission.VIEW);
        acl.setCreatedBy("admin-1");
        acl.setCreatedByName("管理员");
        acl.setCreatedAt(GRANTED_AT);
        when(aclService.listByPrincipal(PrincipalType.GROUP, PrincipalType.ALL_USERS)).thenReturn(List.of(acl));

        mockMvc.perform(get("/v1/acls")
                        .param("principal_type", "GROUP")
                        .param("principal_id", "ALL_USERS")
                        .header("Authorization", "Bearer test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("acl-1"))
                .andExpect(jsonPath("$[0].resource_id").value("sub-1"))
                .andExpect(jsonPath("$[0].resource_name").value("质量管理"))
                .andExpect(jsonPath("$[0].permission").value("VIEW"))
                .andExpect(jsonPath("$[0].created_by_name").value("管理员"))
                .andExpect(jsonPath("$[0].created_at").exists());
    }

    @Test
    void listByPrincipalRequiresBothParameters() throws Exception {
        mockMvc.perform(get("/v1/acls").param("principal_type", "GROUP").header("Authorization", "Bearer test"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/v1/acls").param("principal_id", "ALL_USERS").header("Authorization", "Bearer test"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void grantPropagatesNonSubjectTypeValidation() throws Exception {
        when(aclService.grant(ResourceType.DATA_SOURCE, "ds-1", PrincipalType.USER, "u2"))
                .thenThrow(new DatiException(ErrorCode.INVALID_PARAMETER, "type"));

        mockMvc.perform(post("/v1/acls/DATA_SOURCE/ds-1")
                        .header("Authorization", "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"principal_type":"USER","principal_id":"u2"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));
    }

    @Test
    void regularUserIsRejectedFromEveryEndpoint() throws Exception {
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(user(UserRole.USER)));

        mockMvc.perform(post("/v1/acls/SUBJECT/sub-1")
                        .header("Authorization", "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"principal_type":"USER","principal_id":"u2"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
        mockMvc.perform(delete("/v1/acls/SUBJECT/sub-1/USER/u2").header("Authorization", "Bearer test"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
        mockMvc.perform(get("/v1/acls/SUBJECT/sub-1").header("Authorization", "Bearer test"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
        mockMvc.perform(get("/v1/acls")
                        .param("principal_type", "GROUP")
                        .param("principal_id", "ALL_USERS")
                        .header("Authorization", "Bearer test"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));

        verify(aclService, never()).grant(eq(ResourceType.SUBJECT), eq("sub-1"),
                eq(PrincipalType.USER), eq("u2"));
        verify(aclService, never()).revoke(eq(ResourceType.SUBJECT), eq("sub-1"),
                eq(PrincipalType.USER), eq("u2"));
        verify(aclService, never()).list(eq(ResourceType.SUBJECT), eq("sub-1"));
        verify(aclService, never()).listByPrincipal(PrincipalType.GROUP, PrincipalType.ALL_USERS);

        mockMvc.perform(post("/v1/acls/batch")
                        .header("Authorization", "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"resource_type":"SUBJECT","principal_type":"USER","principal_id":"u2",
                                 "grant_subject_ids":["sub-1"]}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
        verify(aclService, never()).batchGrants(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Batch grants return granted and revoked counts directly")
    void batchGrantsReturnsCounts() throws Exception {
        when(aclService.batchGrants(ResourceType.SUBJECT, PrincipalType.USER, "u2",
                List.of("s1", "s2"), List.of("s3"))).thenReturn(new BatchGrantResponse(2, 1));

        mockMvc.perform(post("/v1/acls/batch")
                        .header("Authorization", "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"resource_type":"SUBJECT","principal_type":"USER","principal_id":"u2",
                                 "grant_subject_ids":["s1","s2"],"revoke_subject_ids":["s3"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.granted").value(2))
                .andExpect(jsonPath("$.revoked").value(1))
                .andExpect(jsonPath("$.id").doesNotExist());

        verify(aclService).batchGrants(ResourceType.SUBJECT, PrincipalType.USER, "u2",
                List.of("s1", "s2"), List.of("s3"));
    }

    @Test
    @DisplayName("Batch grants default omitted subject lists to empty lists")
    void batchGrantsDefaultOmittedListsToEmpty() throws Exception {
        when(aclService.batchGrants(ResourceType.SUBJECT, PrincipalType.GROUP, "ALL_USERS",
                List.of(), List.of())).thenReturn(new BatchGrantResponse(0, 0));

        mockMvc.perform(post("/v1/acls/batch")
                        .header("Authorization", "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"resource_type":"SUBJECT","principal_type":"GROUP","principal_id":"ALL_USERS"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.granted").value(0))
                .andExpect(jsonPath("$.revoked").value(0));
    }

    @Test
    @DisplayName("Batch grants reject invalid bean validation fields with 400 before calling the service")
    void batchGrantsRejectInvalidRequestFields() throws Exception {
        String tooManyIds = IntStream.range(0, 501)
                .mapToObj(i -> "\"s" + i + "\"")
                .collect(Collectors.joining(",", "[", "]"));
        List<String> invalidBodies = List.of(
                "{\"principal_type\":\"USER\",\"principal_id\":\"u2\"}",
                "{\"resource_type\":\"SUBJECT\",\"principal_id\":\"u2\"}",
                "{\"resource_type\":\"SUBJECT\",\"principal_type\":\"USER\"}",
                "{\"resource_type\":\"SUBJECT\",\"principal_type\":\"USER\",\"principal_id\":\" \"}",
                "{\"resource_type\":\"SUBJECT\",\"principal_type\":\"TEAM\",\"principal_id\":\"u2\"}",
                "{\"resource_type\":\"SUBJECT\",\"principal_type\":\"USER\",\"principal_id\":\"u2\","
                        + "\"grant_subject_ids\":" + tooManyIds + "}",
                "{\"resource_type\":\"SUBJECT\",\"principal_type\":\"USER\",\"principal_id\":\"u2\","
                        + "\"revoke_subject_ids\":" + tooManyIds + "}");

        for (String body : invalidBodies) {
            mockMvc.perform(post("/v1/acls/batch")
                            .header("Authorization", "Bearer test")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest());
        }
        verify(aclService, never()).batchGrants(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Batch grants propagate overlap, non-subject type and missing subject errors")
    void batchGrantsPropagateServiceErrors() throws Exception {
        when(aclService.batchGrants(eq(ResourceType.SUBJECT), eq(PrincipalType.USER), eq("u2"), any(), any()))
                .thenThrow(new DatiException(ErrorCode.INVALID_PARAMETER, "overlap"));
        mockMvc.perform(post("/v1/acls/batch")
                        .header("Authorization", "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"resource_type":"SUBJECT","principal_type":"USER","principal_id":"u2",
                                 "grant_subject_ids":["s1"],"revoke_subject_ids":["s1"]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));

        when(aclService.batchGrants(eq(ResourceType.DATA_SOURCE), eq(PrincipalType.USER), eq("u2"), any(), any()))
                .thenThrow(new DatiException(ErrorCode.INVALID_PARAMETER, "type"));
        mockMvc.perform(post("/v1/acls/batch")
                        .header("Authorization", "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"resource_type":"DATA_SOURCE","principal_type":"USER","principal_id":"u2",
                                 "grant_subject_ids":["ds-1"]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));

        when(aclService.batchGrants(eq(ResourceType.SUBJECT), eq(PrincipalType.USER), eq("u2"), any(), any()))
                .thenThrow(new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, "missing"));
        mockMvc.perform(post("/v1/acls/batch")
                        .header("Authorization", "Bearer test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"resource_type":"SUBJECT","principal_type":"USER","principal_id":"u2",
                                 "grant_subject_ids":["missing"]}
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SM001"));
    }

    private static User user(UserRole role) {
        User user = new User();
        user.setId("user-id");
        user.setName("user");
        user.setRole(role);
        return user;
    }
}
