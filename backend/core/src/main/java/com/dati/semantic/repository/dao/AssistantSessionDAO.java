package com.dati.semantic.repository.dao;

import com.dati.semantic.repository.po.AssistantSessionPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface AssistantSessionDAO extends JpaRepository<AssistantSessionPO, String> {
    List<AssistantSessionPO> findByCreatedByOrderByUpdatedAtDesc(String createdBy);

    /** Bumps updatedAt so a resumed conversation floats to the top of the history list. */
    @Modifying
    @Query("update AssistantSessionPO s set s.updatedAt = :now where s.id = :id")
    void touch(@Param("id") String id, @Param("now") Instant now);
}
