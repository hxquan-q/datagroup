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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:acl-batch-grants;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@DisplayName("Batch subject grant integration tests")
class AclBatchIntegrationTest {

    private static final String AUTH = HttpHeaders.AUTHORIZATION;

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
        jdbc.update("delete from subject");
        RequestContext.clear();
    }

    @AfterEach
    void clearRequestContext() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("Batch grants and revokes converge idempotently and audit only applied changes")
    void batchGrantsAreIdempotentAndAuditOnlyChanges() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session member = account(UserRole.USER);
        String s1 = subject("Subject One");
        String s2 = subject("Subject Two");
        String s3 = subject("Subject Three");
        String s4 = subject("Subject Four");

        Instant originalCreatedAt = Instant.parse("2020-01-02T03:04:05Z");
        jdbc.update("""
            insert into resource_acl (id, created_at, updated_at, created_by, updated_by, resource_type, resource_id,
                principal_type, principal_id, permission)
            values (?, ?, ?, 'original-admin', 'original-admin', 'SUBJECT', ?, 'USER', ?, 'EDIT')
            """, "acl-original", Timestamp.from(originalCreatedAt), Timestamp.from(originalCreatedAt), s1, member.userId());

        Map<String, Object> firstBody = new LinkedHashMap<>();
        firstBody.put("resource_type", "SUBJECT");
        firstBody.put("principal_type", "USER");
        firstBody.put("principal_id", member.userId());
        firstBody.put("grant_subject_ids", List.of(s1, s2, s2));
        firstBody.put("revoke_subject_ids", List.of(s3, s4, s3));

        http.perform(json(firstBody).header(AUTH, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.granted").value(1))
                .andExpect(jsonPath("$.revoked").value(0))
                .andExpect(jsonPath("$.id").doesNotExist());

        assertThat(grantCount("USER", member.userId())).isEqualTo(2);
        Map<String, Object> untouched = jdbc.queryForMap(
                "select permission, created_by from resource_acl where resource_id = ?", s1);
        assertThat(untouched.get("PERMISSION")).isEqualTo("EDIT");
        assertThat(untouched.get("CREATED_BY")).isEqualTo("original-admin");
        assertThat(jdbc.queryForObject("select count(*) from resource_acl where resource_id = ? and created_at = ?",
                Long.class, s1, Timestamp.from(originalCreatedAt))).isOne();
        assertThat(permissionOf(s2)).isEqualTo("VIEW");
        assertThat(canAsk(member, s2)).isTrue();

        List<AdminAuditLogPO> afterFirst = grantAudits();
        assertThat(afterFirst).hasSize(1);
        AdminAuditLogPO createAudit = afterFirst.get(0);
        assertThat(createAudit.getAction()).isEqualTo(AuditAction.CREATE);
        assertThat(createAudit.getTargetId()).isEqualTo(s2);
        assertThat(createAudit.getTargetKey()).isEqualTo("Subject Two");
        assertThat(JsonUtils.toMap(createAudit.getNewValue())).containsEntry("principal_id", member.userId());

        http.perform(json(firstBody).header(AUTH, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.granted").value(0))
                .andExpect(jsonPath("$.revoked").value(0));
        assertThat(grantAudits()).hasSize(1);
        assertThat(grantCount("USER", member.userId())).isEqualTo(2);

        Map<String, Object> secondBody = new LinkedHashMap<>(firstBody);
        secondBody.put("grant_subject_ids", List.of(s3, s2));
        secondBody.put("revoke_subject_ids", List.of(s1, s4));
        http.perform(json(secondBody).header(AUTH, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.granted").value(1))
                .andExpect(jsonPath("$.revoked").value(1));

        assertThat(grantCount("USER", member.userId())).isEqualTo(2);
        assertThat(canAsk(member, s1)).isFalse();
        assertThat(canAsk(member, s3)).isTrue();
        List<AdminAuditLogPO> allGrants = grantAudits();
        assertThat(allGrants).hasSize(3);
        assertThat(allGrants.stream().filter(row -> row.getAction() == AuditAction.CREATE).toList()).hasSize(2);
        assertThat(allGrants.stream().filter(row -> row.getAction() == AuditAction.DELETE).toList())
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.getTargetId()).isEqualTo(s1);
                    assertThat(row.getTargetKey()).isEqualTo("Subject One");
                    assertThat(JsonUtils.toMap(row.getOldValue())).containsEntry("principal_id", member.userId());
                });
    }

    @Test
    @DisplayName("A missing subject or unknown principal rolls back the entire batch including revocations and audits")
    void batchGrantsRollBackAtomicallyOnInvalidTarget() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session member = account(UserRole.USER);
        String s1 = subject("Subject Keep");
        String s2 = subject("Subject New");
        grantSingle(admin, s1, member.userId());
        jdbc.update("delete from admin_audit_log");

        Map<String, Object> missingSubject = new LinkedHashMap<>();
        missingSubject.put("resource_type", "SUBJECT");
        missingSubject.put("principal_type", "USER");
        missingSubject.put("principal_id", member.userId());
        missingSubject.put("grant_subject_ids", List.of(s2, "sub-does-not-exist"));
        missingSubject.put("revoke_subject_ids", List.of(s1));

        http.perform(json(missingSubject).header(AUTH, admin.authorization()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SM001"));

        assertThat(grantCount("USER", member.userId())).isEqualTo(1);
        assertThat(canAsk(member, s1)).isTrue();
        assertThat(canAsk(member, s2)).isFalse();
        assertThat(grantAudits()).isEmpty();

        Map<String, Object> badPrincipal = new LinkedHashMap<>(missingSubject);
        badPrincipal.put("principal_id", "user-does-not-exist");
        badPrincipal.put("grant_subject_ids", List.of(s2));
        http.perform(json(badPrincipal).header(AUTH, admin.authorization()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));

        assertThat(grantCount("USER", member.userId())).isEqualTo(1);
        assertThat(grantAudits()).isEmpty();
    }

    @Test
    @DisplayName("Batch rejects overlap, non-subject resources and non-admin callers")
    void batchRejectsInvalidRequestsAndOrdinaryUsers() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session ordinary = account(UserRole.USER);
        String s1 = subject("Subject Guarded");

        Map<String, Object> overlap = new LinkedHashMap<>();
        overlap.put("resource_type", "SUBJECT");
        overlap.put("principal_type", "USER");
        overlap.put("principal_id", ordinary.userId());
        overlap.put("grant_subject_ids", List.of(s1));
        overlap.put("revoke_subject_ids", List.of(s1));
        http.perform(json(overlap).header(AUTH, admin.authorization()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));

        Map<String, Object> nonSubject = new LinkedHashMap<>(overlap);
        nonSubject.put("resource_type", "MCP_SERVICE");
        nonSubject.put("revoke_subject_ids", List.of());
        http.perform(json(nonSubject).header(AUTH, admin.authorization()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));

        Map<String, Object> allUsers = new LinkedHashMap<>(nonSubject);
        allUsers.put("resource_type", "SUBJECT");
        allUsers.put("principal_type", "GROUP");
        allUsers.put("principal_id", "ALL_USERS");
        allUsers.put("grant_subject_ids", List.of(s1));
        http.perform(json(allUsers).header(AUTH, ordinary.authorization()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
        assertThat(grantCount("GROUP", "ALL_USERS")).isZero();

        http.perform(json(allUsers).header(AUTH, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.granted").value(1))
                .andExpect(jsonPath("$.revoked").value(0));
        assertThat(canAsk(ordinary, s1)).isTrue();
    }

    private static MockHttpServletRequestBuilder json(Map<String, Object> body) {
        return post("/v1/acls/batch").contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(body));
    }

    private long grantCount(String principalType, String principalId) {
        Long count = jdbc.queryForObject(
                "select count(*) from resource_acl where principal_type = ? and principal_id = ?",
                Long.class, principalType, principalId);
        return count == null ? 0L : count;
    }

    private String permissionOf(String subjectId) {
        return jdbc.queryForObject("select permission from resource_acl where resource_id = ?",
                String.class, subjectId);
    }

    private List<AdminAuditLogPO> grantAudits() {
        return auditLogs.findAll().stream()
                .filter(row -> row.getTargetType() == AuditTargetType.SUBJECT_GRANT)
                .toList();
    }

    private Session account(UserRole role) {
        String login = "batch-" + role.name().toLowerCase() + "-" + shortId();
        User user = new User();
        user.setName(login);
        user.setDisplayName(login);
        user.setRole(role);
        UserPO saved = users.save(UserMapper.toUserPO(user, "unused"));
        String plaintext = apiKeys.create(saved.getId(), "acl batch test", null).plaintext();
        return new Session(saved.getId(), login, role, "Bearer " + plaintext);
    }

    private String subject(String name) {
        String id = "sub-" + shortId();
        jdbc.update("""
            insert into subject (id, created_at, updated_at, datasource_id, name, description, deleted)
            values (?, current_timestamp, current_timestamp, 'ds-1', ?, 'Batch test subject', false)
            """, id, name);
        return id;
    }

    private void grantSingle(Session admin, String subjectId, String userId) throws Exception {
        http.perform(post("/v1/acls/SUBJECT/" + subjectId)
                        .header(AUTH, admin.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"principal_type\":\"USER\",\"principal_id\":\"" + userId + "\"}"))
                .andExpect(status().isOk());
    }

    private boolean canAsk(Session session, String subjectId) {
        User user = new User();
        user.setId(session.userId());
        user.setName(session.login());
        user.setRole(session.role());
        return permissions.can(user, ResourceType.SUBJECT, subjectId, Permission.VIEW);
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private record Session(String userId, String login, UserRole role, String authorization) {
    }
}
