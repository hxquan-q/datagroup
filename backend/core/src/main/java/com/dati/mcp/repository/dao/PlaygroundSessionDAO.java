package com.dati.mcp.repository.dao;

import com.dati.mcp.repository.po.PlaygroundSessionPO;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PlaygroundSessionDAO extends JpaRepository<PlaygroundSessionPO, String> {

    interface SessionHeader {
        String getId();
        String getTitle();
        Instant getUpdatedAt();
    }

    List<SessionHeader> findByUserIdAndServiceIdAndDeletedFalseOrderByUpdatedAtDesc(String userId, String serviceId);

    Optional<PlaygroundSessionPO> findByIdAndUserIdAndDeletedFalse(String id, String userId);
}
