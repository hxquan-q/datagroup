package com.dati.auth;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.UserPO;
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
import org.springframework.beans.factory.annotation.Value;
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

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:password-change;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@DisplayName("Self-service password change integration tests")
class PasswordChangeIntegrationTest {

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

    @Value("${dati.auth.login-lock.max-failed-attempts:5}")
    private int maxFailedAttempts;

    @Value("${dati.auth.login-lock.duration-minutes:15}")
    private long lockDurationMinutes;

    @AfterEach
    void clearRequestContext() {
        com.dati.base.RequestContext.clear();
    }

    @Test
    @DisplayName("First-login password change rotates the web token, clears the flag and keeps API keys")
    void firstLoginPasswordChangeRotatesTokenAndKeepsApiKeys() throws Exception {
        Session target = account("OldPass123", true);
        String oldWeb = target.web();

        http.perform(get("/v1/auth/me").header(AUTH, oldWeb))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.password_change_required").value(true));

        changePassword(oldWeb, "WrongPass1", "NewPass123")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUTH011"));
        assertThat(jdbc.queryForObject("select failed_login_count from users where id = ?", Integer.class,
                target.userId())).isEqualTo(1);
        http.perform(get("/v1/auth/me").header(AUTH, oldWeb)).andExpect(status().isOk());

        changePassword(oldWeb, "OldPass123", "Short1")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));
        changePassword(oldWeb, "OldPass123", "a".repeat(73))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"));
        assertThat(jdbc.queryForObject("select failed_login_count from users where id = ?", Integer.class,
                target.userId())).isEqualTo(1);
        http.perform(get("/v1/auth/me").header(AUTH, oldWeb)).andExpect(status().isOk());

        MvcResult changed = changePassword(oldWeb, "OldPass123", "NewPass123")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();
        String newToken = JsonPath.read(changed.getResponse().getContentAsString(), "$.token");
        assertThat(newToken).isNotEqualTo(target.web().substring("Bearer ".length()));

        Map<String, Object> row = jdbc.queryForMap(
                "select credential_version, must_change_password, failed_login_count from users where id = ?",
                target.userId());
        assertThat(row.get("CREDENTIAL_VERSION")).isEqualTo(1);
        assertThat(row.get("MUST_CHANGE_PASSWORD")).isEqualTo(false);
        assertThat(row.get("FAILED_LOGIN_COUNT")).isEqualTo(0);

        http.perform(get("/v1/auth/me").header(AUTH, oldWeb))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH002"));
        http.perform(get("/v1/auth/me").header(AUTH, "Bearer " + newToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(target.login()))
                .andExpect(jsonPath("$.display_name").value(target.displayName()))
                .andExpect(jsonPath("$.password_change_required").value(false));
        http.perform(get("/v1/auth/me").header(AUTH, target.api()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(target.login()));

        attemptLogin(target.login(), "OldPass123")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH001"));
        String relogin = login(target.login(), "NewPass123");
        http.perform(get("/v1/auth/me").header(AUTH, "Bearer " + relogin))
                .andExpect(status().isOk());

        List<AdminAuditLogPO> audits = auditLogs.findByTargetTypeAndTargetIdOrderByCreatedAtAsc(
                AuditTargetType.USER, target.userId());
        List<AdminAuditLogPO> changes = audits.stream()
                .filter(row1 -> row1.getAction() == AuditAction.CHANGE_PASSWORD).toList();
        assertThat(changes).hasSize(1);
        AdminAuditLogPO audit = changes.getFirst();
        assertThat(audit.getTargetKey()).isEqualTo(target.login());
        assertThat(audit.getOperatorId()).isEqualTo(target.userId());
        assertThat(audit.getOperatorName()).isEqualTo(target.login());
        assertThat(audit.getNewValue()).contains("must_change_password", "false");
        for (AdminAuditLogPO row1 : audits) {
            String values = String.valueOf(row1.getOldValue()) + "|" + String.valueOf(row1.getNewValue());
            assertThat(values).doesNotContain("OldPass123", "NewPass123", "$2a$", "$2b$", newToken);
        }
    }

    @Test
    @DisplayName("An API-key identity can change the password and keeps its own key working")
    void apiKeyIdentityCanChangePasswordAndKeepsItsOwnKey() throws Exception {
        Session target = account("OldPass123", false);

        changePassword(target.api(), "WrongPass1", "NewPass123")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUTH011"));

        MvcResult changed = changePassword(target.api(), "OldPass123", "NewPass123")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();
        String newToken = JsonPath.read(changed.getResponse().getContentAsString(), "$.token");

        http.perform(get("/v1/auth/me").header(AUTH, target.api()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(target.login()));
        http.perform(get("/v1/auth/me").header(AUTH, "Bearer " + newToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.password_change_required").value(false));
        assertThat(jdbc.queryForObject("select credential_version from users where id = ?", Integer.class,
                target.userId())).isEqualTo(1);

        attemptLogin(target.login(), "OldPass123")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH001"));
        login(target.login(), "NewPass123");
    }

    @Test
    @DisplayName("Password change requires authentication and complete fields")
    void passwordChangeRequiresAuthenticationAndFields() throws Exception {
        http.perform(json(put("/v1/auth/password"),
                        Map.of("current_password", "OldPass123", "new_password", "NewPass123")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH009"));

        Session target = account("OldPass123", false);
        changePassword(target.web(), "OldPass123", "")
                .andExpect(status().isBadRequest());
        http.perform(put("/v1/auth/password")
                        .header(AUTH, target.web())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("select credential_version from users where id = ?", Integer.class,
                target.userId())).isZero();
    }

    @Test
    @DisplayName("Repeated wrong current passwords from a web session count toward the lock and are logged")
    void webPasswordChangeFailuresAreCountedLockedAndLogged() throws Exception {
        Session target = account("OldPass123", false);

        assertPasswordChangeFailuresLockAccount(target.web(), target);
        assertThat(jdbc.queryForObject("select count(*) from api_key where user_id = ?", Long.class,
                target.userId())).isOne();
    }

    @Test
    @DisplayName("Repeated wrong current passwords from an API key count toward the same lock and are logged")
    void apiKeyPasswordChangeFailuresAreCountedLockedAndLogged() throws Exception {
        Session target = account("OldPass123", false);

        assertPasswordChangeFailuresLockAccount(target.api(), target);
        assertThat(jdbc.queryForObject("select count(*) from api_key where user_id = ?", Long.class,
                target.userId())).isOne();
    }

    @Test
    @DisplayName("An administrator marked for a required password change can change their own password")
    void administratorWithRequiredPasswordChangeCanChangeOwnPassword() throws Exception {
        Session admin = account("OldPass123", true, UserRole.ADMIN);
        http.perform(get("/v1/auth/me").header(AUTH, admin.web()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.password_change_required").value(true));

        MvcResult changed = changePassword(admin.web(), "OldPass123", "NewPass123")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();
        String newToken = JsonPath.read(changed.getResponse().getContentAsString(), "$.token");

        http.perform(get("/v1/auth/me").header(AUTH, "Bearer " + newToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.password_change_required").value(false));
        http.perform(get("/v1/auth/me").header(AUTH, admin.web()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH002"));
    }

    private void assertPasswordChangeFailuresLockAccount(String authorization, Session target) throws Exception {
        Instant before = Instant.now();
        for (int attempt = 1; attempt <= maxFailedAttempts; attempt++) {
            changePassword(authorization, "WrongPass" + attempt, "NewPass123")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("AUTH011"));
            Map<String, Object> row = jdbc.queryForMap(
                    "select failed_login_count, locked_until, credential_version from users where id = ?",
                    target.userId());
            if (attempt < maxFailedAttempts) {
                assertThat(((Number) row.get("FAILED_LOGIN_COUNT")).intValue()).isEqualTo(attempt);
                assertThat(row.get("LOCKED_UNTIL")).isNull();
            } else {
                assertThat(((Number) row.get("FAILED_LOGIN_COUNT")).intValue()).isZero();
                assertThat(row.get("LOCKED_UNTIL")).isNotNull();
            }
            assertThat(((Number) row.get("CREDENTIAL_VERSION")).intValue()).isZero();
            assertThat(loginLogCount(target.userId(), "BAD_PASSWORD")).isEqualTo(attempt);
        }
        Instant after = Instant.now();
        UserPO locked = users.findById(target.userId()).orElseThrow();
        assertThat(locked.getLockedUntil()).isBetween(
                before.plus(lockDurationMinutes, ChronoUnit.MINUTES),
                after.plus(lockDurationMinutes, ChronoUnit.MINUTES));

        changePassword(authorization, "OldPass123", "NewPass123")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AUTH011"));

        UserPO stillLocked = users.findById(target.userId()).orElseThrow();
        assertThat(stillLocked.getFailedLoginCount()).isZero();
        assertThat(stillLocked.getLockedUntil()).isEqualTo(locked.getLockedUntil());
        assertThat(stillLocked.getCredentialVersion()).isZero();
        assertThat(loginLogCount(target.userId(), "LOCKED")).isOne();
        assertThat(auditLogs.findByTargetTypeAndTargetIdOrderByCreatedAtAsc(AuditTargetType.USER, target.userId()))
                .extracting(AdminAuditLogPO::getAction)
                .doesNotContain(AuditAction.CHANGE_PASSWORD);
    }

    private long loginLogCount(String userId, String result) {
        return jdbc.queryForObject("select count(*) from login_log where user_id = ? and result = ?",
                Long.class, userId, result);
    }

    private Session account(String password, boolean mustChangePassword) throws Exception {
        return account(password, mustChangePassword, UserRole.USER);
    }

    private Session account(String password, boolean mustChangePassword, UserRole role) throws Exception {
        String login = "pw-" + UUID.randomUUID().toString().substring(0, 8);
        String displayName = "Password User " + login.substring(3);
        User user = new User();
        user.setName(login);
        user.setDisplayName(displayName);
        user.setRole(role);
        UserPO saved = users.save(UserMapper.toUserPO(user, passwordEncoder.encode(password)));
        saved.setMustChangePassword(mustChangePassword);
        users.saveAndFlush(saved);
        String web = "Bearer " + login(login, password);
        String api = "Bearer " + apiKeys.create(saved.getId(), "password change test", null).plaintext();
        return new Session(saved.getId(), login, displayName, web, api);
    }

    private ResultActions changePassword(String authorization, String currentPassword, String newPassword)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("current_password", currentPassword);
        body.put("new_password", newPassword);
        return http.perform(json(put("/v1/auth/password"), body).header(AUTH, authorization));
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

    private record Session(String userId, String login, String displayName, String web, String api) {
    }
}
