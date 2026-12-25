package com.dati.permission.repository.mapper;

import com.dati.permission.domain.model.AdminAuditLog;
import com.dati.permission.repository.po.AdminAuditLogPO;

public final class AdminAuditLogMapper {

    private AdminAuditLogMapper() {}

    public static AdminAuditLogPO toPO(AdminAuditLog log) {
        AdminAuditLogPO po = new AdminAuditLogPO();
        po.setId(log.getId());
        po.setTargetType(log.getTargetType());
        po.setTargetId(log.getTargetId());
        po.setTargetKey(log.getTargetKey());
        po.setAction(log.getAction());
        po.setOldValue(log.getOldValue());
        po.setNewValue(log.getNewValue());
        po.setOperatorId(log.getOperatorId());
        po.setOperatorName(log.getOperatorName());
        po.setClientIp(log.getClientIp());
        po.setPeerIp(log.getPeerIp());
        po.setCreatedAt(log.getCreatedAt());
        return po;
    }

    public static AdminAuditLog toModel(AdminAuditLogPO po) {
        AdminAuditLog log = new AdminAuditLog();
        log.setId(po.getId());
        log.setTargetType(po.getTargetType());
        log.setTargetId(po.getTargetId());
        log.setTargetKey(po.getTargetKey());
        log.setAction(po.getAction());
        log.setOldValue(po.getOldValue());
        log.setNewValue(po.getNewValue());
        log.setOperatorId(po.getOperatorId());
        log.setOperatorName(po.getOperatorName());
        log.setClientIp(po.getClientIp());
        log.setPeerIp(po.getPeerIp());
        log.setCreatedAt(po.getCreatedAt());
        return log;
    }
}
