package com.dati.auth;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.domain.service.UserAccountService;
import com.dati.auth.server.pojo.UserDepartmentCountVO;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.UserPO;
import com.dati.base.RequestContext;
import com.dati.base.pojo.PageReq;
import com.dati.base.pojo.PageResponse;
import com.dati.auth.server.pojo.UserAccountVO;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.repository.dao.AdminAuditLogDAO;
import com.dati.permission.repository.po.AdminAuditLogPO;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
    "spring.datasource.url=jdbc:h2:mem:user-account-admin;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@DisplayName("User account administration integration tests")
class UserAccountIntegrationTest {

    private static final String DEFAULT_PASSWORD = "QaTest123456";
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
    private BCryptPasswordEncoder passwordEncoder;

    @Autowired
    private AdminAuditLogDAO auditLogs;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private UserAccountService userAccountService;

    @AfterEach
    void clearRequestContext() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("An administrator creates an account with attributes and groups, and the list shows it")
    void adminCreatesAndListsUserWithAttributesGroupsAndAudit() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String groupName = "质量部-" + shortId();
        String groupId = createGroup(admin, groupName);
        String login = "newuser-" + shortId();
        String org = "org-" + shortId();
        String dept = "dept-" + shortId();

        String tooLongLogin = "longpw-" + shortId();
        Map<String, Object> tooLong = new LinkedHashMap<>();
        tooLong.put("name", tooLongLogin);
        tooLong.put("password", "a".repeat(73));
        http.perform(json(post("/v1/users"), tooLong).header(AUTH, admin.web()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));
        assertThat(jdbc.queryForObject("select count(*) from users where name = ?", Long.class, tooLongLogin))
                .isZero();

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", "  " + login.toUpperCase(Locale.ROOT) + " ");
        request.put("display_name", "New Person");
        request.put("password", "InitPass123");
        request.put("role", "USER");
        request.put("org", org);
        request.put("dept", dept);
        request.put("group_ids", List.of(groupId));
        MvcResult created = http.perform(json(post("/v1/users"), request)
                        .header(AUTH, admin.web()))
                .andExpect(status().isOk())
                .andReturn();
        String userId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        Map<String, Object> stored = jdbc.queryForMap("""
                select name, display_name, role, status, must_change_password, credential_version,
                       failed_login_count, locked_until, created_by, updated_by
                from users where id = ?
                """, userId);
        assertThat(stored.get("NAME")).isEqualTo(login);
        assertThat(stored.get("DISPLAY_NAME")).isEqualTo("New Person");
        assertThat(stored.get("ROLE")).isEqualTo("USER");
        assertThat(stored.get("STATUS")).isEqualTo("ACTIVE");
        assertThat(stored.get("MUST_CHANGE_PASSWORD")).isEqualTo(true);
        assertThat(stored.get("CREDENTIAL_VERSION")).isEqualTo(0);
        assertThat(stored.get("FAILED_LOGIN_COUNT")).isEqualTo(0);
        assertThat(stored.get("LOCKED_UNTIL")).isNull();
        assertThat(stored.get("CREATED_BY")).isEqualTo(admin.userId());
        assertThat(stored.get("UPDATED_BY")).isEqualTo(admin.userId());

        List<Map<String, Object>> attributes = jdbc.queryForList("""
                select d.attribute_key, v.value_text
                from user_attribute_value v
                join user_attribute_def d on d.id = v.attribute_id
                where v.user_id = ?
                order by d.attribute_key
                """, userId);
        assertThat(attributes).extracting(row -> row.get("ATTRIBUTE_KEY") + "=" + row.get("VALUE_TEXT"))
                .containsExactly("dept=" + dept, "org=" + org);
        assertThat(jdbc.queryForObject(
                "select count(*) from user_group_member where user_id = ? and group_id = ?",
                Long.class, userId, groupId)).isOne();

