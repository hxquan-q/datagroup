package com.dati.auth.domain.service;

import com.dati.auth.authentication.LoginContext;
import com.dati.auth.domain.model.LoginResult;
import com.dati.auth.repository.dao.LoginLogRepository;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.po.LoginLogPO;
import com.dati.auth.repository.po.UserPO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Applies failed-login counting, account locking and login logging. Every entry is written in its own
 * transaction that commits before the login call throws, so a rejected login still keeps its record.
 */
@Slf4j
@Service
public class LoginAttemptService {

    private static final int LOGIN_NAME_LIMIT = 64;
    private static final int IP_LIMIT = 45;
    private static final int USER_AGENT_LIMIT = 512;
    private static final int DEFAULT_RETENTION_DAYS = 190;

    private final UserRepository userRepository;
    private final LoginLogRepository loginLogRepository;
    private final Clock clock;
    private final int maxFailedAttempts;
    private final long lockDurationMinutes;
    private final int retentionDays;

    public LoginAttemptService(UserRepository userRepository,
                               LoginLogRepository loginLogRepository,
                               Clock clock,
                               @Value("${dati.auth.login-lock.max-failed-attempts:5}") int maxFailedAttempts,
                               @Value("${dati.auth.login-lock.duration-minutes:15}") long lockDurationMinutes,
                               @Value("${dati.auth.login-log.retention-days:190}") int retentionDays) {
        this.userRepository = userRepository;
        this.loginLogRepository = loginLogRepository;
        this.clock = clock;
        this.maxFailedAttempts = maxFailedAttempts;
        this.lockDurationMinutes = lockDurationMinutes;
        this.retentionDays = retentionDays > 0 ? retentionDays : DEFAULT_RETENTION_DAYS;
    }

    /** Whether the account is inside an active lock period. */
    public boolean isLocked(UserPO user) {
        return user.getLockedUntil() != null && user.getLockedUntil().isAfter(clock.instant());
    }

    /**
     * Records one login attempt. A wrong password increments the failed count atomically and locks the
     * account for the configured duration once the threshold is reached; a successful login clears the
     * count and any lock and stamps the last login time.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(LoginResult result, String loginName, String userId, LoginContext context) {
        Instant now = clock.instant();
        LoginLogPO entry = new LoginLogPO();
        entry.setLoginName(loginName == null ? "" : truncate(loginName, LOGIN_NAME_LIMIT));
        entry.setUserId(userId);
        entry.setResult(result);
        entry.setClientIp(truncate(context.clientIp(), IP_LIMIT));
        entry.setPeerIp(truncate(context.peerIp(), IP_LIMIT));
        entry.setUserAgent(truncate(context.userAgent(), USER_AGENT_LIMIT));
        loginLogRepository.save(entry);

        if (userId == null) {
            return;
        }
        switch (result) {
            case BAD_PASSWORD -> {
                userRepository.incrementFailedLoginCount(userId, now);
                userRepository.lockAfterFailedAttempts(userId, maxFailedAttempts, now,
                        now.plus(lockDurationMinutes, ChronoUnit.MINUTES));
            }
            case SUCCESS -> userRepository.recordSuccessfulLogin(userId, now);
            default -> {
            }
        }
    }

    /** Deletes login log entries older than the configured retention window (runs daily at 03:45). */
    @Scheduled(cron = "0 45 3 * * ?")
    public int cleanupExpiredLoginLogs() {
        Instant cutoff = clock.instant().minus(retentionDays, ChronoUnit.DAYS);
        int deleted = loginLogRepository.deleteByCreatedAtBefore(cutoff);
        log.info("Cleaned up {} login log entries older than {} (retention: {} days)", deleted, cutoff, retentionDays);
        return deleted;
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() > maxLength ? value.substring(0, maxLength) : value;
    }
}
