package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.AssistantProposalPO;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface AssistantProposalDAO extends JpaRepository<AssistantProposalPO, String> {
    List<AssistantProposalPO> findByConversationIdOrderByCreatedAtAsc(String conversationId);

    List<AssistantProposalPO> findByTurnIdAndStatusNotOrderByCreatedAtAsc(String turnId, AssistantProposalPO.Status status);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE AssistantProposalPO p SET p.status = :replacement WHERE p.turnId = :turnId AND p.status = :expected")
    int transitionTurnProposals(String turnId, AssistantProposalPO.Status expected, AssistantProposalPO.Status replacement);

    void deleteByConversationIdAndStatusNot(String conversationId, AssistantProposalPO.Status status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM AssistantProposalPO p WHERE p.id = :id AND p.createdBy = :userId")
    Optional<AssistantProposalPO> lockOwned(String id, String userId);
}
