package com.dati.auth.domain.service;

import com.dati.auth.authentication.LocalAuthenticationProvider;
import com.dati.auth.authentication.LoginContext;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.LoginResult;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.repository.dao.LoginLogRepository;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.LoginLogPO;
import com.dati.auth.repository.po.UserPO;
import com.dati.auth.server.pojo.LoginRequest;
import com.dati.base.exception.DatiException;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DataJpaTest
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({LoginAttemptService.class, LoginAttemptServiceTest.ClockConfig.class})
@DisplayName("Login attempts, locking and login log persistence")
class LoginAttemptServiceTest {

    private static final Instant BASE = Instant.parse("2026-12-26T10:00:00Z");
    private static final LoginContext CONTEXT =
            new LoginContext("203.0.113.10", "10.0.0.2", "QA-Agent/1.0");

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock loginAttemptTestClock() {
            return new MutableClock(BASE);
        }
    }

    @Autowired
    private UserRepository users;

    @Autowired
    private LoginLogRepository loginLogs;

    @Autowired
    private LoginAttemptService attempts;

    @Autowired
    private MutableClock clock;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager transactions;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private JwtTokenHelper tokens;
    private LocalAuthenticationProvider provider;

    @BeforeEach
    void setUp() {
        clock.set(BASE);
        tokens = mock(JwtTokenHelper.class);
        when(tokens.generateToken(anyString(), anyInt())).thenReturn("token");
        provider = new LocalAuthenticationProvider(users, tokens, encoder, attempts);
    }

    @Test
    @DisplayName("five wrong passwords lock the account for 15 minutes; the sixth attempt fails even with the correct password")
    void fiveWrongPasswordsLockUntilClockAdvances() {
        String name = uniqueName("lock");
        UserPO user = createUser(name, "Correct123", UserStatus.ACTIVE);

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> provider.login(
                    new LoginRequest("local", name, "WrongPass123"), CONTEXT))
                    .isInstanceOf(DatiException.class);
        }

        UserPO locked = users.findById(user.getId()).orElseThrow();
        assertThat(locked.getLockedUntil()).isEqualTo(BASE.plus(15, ChronoUnit.MINUTES));
        assertThat(locked.getFailedLoginCount()).isZero();
        assertThat(countLogs(name, LoginResult.BAD_PASSWORD)).isEqualTo(5);

        assertThatThrownBy(() -> provider.login(
                new LoginRequest("local", name, "Correct123"), CONTEXT))
                .isInstanceOf(DatiException.class);
        UserPO stillLocked = users.findById(user.getId()).orElseThrow();
        assertThat(stillLocked.getLastLoginAt()).isNull();
        assertThat(countLogs(name, LoginResult.LOCKED)).isEqualTo(1);

        clock.set(BASE.plus(15, ChronoUnit.MINUTES).plusSeconds(1));

        String token = provider.login(new LoginRequest("local", name, "Correct123"), CONTEXT);

        assertThat(token).isEqualTo("token");
        UserPO recovered = users.findById(user.getId()).orElseThrow();
        assertThat(recovered.getFailedLoginCount()).isZero();
        assertThat(recovered.getLockedUntil()).isNull();
        assertThat(recovered.getLastLoginAt()).isEqualTo(clock.instant());
        assertThat(countLogs(name, LoginResult.SUCCESS)).isEqualTo(1);
    }

    @Test
    @DisplayName("a failed login keeps its count and log after the login exception propagates")
    void failedLoginCountSurvivesLoginException() {
        String name = uniqueName("commit");
        UserPO user = createUser(name, "Correct123", UserStatus.ACTIVE);

        assertThatThrownBy(() -> provider.login(
                new LoginRequest("local", name, "WrongPass123"), CONTEXT))
                .isInstanceOf(DatiException.class);

        UserPO stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.getFailedLoginCount()).isEqualTo(1);
        LoginLogPO log = logFor(name, LoginResult.BAD_PASSWORD);
        assertThat(log.getUserId()).isEqualTo(user.getId());
        assertThat(log.getClientIp()).isEqualTo("203.0.113.10");
        assertThat(log.getPeerIp()).isEqualTo("10.0.0.2");
        assertThat(log.getUserAgent()).isEqualTo("QA-Agent/1.0");
    }

    @Test
    @DisplayName("every login outcome is recorded with the resolved source address")
    void recordsEveryLoginOutcome() {
        String activeName = uniqueName("active");
        UserPO active = createUser(activeName, "Correct123", UserStatus.ACTIVE);
        String disabledName = uniqueName("disabled");
        UserPO disabled = createUser(disabledName, "Correct123", UserStatus.DISABLED);
        String lockedName = uniqueName("locked");
        UserPO locked = createUser(lockedName, "Correct123", UserStatus.ACTIVE);
        locked = setLockedUntil(locked, BASE.plus(1, ChronoUnit.HOURS));
        String unknownName = uniqueName("unknown");

        assertThatThrownBy(() -> provider.login(
                new LoginRequest("local", unknownName, "WrongPass123"), CONTEXT))
                .isInstanceOf(DatiException.class);
        assertThatThrownBy(() -> provider.login(
                new LoginRequest("local", disabledName, "Correct123"), CONTEXT))
                .isInstanceOf(DatiException.class);
        assertThatThrownBy(() -> provider.login(
                new LoginRequest("local", lockedName, "Correct123"), CONTEXT))
                .isInstanceOf(DatiException.class);
        assertThatThrownBy(() -> provider.login(
                new LoginRequest("local", activeName, "WrongPass123"), CONTEXT))
                .isInstanceOf(DatiException.class);
        provider.login(new LoginRequest("local", activeName, "Correct123"), CONTEXT);

        assertLog(unknownName, LoginResult.UNKNOWN_USER, null);
        assertLog(disabledName, LoginResult.DISABLED, disabled.getId());
        assertLog(lockedName, LoginResult.LOCKED, locked.getId());
        assertLog(activeName, LoginResult.BAD_PASSWORD, active.getId());
        assertLog(activeName, LoginResult.SUCCESS, active.getId());
    }

    @Test
    @DisplayName("a successful login clears an expired lock and the failed count")
    void loginAfterLockExpiryClearsFailedState() {
        String name = uniqueName("expired");
        UserPO user = createUser(name, "Correct123", UserStatus.ACTIVE);
        user.setFailedLoginCount(5);
        user.setLockedUntil(BASE.minus(1, ChronoUnit.MINUTES));
        users.save(user);

        String token = provider.login(new LoginRequest("local", name, "Correct123"), CONTEXT);

        assertThat(token).isEqualTo("token");
        UserPO stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.getFailedLoginCount()).isZero();
        assertThat(stored.getLockedUntil()).isNull();
        assertThat(stored.getLastLoginAt()).isEqualTo(BASE);
    }

    @Test
    @DisplayName("a wrong password during an active lock does not extend the lock or count as a failure")
    void wrongPasswordDuringLockDoesNotExtendLock() {
        String name = uniqueName("locked-again");
        UserPO user = createUser(name, "Correct123", UserStatus.ACTIVE);

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> provider.login(
                    new LoginRequest("local", name, "WrongPass123"), CONTEXT))
                    .isInstanceOf(DatiException.class);
        }
        Instant originalLock = BASE.plus(15, ChronoUnit.MINUTES);
        clock.set(BASE.plus(5, ChronoUnit.MINUTES));

        assertThatThrownBy(() -> provider.login(
                new LoginRequest("local", name, "WrongPass123"), CONTEXT))
                .isInstanceOf(DatiException.class);

        UserPO stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.getLockedUntil()).isEqualTo(originalLock);
        assertThat(stored.getFailedLoginCount()).isZero();
        assertThat(countLogs(name, LoginResult.LOCKED)).isEqualTo(1);
        assertThat(countLogs(name, LoginResult.BAD_PASSWORD)).isEqualTo(5);
    }

    @Test
    @DisplayName("a successful login clears the failed count accumulated before it")
    void successfulLoginClearsEarlierFailedAttempts() {
        String name = uniqueName("recover");
        UserPO user = createUser(name, "Correct123", UserStatus.ACTIVE);

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> provider.login(
                    new LoginRequest("local", name, "WrongPass123"), CONTEXT))
                    .isInstanceOf(DatiException.class);
        }
        UserPO beforeSuccess = users.findById(user.getId()).orElseThrow();
        assertThat(beforeSuccess.getFailedLoginCount()).isEqualTo(3);

        String token = provider.login(new LoginRequest("local", name, "Correct123"), CONTEXT);

        assertThat(token).isEqualTo("token");
        UserPO stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.getFailedLoginCount()).isZero();
        assertThat(stored.getLockedUntil()).isNull();
        assertThat(stored.getLastLoginAt()).isEqualTo(BASE);
        assertThat(countLogs(name, LoginResult.BAD_PASSWORD)).isEqualTo(3);
        assertThat(countLogs(name, LoginResult.SUCCESS)).isEqualTo(1);
    }

    @Test
    @DisplayName("changing the password refuses an account locked concurrently after the lock check")
    void changePasswordRefusesAccountLockedMeanwhile() {
        String name = uniqueName("locked-change");
        UserPO created = createUser(name, "Correct123", UserStatus.ACTIVE);
        Instant lockedUntil = BASE.plus(15, ChronoUnit.MINUTES);
        UserPO user = setLockedUntil(created, lockedUntil);

        int updated = new TransactionTemplate(transactions).execute(status ->
                users.changePassword(user.getId(), encoder.encode("Changed456"), 0, BASE));

        assertThat(updated).isZero();
        UserPO stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.getPassword()).isEqualTo(user.getPassword());
        assertThat(stored.getCredentialVersion()).isZero();
        assertThat(stored.getLockedUntil()).isEqualTo(lockedUntil);
    }

    @Test
    @DisplayName("cleanup deletes only login log entries older than the retention window")
    void cleanupDeletesOnlyExpiredLoginLogs() {
        String oldName = uniqueName("old");
        String freshName = uniqueName("fresh");
        attempts.record(LoginResult.UNKNOWN_USER, oldName, null, CONTEXT);
        attempts.record(LoginResult.UNKNOWN_USER, freshName, null, CONTEXT);
        LoginLogPO oldLog = logFor(oldName, LoginResult.UNKNOWN_USER);
        LoginLogPO freshLog = logFor(freshName, LoginResult.UNKNOWN_USER);
        Instant now = BASE.plus(190, ChronoUnit.DAYS).plus(1, ChronoUnit.MINUTES);
        clock.set(now);
        setCreatedAt(oldLog.getId(), BASE);
        setCreatedAt(freshLog.getId(), now);

        attempts.cleanupExpiredLoginLogs();

        assertThat(loginLogs.findById(oldLog.getId())).isEmpty();
        assertThat(loginLogs.findById(freshLog.getId())).isPresent();
    }

    private UserPO createUser(String name, String password, UserStatus status) {
        User user = new User();
        user.setName(name);
        user.setDisplayName(name);
        user.setRole(UserRole.USER);
        UserPO po = UserMapper.toUserPO(user, encoder.encode(password));
        po.setStatus(status);
        return users.save(po);
    }

    private UserPO setLockedUntil(UserPO user, Instant lockedUntil) {
        user.setLockedUntil(lockedUntil);
        return users.save(user);
    }

    private long countLogs(String loginName, LoginResult result) {
        return loginLogs.findAll().stream()
                .filter(log -> loginName.equals(log.getLoginName()) && log.getResult() == result)
                .count();
    }

    private LoginLogPO logFor(String loginName, LoginResult result) {
        return loginLogs.findAll().stream()
                .filter(log -> loginName.equals(log.getLoginName()) && log.getResult() == result)
                .findFirst()
                .orElseThrow();
    }

    private void assertLog(String loginName, LoginResult result, String userId) {
        LoginLogPO log = logFor(loginName, result);
        assertThat(log.getUserId()).isEqualTo(userId);
        assertThat(log.getClientIp()).isEqualTo("203.0.113.10");
        assertThat(log.getPeerIp()).isEqualTo("10.0.0.2");
        assertThat(log.getUserAgent()).isEqualTo("QA-Agent/1.0");
    }

    private void setCreatedAt(String id, Instant createdAt) {
        TransactionTemplate transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> entityManager.createQuery(
                        "update LoginLogPO l set l.createdAt = :createdAt where l.id = :id")
                .setParameter("createdAt", createdAt)
                .setParameter("id", id)
                .executeUpdate());
    }

    private static String uniqueName(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    static final class MutableClock extends Clock {

        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
