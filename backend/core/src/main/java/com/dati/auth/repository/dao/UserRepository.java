package com.dati.auth.repository.dao;

import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.repository.po.UserPO;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<UserPO, String>, JpaSpecificationExecutor<UserPO> {

    Optional<UserPO> findByName(String name);

    boolean existsByName(String name);

    /** Returns the stored login names among the given normalized names. */
    @Transactional(readOnly = true)
    @Query("SELECT u.name FROM UserPO u WHERE u.name IN :names")
    List<String> findNamesByNameIn(@Param("names") Collection<String> names);

    boolean existsByRole(UserRole role);

    /**
     * Active accounts whose login name or display name contains the keyword, case-insensitively.
     * The caller escapes LIKE wildcards with {@code !} so the keyword matches literally.
     */
    @Query("""
        SELECT u FROM UserPO u
        WHERE u.status = :status
          AND (lower(u.name) LIKE lower(concat('%', :keyword, '%')) ESCAPE '!'
               OR lower(u.displayName) LIKE lower(concat('%', :keyword, '%')) ESCAPE '!')
        ORDER BY u.name
        """)
    List<UserPO> searchByStatusAndKeyword(@Param("status") UserStatus status,
                                          @Param("keyword") String keyword);

    /**
     * Reads the active administrators while locking their rows, so concurrent demotions or
     * disablements cannot both pass the last-administrator check.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM UserPO u WHERE u.role = :role AND u.status = :status")
    List<UserPO> findByRoleAndStatusForUpdate(@Param("role") UserRole role,
                                              @Param("status") UserStatus status);

    /**
     * Reads a user with a row lock ({@code SELECT ... FOR UPDATE}). Under MySQL/MariaDB at
     * REPEATABLE READ or at the default READ COMMITTED isolation level, the locking read returns the
     * latest committed row even when the surrounding transaction already read the user from an
     * earlier snapshot, so callers classifying a concurrent write see what was committed. Under
     * PostgreSQL configured with REPEATABLE READ, a row changed by a concurrent transaction that
     * commits after the snapshot was taken raises a serialization failure (SQLSTATE 40001) on the
     * update or the locking read instead of returning the old snapshot; the transaction rolls back.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM UserPO u WHERE u.id = :id")
    Optional<UserPO> findByIdForUpdate(@Param("id") String id);

    /**
     * Replaces a user's password, bumps the credential version, clears failed-login state and marks
     * the next login as requiring a password change in one statement.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE UserPO u
        SET u.password = :passwordHash,
            u.credentialVersion = u.credentialVersion + 1,
            u.failedLoginCount = 0,
            u.lockedUntil = NULL,
            u.mustChangePassword = true,
            u.updatedBy = :actor,
            u.updatedAt = :now
        WHERE u.id = :userId
        """)
    int resetCredentials(@Param("userId") String userId,
                         @Param("passwordHash") String passwordHash,
                         @Param("actor") String actor,
                         @Param("now") Instant now);

    /**
     * Changes the password and bumps the credential version only when the stored version still matches
     * the version the caller verified and the account is not locked, so concurrent credential changes
     * do not reuse a version number and a lock set after the caller's check is not cleared. An unlocked
     * change clears the failed-login count and any expired lock, matching a successful login.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE UserPO u
        SET u.password = :passwordHash,
            u.credentialVersion = u.credentialVersion + 1,
            u.failedLoginCount = 0,
            u.lockedUntil = NULL,
            u.mustChangePassword = false,
            u.updatedBy = :userId,
            u.updatedAt = :now
        WHERE u.id = :userId AND u.credentialVersion = :expectedVersion
          AND (u.lockedUntil IS NULL OR u.lockedUntil <= :now)
        """)
    int changePassword(@Param("userId") String userId,
                       @Param("passwordHash") String passwordHash,
                       @Param("expectedVersion") int expectedVersion,
                       @Param("now") Instant now);

    /** Counts one wrong password for an account that is not currently locked. */
    @Modifying
    @Query("""
        UPDATE UserPO u SET u.failedLoginCount = u.failedLoginCount + 1
        WHERE u.id = :userId AND (u.lockedUntil IS NULL OR u.lockedUntil <= :now)
        """)
    int incrementFailedLoginCount(@Param("userId") String userId, @Param("now") Instant now);

    /**
     * Locks an unlocked account whose failed login count reached the threshold and resets the counter,
     * so the next lock period starts from zero failures.
     */
    @Modifying
    @Query("""
        UPDATE UserPO u SET u.lockedUntil = :lockedUntil, u.failedLoginCount = 0
        WHERE u.id = :userId AND u.failedLoginCount >= :threshold
          AND (u.lockedUntil IS NULL OR u.lockedUntil <= :now)
        """)
    int lockAfterFailedAttempts(@Param("userId") String userId,
                                @Param("threshold") int threshold,
                                @Param("now") Instant now,
                                @Param("lockedUntil") Instant lockedUntil);

    /** Clears failed login state and records the successful login time. */
    @Modifying
    @Query("""
        UPDATE UserPO u SET u.failedLoginCount = 0, u.lockedUntil = NULL, u.lastLoginAt = :now
        WHERE u.id = :userId
        """)
    int recordSuccessfulLogin(@Param("userId") String userId, @Param("now") Instant now);

}
