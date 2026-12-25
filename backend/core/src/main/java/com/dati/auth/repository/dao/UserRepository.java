package com.dati.auth.repository.dao;

import com.dati.auth.domain.model.UserRole;
import com.dati.auth.repository.po.UserPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<UserPO, String> {

    Optional<UserPO> findByName(String name);

    boolean existsByName(String name);

    boolean existsByRole(UserRole role);

    List<UserPO> findByNameContainingIgnoreCaseOrDisplayNameContainingIgnoreCase(String name, String displayName);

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
