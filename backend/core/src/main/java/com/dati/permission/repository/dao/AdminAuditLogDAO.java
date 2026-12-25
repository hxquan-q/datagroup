package com.dati.permission.repository.dao;

import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.repository.po.AdminAuditLogPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;

public interface AdminAuditLogDAO extends JpaRepository<AdminAuditLogPO, String>,
        JpaSpecificationExecutor<AdminAuditLogPO> {

    List<AdminAuditLogPO> findByTargetTypeAndTargetIdOrderByCreatedAtAsc(
            AuditTargetType targetType, String targetId);
}
