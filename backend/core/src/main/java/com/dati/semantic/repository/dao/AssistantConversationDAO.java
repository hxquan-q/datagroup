package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.AssistantConversationPO;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface AssistantConversationDAO extends JpaRepository<AssistantConversationPO, String> {
    List<AssistantConversationPO> findByCreatedByOrderByLastActivityDesc(String userId);

    Optional<AssistantConversationPO> findByIdAndCreatedBy(String id, String userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM AssistantConversationPO c WHERE c.id = :id AND c.createdBy = :userId")
    Optional<AssistantConversationPO> lockOwned(String id, String userId);
}
