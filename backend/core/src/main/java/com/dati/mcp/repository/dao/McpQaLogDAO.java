package com.dati.mcp.repository.dao;

import com.dati.mcp.repository.po.McpQaLogPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Repository
public interface McpQaLogDAO extends JpaRepository<McpQaLogPO, String>, JpaSpecificationExecutor<McpQaLogPO> {

    @Modifying
    @Transactional
    @Query("DELETE FROM McpQaLogPO l WHERE l.createdAt < :before")
    int deleteByCreatedAtBefore(@Param("before") Instant before);
}