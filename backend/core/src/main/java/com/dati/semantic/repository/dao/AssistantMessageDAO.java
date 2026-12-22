package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.AssistantMessagePO;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface AssistantMessageDAO extends JpaRepository<AssistantMessagePO, String> {
    List<AssistantMessagePO> findBySessionIdOrderByCreatedAtAsc(String sessionId);

    Optional<AssistantMessagePO> findFirstBySessionIdAndRoleOrderByCreatedAtDesc(String sessionId, String role);

    @Query("""
        select case when count(m) > 0 then true else false end from AssistantMessagePO m, AssistantSessionPO s
        where m.id = :id and m.sessionId = :sessionId and s.id = m.sessionId and s.createdBy = :userId
          and m.attemptId = :attemptId and m.attemptExpiresAt > :now
        """)
    boolean hasActiveAttempt(String id, String sessionId, String userId, String attemptId, Instant now);

    @Query("""
        select m.sessionId from AssistantMessagePO m, AssistantSessionPO s
        where m.id = :id and m.role = 'assistant' and s.id = m.sessionId and s.createdBy = :userId
        """)
    Optional<String> findOwnedReplySession(String id, String userId);

    @Query("""
        select m.sessionId from AssistantMessagePO m, AssistantSessionPO s
        where m.id = :id and m.role = 'user' and m.sessionId = s.id and s.createdBy = :userId
        """)
    Optional<String> findOwnedPromptSession(String id, String userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from AssistantMessagePO m where m.id = :id and m.sessionId = :sessionId and m.role = 'assistant'")
    Optional<AssistantMessagePO> lockReply(String id, String sessionId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from AssistantMessagePO m where m.id = :id and m.sessionId = :sessionId and m.role = 'user'")
    Optional<AssistantMessagePO> lockPrompt(String id, String sessionId);

    void deleteBySessionId(String sessionId);
}
