package com.dati.permission;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.UserPO;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.repository.dao.AdminAuditLogDAO;
import com.dati.permission.repository.po.AdminAuditLogPO;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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
import org.springframework.test.web.servlet.MvcResult;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:user-group-grant;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@DisplayName("User group and subject grant integration tests")
class UserGroupGrantIntegrationTest {

    @Autowired
    private MockMvc http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

    @Autowired
    private ApiKeyService apiKeys;

    @Autowired
    private PermissionService permissions;

    @Autowired
    private AdminAuditLogDAO auditLogs;

    @BeforeEach
    void cleanTables() {
        jdbc.update("delete from admin_audit_log");
        jdbc.update("delete from resource_acl");
        jdbc.update("delete from user_group_member");
        jdbc.update("delete from user_group");
        jdbc.update("delete from subject");
        RequestContext.clear();
    }

    @AfterEach
    void clearRequestContext() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("A group grant applies after adding a member and stops applying after removal")
    void groupGrantTakesEffectImmediatelyAndRemovalRevokesIt() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session member = account(UserRole.USER);
        SubjectRow subject = subject("Subject " + shortId());
        String groupId = createGroup(admin, "质量部-" + shortId());

        assertThat(canAsk(member, subject.id())).isFalse();
        assertThat(subjectIds(member)).doesNotContain(subject.id());

        grantGroup(admin, subject.id(), groupId);
        assertThat(canAsk(member, subject.id())).isFalse();
        assertThat(subjectIds(member)).doesNotContain(subject.id());

        addMembers(admin, groupId, List.of(member.userId()));
        assertThat(canAsk(member, subject.id())).isTrue();
        assertThat(subjectIds(member)).contains(subject.id());

