package com.dati.mcp.repository.dao;

import com.dati.mcp.repository.po.McpPromptPO;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;

public interface McpPromptDAO extends JpaRepository<McpPromptPO, String> {
    List<McpPromptPO> findAllByServiceIdOrderByCreatedAtDesc(String serviceId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<McpPromptPO> findByServiceIdAndId(String serviceId, String id);
    boolean existsByServiceIdAndName(String serviceId, String name);
    boolean existsByServiceIdAndNameAndIdNot(String serviceId, String name, String id);

    void deleteAllByServiceId(String serviceId);
}
