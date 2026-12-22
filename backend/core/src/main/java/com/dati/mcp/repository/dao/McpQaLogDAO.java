package com.dati.mcp.repository.dao;

import com.dati.mcp.domain.model.McpQaTriageStatus;
import com.dati.mcp.repository.po.McpQaLogPO;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface McpQaLogDAO extends JpaRepository<McpQaLogPO, String>, JpaSpecificationExecutor<McpQaLogPO> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM McpQaLogPO l WHERE l.id = :id")
    Optional<McpQaLogPO> lockById(@Param("id") String id);

    Optional<McpQaLogPO> findBySourceMessageId(String sourceMessageId);

    List<McpQaLogPO> findByServiceIdAndIdIn(String serviceId, Collection<String> ids);

    @Modifying
    @Transactional
    @Query("DELETE FROM McpQaLogPO l WHERE l.createdAt < :before AND l.triageStatus <> :protectedStatus")
    int deleteExpiredExceptStatus(@Param("before") Instant before,
                                  @Param("protectedStatus") McpQaTriageStatus protectedStatus);

    @Query("SELECT l FROM McpQaLogPO l WHERE l.createdAt < :before AND l.triageStatus = :status")
    List<McpQaLogPO> findExpiredByStatus(@Param("before") Instant before,
                                         @Param("status") McpQaTriageStatus status);
}
