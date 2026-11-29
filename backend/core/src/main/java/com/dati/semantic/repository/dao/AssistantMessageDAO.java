package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.AssistantMessagePO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AssistantMessageDAO extends JpaRepository<AssistantMessagePO, String> {
    List<AssistantMessagePO> findBySessionIdOrderByCreatedAtAsc(String sessionId);

    void deleteBySessionId(String sessionId);
}