        String token = login(login, "InitPass123");
        http.perform(get("/v1/auth/me").header(AUTH, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(login))
                .andExpect(jsonPath("$.display_name").value("New Person"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.password_change_required").value(true));

        http.perform(get("/v1/users")
                        .header(AUTH, admin.web())
                        .param("keyword", login)
                        .param("org", org)
                        .param("dept", dept))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].id").value(userId))
                .andExpect(jsonPath("$.data[0].name").value(login))
                .andExpect(jsonPath("$.data[0].display_name").value("New Person"))
                .andExpect(jsonPath("$.data[0].role").value("USER"))
                .andExpect(jsonPath("$.data[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.data[0].last_login_at").exists())
                .andExpect(jsonPath("$.data[0].org").value(org))
                .andExpect(jsonPath("$.data[0].dept").value(dept))
                .andExpect(jsonPath("$.data[0].groups.length()").value(1))
                .andExpect(jsonPath("$.data[0].groups[0].id").value(groupId))
                .andExpect(jsonPath("$.data[0].groups[0].name").value(groupName));

        AdminAuditLogPO createAudit = singleAudit(userId, AuditAction.CREATE);
        assertThat(createAudit.getTargetType()).isEqualTo(AuditTargetType.USER);
        assertThat(createAudit.getTargetKey()).isEqualTo(login);
        assertThat(createAudit.getOperatorId()).isEqualTo(admin.userId());
        assertThat(createAudit.getOperatorName()).isEqualTo(admin.login());
        assertThat(createAudit.getClientIp()).isNotBlank();
        assertThat(createAudit.getPeerIp()).isNotBlank();
        assertThat(createAudit.getNewValue())
                .contains("New Person", "USER", org, dept, groupId)
                .doesNotContain("InitPass123", "$2a$", "$2b$", "password");
        assertThat(auditLogs.findByTargetTypeAndTargetIdOrderByCreatedAtAsc(
                AuditTargetType.ATTRIBUTE_VALUE, userId)).hasSize(2);
    }

    @Test
    @DisplayName("Updating a user ignores the login name and shows the new display name to both identities")
    void renamingUserKeepsLoginNameAndShowsNewNameForBothIdentities() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session target = account(UserRole.USER);
        String newName = "Renamed-" + shortId();
        String newOrg = "org-updated-" + shortId();

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", "hacked-" + shortId());
        request.put("display_name", newName);
        request.put("role", "USER");
        request.put("org", newOrg);
        http.perform(json(put("/v1/users/" + target.userId()), request)
                        .header(AUTH, admin.web()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(target.userId()));

        UserPO stored = users.findById(target.userId()).orElseThrow();
        assertThat(stored.getName()).isEqualTo(target.login());
        assertThat(stored.getDisplayName()).isEqualTo(newName);
        assertThat(stored.getUpdatedBy()).isEqualTo(admin.userId());
        assertThat(jdbc.queryForObject("""
                select v.value_text from user_attribute_value v
                join user_attribute_def d on d.id = v.attribute_id
                where v.user_id = ? and d.attribute_key = 'org'
                """, String.class, target.userId())).isEqualTo(newOrg);
        assertThat(auditLogs.findByTargetTypeAndTargetIdOrderByCreatedAtAsc(
                AuditTargetType.ATTRIBUTE_VALUE, target.userId()))
                .extracting(AdminAuditLogPO::getTargetKey)
                .contains("org");

        for (String authorization : List.of(target.web(), target.api())) {
            http.perform(get("/v1/auth/me").header(AUTH, authorization))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(target.userId()))
                    .andExpect(jsonPath("$.name").value(target.login()))
                    .andExpect(jsonPath("$.display_name").value(newName));
        }

        AdminAuditLogPO updateAudit = singleAudit(target.userId(), AuditAction.UPDATE);
        assertThat(updateAudit.getTargetKey()).isEqualTo(target.login());
        assertThat(updateAudit.getOldValue()).contains(target.login());
        assertThat(updateAudit.getNewValue()).contains(newName);
        assertThat(jdbc.queryForObject("select count(*) from users where name like 'hacked-%'", Long.class)).isZero();
    }

    @Test
    @DisplayName("Disabling rejects both identities on the next request and enabling restores login")
    void disablingRejectsBothIdentitiesAndEnablingRestoresAccess() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session target = account(UserRole.USER);

