package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.AssistantSessionPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AssistantSessionDAO extends JpaRepository<AssistantSessionPO, String> {
    List<AssistantSessionPO> findByCreatedByOrderByUpdatedAtDesc(String createdBy);

}
