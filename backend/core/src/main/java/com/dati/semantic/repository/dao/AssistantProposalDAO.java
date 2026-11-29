package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.AssistantProposalPO;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface AssistantProposalDAO extends JpaRepository<AssistantProposalPO, String> {
    List<AssistantProposalPO> findByConversationIdOrderByCreatedAtAsc(String conversationId);

    List<AssistantProposalPO> findByTurnIdAndStatus(String turnId, AssistantProposalPO.Status status);

    void deleteByConversationIdAndStatusNot(String conversationId, AssistantProposalPO.Status status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM AssistantProposalPO p WHERE p.id = :id AND p.createdBy = :userId")
    Optional<AssistantProposalPO> lockOwned(String id, String userId);
}