        http.perform(json(put("/v1/users/" + target.userId() + "/status"), Map.of("status", "DISABLED"))
                        .header(AUTH, admin.web()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(target.userId()));

        http.perform(get("/v1/auth/me").header(AUTH, target.web()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH002"));
        http.perform(get("/v1/auth/me").header(AUTH, target.api()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH002"));
        attemptLogin(target.login(), target.password())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH001"));

        http.perform(get("/v1/users")
                        .header(AUTH, admin.web())
                        .param("keyword", target.login())
                        .param("status", "DISABLED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].status").value("DISABLED"));
        http.perform(get("/v1/users")
                        .header(AUTH, admin.web())
                        .param("keyword", target.login())
                        .param("status", "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        assertThat(singleAudit(target.userId(), AuditAction.DISABLE).getOperatorId()).isEqualTo(admin.userId());

        http.perform(json(put("/v1/users/" + target.userId() + "/status"), Map.of("status", "ACTIVE"))
                        .header(AUTH, admin.web()))
                .andExpect(status().isOk());

        http.perform(get("/v1/auth/me").header(AUTH, target.web()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(target.login()));
        String token = login(target.login(), target.password());
        http.perform(get("/v1/auth/me").header(AUTH, "Bearer " + token))
                .andExpect(status().isOk());
        assertThat(singleAudit(target.userId(), AuditAction.ENABLE).getTargetKey()).isEqualTo(target.login());
    }

    @Test
    @DisplayName("An administrator cannot disable themselves or change their own role")
    void adminCannotDisableSelfOrChangeOwnRole() throws Exception {
        Session admin = account(UserRole.ADMIN);

        http.perform(json(put("/v1/users/" + admin.userId() + "/status"), Map.of("status", "DISABLED"))
                        .header(AUTH, admin.web()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AUTH012"));
        http.perform(json(put("/v1/users/" + admin.userId()), Map.of("role", "USER"))
                        .header(AUTH, admin.web()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AUTH012"));

        UserPO stored = users.findById(admin.userId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(stored.getRole()).isEqualTo(UserRole.ADMIN);
        assertThat(stored.getMustChangePassword()).isFalse();

        http.perform(json(put("/v1/users/" + admin.userId()),
                        Map.of("display_name", "Admin Renamed", "role", "ADMIN"))
                        .header(AUTH, admin.web()))
                .andExpect(status().isOk());
        assertThat(users.findById(admin.userId()).orElseThrow().getDisplayName()).isEqualTo("Admin Renamed");

        Session otherAdmin = account(UserRole.ADMIN);
        http.perform(json(put("/v1/users/" + otherAdmin.userId()), Map.of("role", "USER"))
                        .header(AUTH, admin.web()))
                .andExpect(status().isOk());
        assertThat(users.findById(otherAdmin.userId()).orElseThrow().getRole()).isEqualTo(UserRole.USER);
        http.perform(get("/v1/auth/me").header(AUTH, otherAdmin.web()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("USER"));
    }

    @Test
    @DisplayName("Resetting a password invalidates tokens and keys, clears the lock and requires password change")
    void resettingPasswordInvalidatesSessionsAndKeysAndClearsLock() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session target = account(UserRole.USER);
        Session bystander = account(UserRole.USER);
        UserPO locked = users.findById(target.userId()).orElseThrow();
        locked.setFailedLoginCount(4);
        locked.setLockedUntil(Instant.now().plus(1, ChronoUnit.HOURS));
        users.saveAndFlush(locked);

        http.perform(json(put("/v1/users/" + target.userId() + "/password"),
                        Map.of("password", "ResetPass123"))
                        .header(AUTH, admin.web()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(target.userId()));

        Map<String, Object> row = jdbc.queryForMap("""
                select credential_version, failed_login_count, locked_until, must_change_password
                from users where id = ?
                """, target.userId());
        assertThat(row.get("CREDENTIAL_VERSION")).isEqualTo(1);
        assertThat(row.get("FAILED_LOGIN_COUNT")).isEqualTo(0);
        assertThat(row.get("LOCKED_UNTIL")).isNull();
        assertThat(row.get("MUST_CHANGE_PASSWORD")).isEqualTo(true);
        assertThat(jdbc.queryForObject("select count(*) from api_key where user_id = ?", Long.class,
                target.userId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from api_key where user_id = ?", Long.class,
                bystander.userId())).isOne();

        http.perform(get("/v1/auth/me").header(AUTH, target.web()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH002"));
        http.perform(get("/v1/auth/me").header(AUTH, target.api()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH002"));
        attemptLogin(target.login(), target.password())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH001"));

        String newToken = login(target.login(), "ResetPass123");
        http.perform(get("/v1/auth/me").header(AUTH, "Bearer " + newToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(target.login()))
                .andExpect(jsonPath("$.password_change_required").value(true));
        http.perform(get("/v1/auth/me").header(AUTH, bystander.api()))
                .andExpect(status().isOk());

        AdminAuditLogPO resetAudit = singleAudit(target.userId(), AuditAction.RESET_PASSWORD);
        assertThat(resetAudit.getTargetKey()).isEqualTo(target.login());
        assertThat(resetAudit.getOperatorId()).isEqualTo(admin.userId());
        assertThat(resetAudit.getNewValue())
                .contains("must_change_password", "api_keys_revoked")
                .doesNotContain("ResetPass123", "$2a$", "$2b$", newToken);
        assertThat(String.valueOf(resetAudit.getOldValue())).doesNotContain("ResetPass123", "$2a$", "$2b$");
    }

    @Test
    @DisplayName("A rolled-back reset transaction keeps the user's API keys")
    void resettingPasswordRollsBackKeyDeletionWhenTransactionFails() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session target = account(UserRole.USER);
        User actor = new User();
        actor.setId(admin.userId());
        actor.setName(admin.login());
        actor.setRole(UserRole.ADMIN);
        RequestContext.setUser(actor);
        try {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                userAccountService.resetPassword(target.userId(), "ResetPass123");
                throw new IllegalStateException("force rollback");
            });
        } catch (IllegalStateException expected) {
            // rollback was requested on purpose
        } finally {
            RequestContext.clear();
        }

        assertThat(jdbc.queryForObject("select count(*) from api_key where user_id = ?", Long.class,
                target.userId())).isOne();
        Map<String, Object> row = jdbc.queryForMap("""
                select credential_version, must_change_password from users where id = ?
                """, target.userId());
        assertThat(row.get("CREDENTIAL_VERSION")).isEqualTo(0);
        assertThat(row.get("MUST_CHANGE_PASSWORD")).isEqualTo(false);
        assertThat(auditLogs.findByTargetTypeAndTargetIdOrderByCreatedAtAsc(AuditTargetType.USER, target.userId()))
                .extracting(AdminAuditLogPO::getAction)
                .doesNotContain(AuditAction.RESET_PASSWORD);
    }

    @Test
    @DisplayName("Ordinary users are rejected from all account administration endpoints with web and API-key identities")
    void ordinaryUserCannotCallAccountAdminEndpointsWithWebOrApiKey() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session user = account(UserRole.USER);
        Session target = account(UserRole.USER);
        String orgDefId = attributeDefId(admin, "org");
        String displayName = target.login();

        for (String authorization : List.of(user.web(), user.api())) {
            http.perform(get("/v1/users").header(AUTH, authorization))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
            http.perform(json(post("/v1/users"), Map.of(
                            "name", "blocked-" + shortId(), "password", "BlockedPass1"))
                            .header(AUTH, authorization))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
            http.perform(json(put("/v1/users/" + target.userId()), Map.of("display_name", "hacked"))
                            .header(AUTH, authorization))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
            http.perform(json(put("/v1/users/" + target.userId() + "/status"), Map.of("status", "DISABLED"))
                            .header(AUTH, authorization))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
            http.perform(json(put("/v1/users/" + target.userId() + "/password"),
                            Map.of("password", "HackedPass1"))
                            .header(AUTH, authorization))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
            http.perform(get("/v1/users/search").param("keyword", target.login())
                            .header(AUTH, authorization))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
            http.perform(get("/v1/users/department-tree").header(AUTH, authorization))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
            http.perform(get("/v1/users").param("unassigned_org", "true").header(AUTH, authorization))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
            http.perform(delete("/v1/user-attribute-defs/" + orgDefId).header(AUTH, authorization))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        }

        UserPO stored = users.findById(target.userId()).orElseThrow();
        assertThat(stored.getDisplayName()).isEqualTo(displayName);
        assertThat(stored.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(stored.getCredentialVersion()).isZero();
        assertThat(stored.getMustChangePassword()).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from api_key where user_id = ?", Long.class,
                target.userId())).isOne();
        assertThat(jdbc.queryForObject("select count(*) from users where name like 'blocked-%'", Long.class)).isZero();
    }

    @Test
    @DisplayName("The account list filters by role, status, group, organization and department and paginates")
    void listFiltersByRoleStatusGroupOrgAndDept() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String prefix = "list-" + shortId() + "-";
        String groupId = createGroup(admin, "筛选组-" + shortId());
        String orgA = "org-a-" + shortId();
        String orgB = "org-b-" + shortId();
        String deptA = "dept-a-" + shortId();
        String deptB = "dept-b-" + shortId();

        String userA = createViaApi(admin, prefix + "a", "User A", "USER", orgA, deptA, List.of(groupId));
        String userB = createViaApi(admin, prefix + "b", "User B", "ADMIN", orgB, deptB, null);
        String userC = createViaApi(admin, prefix + "c", "User C", "USER", null, null, null);
        http.perform(json(put("/v1/users/" + userC + "/status"), Map.of("status", "DISABLED"))
                        .header(AUTH, admin.web()))
                .andExpect(status().isOk());

        http.perform(get("/v1/users").header(AUTH, admin.web()).param("keyword", prefix))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.data[0].id").value(userA))
                .andExpect(jsonPath("$.data[1].id").value(userB))
                .andExpect(jsonPath("$.data[2].id").value(userC));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("role", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].id").value(userB));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("status", "DISABLED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].id").value(userC));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("group_id", groupId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].id").value(userA));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("org", orgB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].id").value(userB));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("dept", deptA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].id").value(userA));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("group_id", "ALL_USERS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("page", "1").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.total_pages").value(2))
                .andExpect(jsonPath("$.data.length()").value(2));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("page", "2").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(userC));
        assertThat(jdbc.queryForObject("select count(*) from user_group_member where group_id = ?", Long.class,
                groupId)).isOne();
    }

    @Test
    @DisplayName("Account search returns only active accounts and requires an administrator")
    void accountSearchReturnsOnlyActiveAccounts() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String prefix = "search-" + shortId();
        Session active = accountWithLogin(prefix + "-active", "Active Person", UserRole.USER, UserStatus.ACTIVE);
        accountWithLogin(prefix + "-disabled", "Disabled Person", UserRole.USER, UserStatus.DISABLED);

        http.perform(get("/v1/users/search").header(AUTH, admin.web()).param("keyword", prefix))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(active.userId()))
                .andExpect(jsonPath("$[0].name").value(active.login()))
                .andExpect(jsonPath("$[0].display_name").value("Active Person"));
    }

    @Test
    @DisplayName("Built-in org and dept attribute definitions cannot be deleted")
    void builtInOrgAndDeptAttributeDefinitionsCannotBeDeleted() throws Exception {
        Session admin = account(UserRole.ADMIN);

        for (String key : List.of("org", "dept")) {
            String id = attributeDefId(admin, key);
            http.perform(delete("/v1/user-attribute-defs/" + id).header(AUTH, admin.web()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("PM004"));
            assertThat(jdbc.queryForObject("select count(*) from user_attribute_def where id = ?", Long.class, id))
                    .isOne();
        }
        assertThat(jdbc.queryForObject(
                "select count(*) from user_attribute_def where attribute_key in ('org', 'dept')", Long.class))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("Creating an account with an existing login name in another case or with spaces is rejected")
    void duplicateLoginNameIsRejectedRegardlessOfCaseOrWhitespace() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String login = "dup-" + shortId();
        String userId = createViaApi(admin, login, "Original Person", "USER", null, null, null);
        long usersBefore = jdbc.queryForObject("select count(*) from users", Long.class);
        List<AdminAuditLogPO> auditsBefore = auditLogs.findByTargetTypeAndTargetIdOrderByCreatedAtAsc(
                AuditTargetType.USER, userId);
        assertThat(auditsBefore).filteredOn(row -> row.getAction() == AuditAction.CREATE).hasSize(1);

        for (String duplicate : List.of(login.toUpperCase(Locale.ROOT), "  " + login + "  ")) {
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("name", duplicate);
            request.put("password", "InitPass123");
            http.perform(json(post("/v1/users"), request).header(AUTH, admin.web()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("CM001"));
        }

        assertThat(jdbc.queryForObject("select count(*) from users", Long.class)).isEqualTo(usersBefore);
        assertThat(auditLogs.findByTargetTypeAndTargetIdOrderByCreatedAtAsc(AuditTargetType.USER, userId))
                .filteredOn(row -> row.getAction() == AuditAction.CREATE)
                .hasSize(1);
    }

    @Test
    @DisplayName("The account list treats the built-in all-users group id case-insensitively")
    void listTreatsBuiltInAllUsersGroupCaseInsensitively() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String prefix = "allusers-" + shortId();
        createViaApi(admin, prefix + "-a", "User A", "USER", null, null, null);
        createViaApi(admin, prefix + "-b", "User B", "USER", null, null, null);

        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("group_id", "all_users"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    @DisplayName("A blank user group id is rejected and leaves memberships unchanged")
    void blankGroupIdElementIsRejectedWithoutClearingMemberships() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String groupId = createGroup(admin, "空白校验组-" + shortId());
        String userId = createViaApi(admin, "grp-" + shortId(), "Grouped Person", "USER", null, null,
                List.of(groupId));

        http.perform(json(put("/v1/users/" + userId), Map.of("group_ids", List.of("")))
                        .header(AUTH, admin.web()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));

        assertThat(jdbc.queryForObject(
                "select count(*) from user_group_member where user_id = ? and group_id = ?",
                Long.class, userId, groupId)).isOne();
    }

    @Test
    @DisplayName("Account search treats percent and underscore as literal characters")
    void searchTreatsLikeWildcardsLiterally() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String prefix = "esc-" + shortId();
        accountWithLogin(prefix + "-a", "Escape Person", UserRole.USER, UserStatus.ACTIVE);

        http.perform(get("/v1/users/search").header(AUTH, admin.web())
                        .param("keyword", prefix + "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        http.perform(get("/v1/users/search").header(AUTH, admin.web())
                        .param("keyword", prefix + "_a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @DisplayName("Account search finds display names with literal percent, underscore and exclamation marks")
    void searchFindsLiteralWildcardCharacters() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String token = "wild" + shortId();
        Session percent = accountWithLogin("pct-" + token, "Rate " + token + "% off", UserRole.USER,
                UserStatus.ACTIVE);
        accountWithLogin("pctd-" + token, "Rate " + token + "9 off", UserRole.USER, UserStatus.ACTIVE);
        Session underscore = accountWithLogin("und-" + token, token + "_x", UserRole.USER, UserStatus.ACTIVE);
        accountWithLogin("undd-" + token, token + "Zx", UserRole.USER, UserStatus.ACTIVE);
        Session bang = accountWithLogin("bng-" + token, "Bang " + token + "!Tail", UserRole.USER,
                UserStatus.ACTIVE);
        accountWithLogin("bngd-" + token, "Bang " + token + "Tail", UserRole.USER, UserStatus.ACTIVE);

        for (Object[] expected : List.of(
                new Object[]{percent, token + "%"},
                new Object[]{underscore, token + "_x"},
                new Object[]{bang, token + "!Tail"})) {
            Session session = (Session) expected[0];
            String keyword = (String) expected[1];
            http.perform(get("/v1/users/search").header(AUTH, admin.web()).param("keyword", keyword))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].id").value(session.userId()));
            http.perform(get("/v1/users").header(AUTH, admin.web()).param("keyword", keyword))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(1))
                    .andExpect(jsonPath("$.data[0].id").value(session.userId()));
        }
    }

    @Test
    @DisplayName("Unassigned org and dept filters match missing, empty and whitespace values and compose with other filters")
    void unassignedFiltersComposeWithOrgDeptAndOtherFilters() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String prefix = "unass-" + shortId() + "-";
        String groupId = createGroup(admin, "未分配筛选组-" + shortId());
        String orgA = "orgA-" + shortId();
        String deptA = "deptA-" + shortId();
        String deptB = "deptB-" + shortId();

        String userA = createViaApi(admin, prefix + "a", "User A", "USER", orgA, deptA, List.of(groupId));
        String userB = createViaApi(admin, prefix + "b", "User B", "USER", orgA, null, null);
        String userC = createViaApi(admin, prefix + "c", "User C", "USER", null, deptB, null);
        String userD = createViaApi(admin, prefix + "d", "User D", "USER", null, null, null);

        String orgDefId = jdbc.queryForObject(
                "select id from user_attribute_def where attribute_key = 'org'", String.class);
        String deptDefId = jdbc.queryForObject(
                "select id from user_attribute_def where attribute_key = 'dept'", String.class);
        jdbc.update("""
                insert into user_attribute_value (id, created_at, updated_at, user_id, attribute_id, value_text)
                values (?, current_timestamp, current_timestamp, ?, ?, '')
                """, UUID.randomUUID().toString(), userD, orgDefId);
        jdbc.update("""
                insert into user_attribute_value (id, created_at, updated_at, user_id, attribute_id, value_text)
                values (?, current_timestamp, current_timestamp, ?, ?, '   ')
                """, UUID.randomUUID().toString(), userC, orgDefId);
        jdbc.update("""
                insert into user_attribute_value (id, created_at, updated_at, user_id, attribute_id, value_text)
                values (?, current_timestamp, current_timestamp, ?, ?, '  ')
                """, UUID.randomUUID().toString(), userD, deptDefId);

        http.perform(get("/v1/users").header(AUTH, admin.web()).param("keyword", prefix))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(4));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("unassigned_org", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.data[0].id").value(userC))
                .andExpect(jsonPath("$.data[1].id").value(userD));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("unassigned_dept", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.data[0].id").value(userB))
                .andExpect(jsonPath("$.data[1].id").value(userD));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("org", orgA).param("unassigned_dept", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].id").value(userB));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("dept", deptB).param("unassigned_org", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].id").value(userC));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("group_id", groupId).param("unassigned_dept", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("group_id", groupId).param("unassigned_org", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        http.perform(get("/v1/users").header(AUTH, admin.web())
                        .param("keyword", prefix).param("group_id", groupId).param("unassigned_dept", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].id").value(userA));
    }

    @Test
    @DisplayName("Department tree partitions all accounts in sorted buckets and every bucket matches listUsers total")
    void departmentTreeMatchesListUsersBucketTotalsAndSortsDeterministically() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Map<List<String>, Long> before = bucketCountsFromHttp(admin);

        String orgA = "aTreeOrg-" + shortId();
        String orgB = "bTreeOrg-" + shortId();
        String deptP = "TreeDeptP-" + shortId();
        String deptQ = "TreeDeptQ-" + shortId();

        createViaApi(admin, "t1-" + shortId(), "T1", "USER", orgA, deptP, null);
        String disabledUser = createViaApi(admin, "t2-" + shortId(), "T2", "USER", orgA, deptP, null);
        http.perform(json(put("/v1/users/" + disabledUser + "/status"), Map.of("status", "DISABLED"))
                        .header(AUTH, admin.web()))
                .andExpect(status().isOk());
        createViaApi(admin, "t3-" + shortId(), "T3", "ADMIN", orgA, null, null);
        createViaApi(admin, "t4-" + shortId(), "T4", "USER", orgB, deptQ, null);
        createViaApi(admin, "t5-" + shortId(), "T5", "USER", orgB, deptQ, null);
        createViaApi(admin, "t6-" + shortId(), "T6", "USER", null, null, null);
        String blankOrgUser = createViaApi(admin, "t7-" + shortId(), "T7", "USER", null, deptQ, null);
        String orgDefId = jdbc.queryForObject(
                "select id from user_attribute_def where attribute_key = 'org'", String.class);
        jdbc.update("""
                insert into user_attribute_value (id, created_at, updated_at, user_id, attribute_id, value_text)
                values (?, current_timestamp, current_timestamp, ?, ?, '')
                """, UUID.randomUUID().toString(), blankOrgUser, orgDefId);

        Map<List<String>, Long> after = bucketCountsFromHttp(admin);

        assertThat(after.getOrDefault(Arrays.asList(orgA, deptP), 0L)
                - before.getOrDefault(Arrays.asList(orgA, deptP), 0L)).isEqualTo(2L);
        assertThat(after.getOrDefault(Arrays.asList(orgA, null), 0L)
                - before.getOrDefault(Arrays.asList(orgA, null), 0L)).isEqualTo(1L);
        assertThat(after.getOrDefault(Arrays.asList(orgB, deptQ), 0L)
                - before.getOrDefault(Arrays.asList(orgB, deptQ), 0L)).isEqualTo(2L);
        assertThat(after.getOrDefault(Arrays.asList(null, null), 0L)
                - before.getOrDefault(Arrays.asList(null, null), 0L)).isEqualTo(1L);
        assertThat(after.getOrDefault(Arrays.asList(null, deptQ), 0L)
                - before.getOrDefault(Arrays.asList(null, deptQ), 0L)).isEqualTo(1L);
        long totalBefore = before.values().stream().mapToLong(Long::longValue).sum();
        long totalAfter = after.values().stream().mapToLong(Long::longValue).sum();
        assertThat(totalAfter - totalBefore).isEqualTo(7L);
        assertThat(totalAfter).isEqualTo(jdbc.queryForObject("select count(*) from users", Long.class));

        User actor = new User();
        actor.setId(admin.userId());
        actor.setName(admin.login());
        actor.setRole(UserRole.ADMIN);
        RequestContext.setUser(actor);
        try {
            List<UserDepartmentCountVO> tree = userAccountService.departmentTree();
            assertThat(tree).hasSize(after.size());
            Comparator<String> textOrder = Comparator.nullsLast(
                    String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder()));
            Comparator<UserDepartmentCountVO> expectedOrder = Comparator
                    .comparing(UserDepartmentCountVO::org, textOrder)
                    .thenComparing(UserDepartmentCountVO::dept, textOrder);
            List<UserDepartmentCountVO> sortedCopy = tree.stream().sorted(expectedOrder).toList();
            assertThat(tree).containsExactlyElementsOf(sortedCopy);

            PageReq pageReq = new PageReq();
            pageReq.setPage(1);
            pageReq.setSize(100);
            for (UserDepartmentCountVO vo : tree) {
                PageResponse<UserAccountVO> page = userAccountService.listUsers(pageReq, null, null, null, null,
                        vo.org(), vo.dept(), vo.org() == null, vo.dept() == null);
                assertThat(page.getTotal())
                        .as("listUsers total for bucket org=%s dept=%s", vo.org(), vo.dept())
                        .isEqualTo(vo.userCount());
            }
            PageResponse<UserAccountVO> allUsers = userAccountService.listUsers(
                    pageReq, null, null, null, null, null, null, false, false);
            assertThat(allUsers.getTotal()).isEqualTo(totalAfter);
        } finally {
            RequestContext.clear();
        }
    }

    private Map<List<String>, Long> bucketCountsFromHttp(Session admin) throws Exception {
        MvcResult result = http.perform(get("/v1/users/department-tree").header(AUTH, admin.web()))
                .andExpect(status().isOk())
                .andReturn();
        List<Map<String, Object>> rows = JsonPath.read(result.getResponse().getContentAsString(), "$");
        Map<List<String>, Long> counts = new HashMap<>();
        for (Map<String, Object> row : rows) {
            String org = (String) row.get("org");
            String dept = (String) row.get("dept");
            long count = ((Number) row.get("user_count")).longValue();
            List<String> key = Arrays.asList(org, dept);
            assertThat(counts.put(key, count)).as("unique bucket org=%s dept=%s", org, dept).isNull();
        }
        return counts;
    }

    private Session account(UserRole role) throws Exception {
        String login = "acc-" + role.name().toLowerCase(Locale.ROOT) + "-" + shortId();
        return accountWithLogin(login, login, role, UserStatus.ACTIVE);
    }

    private Session accountWithLogin(String login, String displayName, UserRole role, UserStatus status)
            throws Exception {
        User user = new User();
        user.setName(login);
        user.setDisplayName(displayName);
        user.setRole(role);
        UserPO saved = users.save(UserMapper.toUserPO(user, passwordEncoder.encode(DEFAULT_PASSWORD)));
        if (status != UserStatus.ACTIVE) {
            saved.setStatus(status);
            users.saveAndFlush(saved);
        }
        String web = null;
        if (status == UserStatus.ACTIVE) {
            web = "Bearer " + login(login, DEFAULT_PASSWORD);
        }
        String api = "Bearer " + apiKeys.create(saved.getId(), "account test", null).plaintext();
        return new Session(saved.getId(), login, DEFAULT_PASSWORD, web, api);
    }

    private String createViaApi(Session admin, String login, String displayName, String role,
                                String org, String dept, List<String> groupIds) throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", login);
        request.put("display_name", displayName);
        request.put("password", "InitPass123");
        request.put("role", role);
        request.put("org", org);
        request.put("dept", dept);
        request.put("group_ids", groupIds);
        MvcResult created = http.perform(json(post("/v1/users"), request)
                        .header(AUTH, admin.web()))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(created.getResponse().getContentAsString(), "$.id");
    }

    private String createGroup(Session admin, String name) throws Exception {
        MvcResult result = http.perform(json(post("/v1/user-groups"), Map.of("name", name))
                        .header(AUTH, admin.web()))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    private String attributeDefId(Session admin, String key) throws Exception {
        MvcResult result = http.perform(get("/v1/user-attribute-defs").header(AUTH, admin.web()))
                .andExpect(status().isOk())
                .andReturn();
        List<Map<String, Object>> defs = JsonPath.read(result.getResponse().getContentAsString(), "$");
        return defs.stream()
                .filter(def -> key.equals(def.get("key")))
                .map(def -> (String) def.get("id"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing attribute definition: " + key));
    }

    private AdminAuditLogPO singleAudit(String userId, AuditAction action) {
        List<AdminAuditLogPO> rows = auditLogs.findByTargetTypeAndTargetIdOrderByCreatedAtAsc(
                AuditTargetType.USER, userId);
        List<AdminAuditLogPO> matched = rows.stream().filter(row -> row.getAction() == action).toList();
        assertThat(matched).as("audit rows for USER %s %s", userId, action).hasSize(1);
        return matched.getFirst();
    }

    private String login(String login, String password) throws Exception {
        MvcResult result = attemptLogin(login, password)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.token");
    }

    private ResultActions attemptLogin(String login, String password) throws Exception {
        return http.perform(post("/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"type":"local","name":"%s","password":"%s"}
                        """.formatted(login, password)));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, Object body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(body));
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private record Session(String userId, String login, String password, String web, String api) {
    }
}
