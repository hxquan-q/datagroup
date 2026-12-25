package com.dati.auth.repository.dao;

import com.dati.auth.repository.po.LoginLogPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Repository
public interface LoginLogRepository extends JpaRepository<LoginLogPO, String>, JpaSpecificationExecutor<LoginLogPO> {

    @Modifying
    @Transactional
    @Query("DELETE FROM LoginLogPO l WHERE l.createdAt < :before")
    int deleteByCreatedAtBefore(@Param("before") Instant before);
}
