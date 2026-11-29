package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.AssistantTurnPO;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AssistantTurnDAO extends JpaRepository<AssistantTurnPO, String> {
    List<AssistantTurnPO> findByConversationIdOrderByCreatedAtAscIdAsc(String conversationId);

    List<AssistantTurnPO> findTop11ByConversationIdAndStatusOrderByCreatedAtDescIdDesc(
        String conversationId, AssistantTurnPO.Status status);

    Optional<AssistantTurnPO> findFirstByConversationIdOrderByCreatedAtDescIdDesc(String conversationId);

    void deleteByConversationId(String conversationId);
}
