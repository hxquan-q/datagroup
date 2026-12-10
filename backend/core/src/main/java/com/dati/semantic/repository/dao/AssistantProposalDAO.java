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
    List<AssistantProposalPO> findByTurnIdAndStatusNotOrderByCreatedAtAsc(String turnId, AssistantProposalPO.Status status);

    List<AssistantProposalPO> findByConversationIdAndStatusNotOrderByCreatedAtAsc(String conversationId,
                                                                                  AssistantProposalPO.Status status);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE AssistantProposalPO p SET p.status = :replacement WHERE p.turnId = :turnId AND p.status = :expected")
    int transitionTurnProposals(String turnId, AssistantProposalPO.Status expected, AssistantProposalPO.Status replacement);

    @Modifying(flushAutomatically = true)
    @Query("delete from AssistantProposalPO p where p.conversationId = :conversationId and p.status <> :status")
    void deleteByConversationIdAndStatusNot(String conversationId, AssistantProposalPO.Status status);

    @Modifying(flushAutomatically = true)
    @Query("delete from AssistantProposalPO p where p.turnId in :turnIds and p.status <> :status")
    void deleteByTurnIdsAndStatusNot(List<String> turnIds, AssistantProposalPO.Status status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM AssistantProposalPO p WHERE p.id = :id AND p.createdBy = :userId")
    Optional<AssistantProposalPO> lockOwned(String id, String userId);
}
