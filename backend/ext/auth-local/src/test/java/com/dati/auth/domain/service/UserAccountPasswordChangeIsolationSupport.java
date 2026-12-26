package com.dati.auth.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.LoginResult;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.repository.dao.LoginLogRepository;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.LoginLogPO;
import com.dati.auth.repository.po.UserPO;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.UserAttributeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Pins the isolation-level behaviour of the re-read in {@code changeOwnPassword} after its update matches
 * zero rows: a lock committed by another transaction after the first read must be visible to the re-read.
 * A subclass supplies the database; the two transactions run serially on the same thread, and the lock is
 * committed from a {@code RepositoryHook} between the service's first read and its update.
 */
abstract class UserAccountPasswordChangeIsolationSupport {

    private static final String OLD_PASSWORD = "OldPass123";
    private static final String NEW_PASSWORD = "NewPass123";

    @MockitoBean protected PermissionService permissionService;
    @MockitoBean protected AdminAuditService adminAuditService;
    @MockitoBean protected UserAttributeService userAttributeService;
    @MockitoBean protected JwtTokenHelper jwtTokenHelper;

    @Autowired protected UserAccountService accounts;
    @Autowired protected UserRepository users;
    @Autowired protected LoginLogRepository loginLogs;
    @Autowired protected BCryptPasswordEncoder passwordEncoder;
    @Autowired protected PlatformTransactionManager transactions;
    @Autowired protected RepositoryHook repositoryHook;

    @Autowired private DataSource dataSource;
    protected JdbcTemplate jdbc;

    @BeforeEach
    void createJdbcTemplate() {
        jdbc = new JdbcTemplate(dataSource);
    }

    @AfterEach
    void clearRequestContext() {
        RequestContext.clear();
        repositoryHook.afterUserLookup(() -> { });
    }

    @Test
    @DisplayName("a lock committed after the first read is visible to the re-read: AUTH011 and a LOCKED login log")
    void lockCommittedAfterFirstReadIsReportedAsLocked() {
        String name = "isolated-" + UUID.randomUUID();
        UserPO account = createAccount(name);
        Instant lockedUntil = Instant.now().plus(15, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);

        AtomicBoolean lockCommitted = new AtomicBoolean();
        repositoryHook.afterUserLookup(() -> {
            if (lockCommitted.compareAndSet(false, true)) {
                lockAccount(account.getId(), lockedUntil);
            }
        });

        User current = new User();
        current.setId(account.getId());
        current.setName(name);
        current.setRole(UserRole.USER);
        RequestContext.setUser(current);

        DatiException error = assertThrows(DatiException.class,
                () -> accounts.changeOwnPassword(OLD_PASSWORD, NEW_PASSWORD));

        assertThat(error.getCode()).isEqualTo(ErrorCode.AUTH_CURRENT_PASSWORD_INCORRECT);
        assertThat(error.getStatus()).isEqualTo(400);
        List<LoginLogPO> logs = loginLogs.findAll().stream()
                .filter(log -> account.getId().equals(log.getUserId()))
                .toList();
        assertThat(logs).hasSize(1);
        assertThat(logs.get(0).getResult()).isEqualTo(LoginResult.LOCKED);
        assertThat(logs.get(0).getLoginName()).isEqualTo(name);
        UserPO stored = users.findById(account.getId()).orElseThrow();
        assertThat(stored.getLockedUntil()).isEqualTo(lockedUntil);
        assertThat(stored.getCredentialVersion()).isZero();
        assertThat(stored.getPassword()).isEqualTo(account.getPassword());
        assertThat(stored.getFailedLoginCount()).isZero();
    }

    private UserPO createAccount(String name) {
        User user = new User();
        user.setName(name);
        user.setDisplayName(name);
        user.setRole(UserRole.USER);
        UserPO po = UserMapper.toUserPO(user, passwordEncoder.encode(OLD_PASSWORD));
        po.setStatus(UserStatus.ACTIVE);
        return users.save(po);
    }

    private void lockAccount(String userId, Instant lockedUntil) {
        TransactionTemplate lock = new TransactionTemplate(transactions);
        lock.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        lock.executeWithoutResult(status -> {
            int rows = jdbc.update("update users set locked_until = ? where id = ?",
                    Timestamp.from(lockedUntil), userId);
            assertThat(rows).isEqualTo(1);
        });
    }

    /** Action to run after a {@code findById} on the user repository returns, before its caller continues. */
    static final class RepositoryHook {

        private Runnable afterLookup = () -> { };

        void afterUserLookup(Runnable action) {
            this.afterLookup = action;
        }

        void fireAfterLookup() {
            afterLookup.run();
        }
    }

    @TestConfiguration
    static class TestBeans {

        @Bean
        BCryptPasswordEncoder passwordEncoder() {
            return new BCryptPasswordEncoder(4);
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        RepositoryHook repositoryHook() {
            return new RepositoryHook();
        }

        /** Wraps the JPA repository so a test can commit another transaction right after a user lookup. */
        @Bean
        @Primary
        UserRepository interceptingUserRepository(@Qualifier("userRepository") UserRepository delegate,
                                                  RepositoryHook hook) {
            return (UserRepository) Proxy.newProxyInstance(
                    UserRepository.class.getClassLoader(),
                    new Class<?>[]{UserRepository.class},
                    (proxy, method, args) -> {
                        try {
                            return method.invoke(delegate, args);
                        } catch (InvocationTargetException e) {
                            throw e.getTargetException();
                        } finally {
                            if ("findById".equals(method.getName()) && args != null && args.length == 1) {
                                hook.fireAfterLookup();
                            }
                        }
                    });
        }
    }
}