        http.perform(delete("/v1/user-groups/" + groupId + "/members/" + member.userId())
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(groupId));
        assertThat(canAsk(member, subject.id())).isFalse();
        assertThat(subjectIds(member)).doesNotContain(subject.id());
    }

    @Test
    @DisplayName("Group, membership and grant operations each write an audit entry")
    void groupAndGrantOperationsAreAudited() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session member = account(UserRole.USER);
        SubjectRow subject = subject("Subject " + shortId());
        String originalName = "质量部-" + shortId();
        String groupId = createGroup(admin, originalName);
        String renamed = "质量二部-" + shortId();

        http.perform(put("/v1/user-groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + renamed + "\"}"))
                .andExpect(status().isOk());
        addMembers(admin, groupId, List.of(member.userId()));
        grantGroup(admin, subject.id(), groupId);
        http.perform(delete("/v1/user-groups/" + groupId + "/members/" + member.userId())
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk());
        http.perform(delete("/v1/acls/SUBJECT/" + subject.id() + "/GROUP/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk());
        http.perform(delete("/v1/user-groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk());

        List<AdminAuditLogPO> rows = auditLogs.findAll();
        assertThat(rows).hasSize(7);
        for (AdminAuditLogPO row : rows) {
            assertThat(row.getOperatorId()).isEqualTo(admin.userId());
            assertThat(row.getOperatorName()).isEqualTo(admin.login());
            assertThat(row.getClientIp()).isNotBlank();
            assertThat(row.getPeerIp()).isNotBlank();
        }

        AdminAuditLogPO created = single(rows, AuditTargetType.USER_GROUP, AuditAction.CREATE);
        assertThat(created.getTargetId()).isEqualTo(groupId);
        assertThat(created.getTargetKey()).isEqualTo(originalName);
        assertThat(JsonUtils.toMap(created.getNewValue())).containsEntry("name", originalName);

        AdminAuditLogPO updated = single(rows, AuditTargetType.USER_GROUP, AuditAction.UPDATE);
        assertThat(updated.getTargetKey()).isEqualTo(renamed);
        assertThat(JsonUtils.toMap(updated.getOldValue())).containsEntry("name", originalName);
        assertThat(JsonUtils.toMap(updated.getNewValue())).containsEntry("name", renamed);

        AdminAuditLogPO memberAdded = single(rows, AuditTargetType.USER_GROUP_MEMBER, AuditAction.CREATE);
        assertThat(memberAdded.getTargetId()).isEqualTo(groupId);
        assertThat(memberAdded.getTargetKey()).isEqualTo(renamed);
        assertThat(JsonUtils.toMap(memberAdded.getNewValue()))
                .containsEntry("user_id", member.userId())
                .containsEntry("user_name", member.login());

        AdminAuditLogPO memberRemoved = single(rows, AuditTargetType.USER_GROUP_MEMBER, AuditAction.DELETE);
        assertThat(JsonUtils.toMap(memberRemoved.getOldValue()))
                .containsEntry("user_id", member.userId())
                .containsEntry("user_name", member.login());

        AdminAuditLogPO granted = single(rows, AuditTargetType.SUBJECT_GRANT, AuditAction.CREATE);
        assertThat(granted.getTargetId()).isEqualTo(subject.id());
        assertThat(granted.getTargetKey()).isEqualTo(subject.name());
        assertThat(JsonUtils.toMap(granted.getNewValue()))
                .containsEntry("principal_type", "GROUP")
                .containsEntry("principal_id", groupId)
                .containsEntry("permission", "VIEW");

        AdminAuditLogPO revoked = single(rows, AuditTargetType.SUBJECT_GRANT, AuditAction.DELETE);
        assertThat(revoked.getTargetId()).isEqualTo(subject.id());
        assertThat(JsonUtils.toMap(revoked.getOldValue()))
                .containsEntry("principal_type", "GROUP")
                .containsEntry("principal_id", groupId);

        AdminAuditLogPO deleted = single(rows, AuditTargetType.USER_GROUP, AuditAction.DELETE);
        assertThat(JsonUtils.toMap(deleted.getOldValue())).containsEntry("name", renamed);
        for (AdminAuditLogPO row : rows) {
            assertThat(String.join("|", String.valueOf(row.getOldValue()), String.valueOf(row.getNewValue())))
                    .doesNotContain("unused");
        }
    }

    @Test
    @DisplayName("Deleting a group removes its memberships and grants in one operation")
    void deletingGroupRemovesMembershipsAndGrants() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session member = account(UserRole.USER);
        SubjectRow subject = subject("Subject " + shortId());
        String groupId = createGroup(admin, "质量部-" + shortId());
        addMembers(admin, groupId, List.of(member.userId()));
        grantGroup(admin, subject.id(), groupId);
        assertThat(canAsk(member, subject.id())).isTrue();

        http.perform(delete("/v1/user-groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk());

        assertThat(canAsk(member, subject.id())).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from user_group where id = ?", Long.class, groupId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from user_group_member where group_id = ?", Long.class,
                groupId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from resource_acl where principal_type = 'GROUP' " +
                "and principal_id = ?", Long.class, groupId)).isZero();
        http.perform(get("/v1/user-groups").header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value("ALL_USERS"));
        assertThat(single(auditLogs.findAll(), AuditTargetType.USER_GROUP, AuditAction.DELETE).getTargetId())
                .isEqualTo(groupId);
    }

    @Test
    @DisplayName("Renaming a group keeps its grants and updates names shown in grant and user views")
    void renameKeepsGrantsAndViewsUseTheCurrentName() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session member = account(UserRole.USER);
        SubjectRow subject = subject("Subject " + shortId());
        String oldName = "质量部-" + shortId();
        String newName = "质量二部-" + shortId();
        String groupId = createGroup(admin, oldName);
        addMembers(admin, groupId, List.of(member.userId()));
        grantGroup(admin, subject.id(), groupId);

        http.perform(put("/v1/user-groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + newName + "\",\"description\":\"负责质量\"}"))
                .andExpect(status().isOk());

        assertThat(canAsk(member, subject.id())).isTrue();
        http.perform(get("/v1/acls/SUBJECT/" + subject.id())
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].principal_type").value("GROUP"))
                .andExpect(jsonPath("$[0].principal_id").value(groupId))
                .andExpect(jsonPath("$[0].principal_name").value(newName))
                .andExpect(jsonPath("$[0].member_count").value(1))
                .andExpect(jsonPath("$[0].permission").value("VIEW"))
                .andExpect(jsonPath("$[0].created_by").value(admin.userId()))
                .andExpect(jsonPath("$[0].created_by_name").value(admin.displayName()))
                .andExpect(jsonPath("$[0].created_at").exists());
        http.perform(get("/v1/acls")
                        .param("principal_type", "GROUP")
                        .param("principal_id", groupId)
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].resource_id").value(subject.id()))
                .andExpect(jsonPath("$[0].resource_name").value(subject.name()))
                .andExpect(jsonPath("$[0].permission").value("VIEW"))
                .andExpect(jsonPath("$[0].created_by_name").value(admin.displayName()))
                .andExpect(jsonPath("$[0].created_at").exists());
        http.perform(get("/v1/users/" + member.userId() + "/subjects")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].subject_id").value(subject.id()))
                .andExpect(jsonPath("$[0].subject_name").value(subject.name()))
                .andExpect(jsonPath("$[0].sources[0].principal_type").value("GROUP"))
                .andExpect(jsonPath("$[0].sources[0].principal_id").value(groupId))
                .andExpect(jsonPath("$[0].sources[0].principal_name").value(newName));
        http.perform(get("/v1/users/missing-user/subjects")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CM002"));
    }

    @Test
    @DisplayName("User subjects list personal, group and all-users sources once per subject")
    void userSubjectsListEverySource() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session member = account(UserRole.USER);
        SubjectRow subject = subject("Subject " + shortId());
        String groupId = createGroup(admin, "质量部-" + shortId());
        addMembers(admin, groupId, List.of(member.userId()));
        grantGroup(admin, subject.id(), groupId);

        http.perform(post("/v1/acls/SUBJECT/" + subject.id())
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"principal_type\":\"USER\",\"principal_id\":\"" + member.userId() + "\"}"))
                .andExpect(status().isOk());
        http.perform(post("/v1/acls/SUBJECT/" + subject.id())
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"principal_type\":\"GROUP\",\"principal_id\":\"ALL_USERS\"}"))
                .andExpect(status().isOk());

        http.perform(get("/v1/users/" + member.userId() + "/subjects")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].subject_id").value(subject.id()))
                .andExpect(jsonPath("$[0].sources.length()").value(3))
                .andExpect(jsonPath("$[0].sources[0].principal_type").value("USER"))
                .andExpect(jsonPath("$[0].sources[0].principal_id").value(member.userId()))
                .andExpect(jsonPath("$[0].sources[0].principal_name").value(member.displayName()))
                .andExpect(jsonPath("$[0].sources[1].principal_type").value("GROUP"))
                .andExpect(jsonPath("$[0].sources[1].principal_id").value(groupId))
                .andExpect(jsonPath("$[0].sources[2].principal_type").value("GROUP"))
                .andExpect(jsonPath("$[0].sources[2].principal_id").value("ALL_USERS"))
                .andExpect(jsonPath("$[0].sources[2].principal_name").value("ALL_USERS"));
    }

    @Test
    @DisplayName("An all-users grant applies to every account and can be revoked individually")
    void publicGrantAppliesToEveryUserAndCanBeRevoked() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session outsider = account(UserRole.USER);
        SubjectRow subject = subject("Subject " + shortId());

        assertThat(canAsk(outsider, subject.id())).isFalse();
        http.perform(post("/v1/acls/SUBJECT/" + subject.id())
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"principal_type\":\"GROUP\",\"principal_id\":\"ALL_USERS\"}"))
                .andExpect(status().isOk());
        assertThat(canAsk(outsider, subject.id())).isTrue();
        http.perform(get("/v1/acls")
                        .param("principal_type", "GROUP")
                        .param("principal_id", "ALL_USERS")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].resource_id").value(subject.id()));

        http.perform(delete("/v1/acls/SUBJECT/" + subject.id() + "/GROUP/ALL_USERS")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk());
        assertThat(canAsk(outsider, subject.id())).isFalse();
        http.perform(get("/v1/acls")
                        .param("principal_type", "GROUP")
                        .param("principal_id", "ALL_USERS")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @DisplayName("Ordinary users are rejected from every group and grant endpoint")
    void ordinaryUserCannotCallGroupOrGrantEndpoints() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session user = account(UserRole.USER);
        SubjectRow subject = subject("Subject " + shortId());
        String groupId = createGroup(admin, "质量部-" + shortId());

        http.perform(get("/v1/user-groups").header(HttpHeaders.AUTHORIZATION, user.authorization()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(post("/v1/user-groups")
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"hack\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(put("/v1/user-groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"hack\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(delete("/v1/user-groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, user.authorization()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(get("/v1/user-groups/" + groupId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, user.authorization()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(post("/v1/user-groups/" + groupId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"user_ids\":[\"" + user.userId() + "\"]}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(delete("/v1/user-groups/" + groupId + "/members/" + user.userId())
                        .header(HttpHeaders.AUTHORIZATION, user.authorization()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(get("/v1/users/" + user.userId() + "/subjects")
                        .header(HttpHeaders.AUTHORIZATION, user.authorization()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(post("/v1/acls/SUBJECT/" + subject.id())
                        .header(HttpHeaders.AUTHORIZATION, user.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"principal_type\":\"USER\",\"principal_id\":\"" + user.userId() + "\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(delete("/v1/acls/SUBJECT/" + subject.id() + "/USER/" + user.userId())
                        .header(HttpHeaders.AUTHORIZATION, user.authorization()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(get("/v1/acls/SUBJECT/" + subject.id())
                        .header(HttpHeaders.AUTHORIZATION, user.authorization()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        http.perform(get("/v1/acls")
                        .param("principal_type", "GROUP")
                        .param("principal_id", "ALL_USERS")
                        .header(HttpHeaders.AUTHORIZATION, user.authorization()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));

        assertThat(jdbc.queryForObject("select count(*) from user_group where id = ?", Long.class, groupId)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from resource_acl", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from user_group_member", Long.class)).isZero();
    }

    @Test
    @DisplayName("Grants to data sources and services are rejected with a bad request")
    void grantRejectsNonSubjectResources() throws Exception {
        Session admin = account(UserRole.ADMIN);

        for (String path : List.of("/v1/acls/DATA_SOURCE/ds-1", "/v1/acls/MCP_SERVICE/svc-1")) {
            http.perform(post(path)
                            .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"principal_type\":\"USER\",\"principal_id\":\"u-1\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("CM001"));
            http.perform(get(path).header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("CM001"));
        }
        http.perform(delete("/v1/acls/DATA_SOURCE/ds-1/USER/u-1")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));

        assertThat(jdbc.queryForObject("select count(*) from resource_acl", Long.class)).isZero();
    }

    @Test
    @DisplayName("Re-granting overwrites a legacy edit row, refreshes grantor and times, and records the previous permission")
    void grantOverwritesLegacyEditRow() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session member = account(UserRole.USER);
        SubjectRow subject = subject("Subject " + shortId());
        jdbc.update("""
            insert into resource_acl (id, created_at, updated_at, created_by, updated_by, resource_type, resource_id,
                principal_type, principal_id, permission)
            values (?, ?, ?, 'legacy-admin', 'legacy-updater', 'SUBJECT', ?, 'USER', ?, 'EDIT')
            """, "acl-" + shortId(), Timestamp.from(Instant.parse("2020-01-02T03:04:05Z")),
                Timestamp.from(Instant.parse("2020-01-02T03:04:05Z")), subject.id(), member.userId());
        assertThat(canAsk(member, subject.id())).isTrue();

        for (int attempt = 0; attempt < 2; attempt++) {
            http.perform(post("/v1/acls/SUBJECT/" + subject.id())
                            .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"principal_type\":\"USER\",\"principal_id\":\"" + member.userId() + "\"}"))
                    .andExpect(status().isOk());
        }

        assertThat(jdbc.queryForObject("select count(*) from resource_acl where resource_id = ?", Long.class,
                subject.id())).isOne();
        assertThat(jdbc.queryForObject("select permission from resource_acl where resource_id = ?", String.class,
                subject.id())).isEqualTo("VIEW");
        Map<String, Object> row = jdbc.queryForMap("""
            select created_by, updated_by from resource_acl where resource_id = ?
            """, subject.id());
        assertThat(row.get("CREATED_BY")).isEqualTo(admin.userId());
        assertThat(row.get("UPDATED_BY")).isEqualTo(admin.userId());
        Instant refreshedAfter = Instant.parse("2021-01-01T00:00:00Z");
        assertThat(jdbc.queryForObject("""
            select count(*) from resource_acl
            where resource_id = ? and created_at > ? and updated_at > ?
            """, Long.class, subject.id(), Timestamp.from(refreshedAfter), Timestamp.from(refreshedAfter)))
                .isOne();
        http.perform(get("/v1/acls/SUBJECT/" + subject.id())
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].permission").value("VIEW"))
                .andExpect(jsonPath("$[0].login_name").value(member.login()))
                .andExpect(jsonPath("$[0].principal_name").value(member.displayName()))
                .andExpect(jsonPath("$[0].created_by_name").value(admin.displayName()));
        List<Map<String, Object>> oldValues = auditLogs.findAll().stream()
                .filter(auditRow -> auditRow.getTargetType() == AuditTargetType.SUBJECT_GRANT)
                .map(auditRow -> JsonUtils.toMap(auditRow.getOldValue()))
                .toList();
        assertThat(oldValues).extracting(value -> value.get("permission"))
                .containsExactlyInAnyOrder("EDIT", "VIEW");
    }

    @Test
    @DisplayName("The built-in group name is rejected in any case when creating or renaming a group")
    void builtInGroupNameIsRejectedRegardlessOfCase() throws Exception {
        Session admin = account(UserRole.ADMIN);

        for (String name : List.of("ALL_USERS", "all_users", "All_Users")) {
            http.perform(post("/v1/user-groups")
                            .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"" + name + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("CM001"));
        }
        String groupId = createGroup(admin, "质量部-" + shortId());
        http.perform(put("/v1/user-groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"all_users\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));

        assertThat(jdbc.queryForObject(
                "select count(*) from user_group where lower(name) = 'all_users'", Long.class)).isZero();
    }

    @Test
    @DisplayName("A case-only rename is allowed while renaming to another group's name stays rejected")
    void caseOnlyRenameIsAllowedAndDuplicatesStayRejected() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String name = "Quality-" + shortId();
        String groupId = createGroup(admin, name);
        String renamed = name.toUpperCase(Locale.ROOT);

        http.perform(put("/v1/user-groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + renamed + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(groupId));
        assertThat(jdbc.queryForObject("select name from user_group where id = ?", String.class, groupId))
                .isEqualTo(renamed);

        String otherId = createGroup(admin, "Other-" + shortId());
        http.perform(put("/v1/user-groups/" + otherId)
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + renamed.toLowerCase(Locale.ROOT) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));
        assertThat(jdbc.queryForObject("select name from user_group where id = ?", String.class, otherId))
                .startsWith("Other-");
    }

    @Test
    @DisplayName("Group list puts the built-in group first and exposes member management")
    void groupListAndMemberEndpoints() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session first = account(UserRole.USER);
        Session second = account(UserRole.USER);
        String alphaName = "Alpha-" + shortId();
        String betaName = "Beta-" + shortId();
        String alphaId = createGroup(admin, alphaName);
        String betaId = createGroup(admin, betaName);
        addMembers(admin, alphaId, List.of(second.userId(), first.userId()));
        long totalUsers = jdbc.queryForObject("select count(*) from users", Long.class);
        List<Session> sortedMembers = List.of(first, second).stream()
                .sorted(Comparator.comparing(Session::login))
                .toList();

        http.perform(get("/v1/user-groups").header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].id").value("ALL_USERS"))
                .andExpect(jsonPath("$[0].built_in").value(true))
                .andExpect(jsonPath("$[0].member_count").value(totalUsers))
                .andExpect(jsonPath("$[1].id").value(alphaId))
                .andExpect(jsonPath("$[1].name").value(alphaName))
                .andExpect(jsonPath("$[1].member_count").value(2))
                .andExpect(jsonPath("$[1].built_in").value(false))
                .andExpect(jsonPath("$[2].id").value(betaId))
                .andExpect(jsonPath("$[2].member_count").value(0));
        http.perform(get("/v1/user-groups").param("keyword", alphaName)
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value("ALL_USERS"))
                .andExpect(jsonPath("$[1].id").value(alphaId));
        http.perform(get("/v1/user-groups/" + alphaId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(sortedMembers.get(0).userId()))
                .andExpect(jsonPath("$[0].name").value(sortedMembers.get(0).login()))
                .andExpect(jsonPath("$[1].id").value(sortedMembers.get(1).userId()));
        http.perform(get("/v1/user-groups/ALL_USERS/members")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(totalUsers));

        http.perform(post("/v1/user-groups")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + alphaName + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));
        http.perform(put("/v1/user-groups/ALL_USERS")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"renamed\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));
        http.perform(delete("/v1/user-groups/ALL_USERS")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));
        http.perform(post("/v1/user-groups/ALL_USERS/members")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"user_ids\":[\"" + first.userId() + "\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));
        http.perform(delete("/v1/user-groups/ALL_USERS/members/" + first.userId())
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));
        http.perform(delete("/v1/user-groups/" + betaId + "/members/" + first.userId())
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CM002"));

        assertThat(jdbc.queryForObject("select count(*) from user_group where name = 'renamed'", Long.class)).isZero();
    }

    private Session account(UserRole role) {
        String login = "grant-" + role.name().toLowerCase() + "-" + shortId();
        User user = new User();
        user.setName(login);
        user.setDisplayName(login);
        user.setRole(role);
        UserPO saved = users.save(UserMapper.toUserPO(user, "unused"));
        String plaintext = apiKeys.create(saved.getId(), "user group grant test", null).plaintext();
        return new Session(saved.getId(), login, role, "Bearer " + plaintext);
    }

    private SubjectRow subject(String name) {
        String id = "sub-" + shortId();
        jdbc.update("""
            insert into subject (id, created_at, updated_at, datasource_id, name, description, deleted)
            values (?, current_timestamp, current_timestamp, ?, ?, ?, false)
            """, id, "ds-1", name, "Subject description");
        return new SubjectRow(id, name);
    }

    private String createGroup(Session admin, String name) throws Exception {
        MvcResult result = http.perform(post("/v1/user-groups")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    private void addMembers(Session admin, String groupId, List<String> userIds) throws Exception {
        String ids = String.join("\",\"", userIds);
        http.perform(post("/v1/user-groups/" + groupId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"user_ids\":[\"" + ids + "\"]}"))
                .andExpect(status().isOk());
    }

    private void grantGroup(Session admin, String subjectId, String groupId) throws Exception {
        http.perform(post("/v1/acls/SUBJECT/" + subjectId)
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"principal_type\":\"GROUP\",\"principal_id\":\"" + groupId + "\"}"))
                .andExpect(status().isOk());
    }

    private boolean canAsk(Session session, String subjectId) {
        User user = new User();
        user.setId(session.userId());
        user.setName(session.login());
        user.setRole(session.role());
        return permissions.can(user, ResourceType.SUBJECT, subjectId, Permission.VIEW, null);
    }

    private List<String> subjectIds(Session session) throws Exception {
        MvcResult result = http.perform(get("/v1/subjects")
                        .header(HttpHeaders.AUTHORIZATION, session.authorization()))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.data[*].id");
    }

    private static AdminAuditLogPO single(List<AdminAuditLogPO> rows, AuditTargetType type, AuditAction action) {
        List<AdminAuditLogPO> matched = rows.stream()
                .filter(row -> row.getTargetType() == type && row.getAction() == action)
                .toList();
        assertThat(matched).as("audit rows for %s %s", type, action).hasSize(1);
        return matched.getFirst();
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private record SubjectRow(String id, String name) {
    }

    private record Session(String userId, String login, UserRole role, String authorization) {
        String displayName() {
            return login;
        }
    }
}
