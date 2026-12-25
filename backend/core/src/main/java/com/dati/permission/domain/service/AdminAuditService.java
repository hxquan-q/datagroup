package com.dati.permission.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.model.AdminAuditLog;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.repository.dao.AdminAuditLogDAO;
import com.dati.permission.repository.mapper.AdminAuditLogMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Append-only trail of administrative operations. The operator and client addresses are read from the
 * request context; values are stored as JSON and callers keep secrets out of them.
 */
@Service
public class AdminAuditService {

    private final AdminAuditLogDAO auditLogDAO;

    public AdminAuditService(AdminAuditLogDAO auditLogDAO) {
        this.auditLogDAO = auditLogDAO;
    }

    /** Writes one entry in the caller's transaction; a caller rollback discards the entry. */
    @Transactional
    public void record(AuditTargetType targetType, String targetId, String targetKey,
                       AuditAction action, Object oldValue, Object newValue) {
        save(targetType, targetId, targetKey, action, oldValue, newValue);
    }

    /** Writes one entry in an independent transaction that commits before this method returns. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordInNewTransaction(AuditTargetType targetType, String targetId, String targetKey,
                                       AuditAction action, Object oldValue, Object newValue) {
        save(targetType, targetId, targetKey, action, oldValue, newValue);
    }

    private void save(AuditTargetType targetType, String targetId, String targetKey,
                      AuditAction action, Object oldValue, Object newValue) {
        AdminAuditLog log = new AdminAuditLog();
        log.setTargetType(targetType);
        log.setTargetId(targetId);
        log.setTargetKey(targetKey);
        log.setAction(action);
        log.setOldValue(oldValue == null ? null : JsonUtils.toJson(oldValue));
        log.setNewValue(newValue == null ? null : JsonUtils.toJson(newValue));
        User operator = RequestContext.getUser();
        if (operator != null) {
            log.setOperatorId(operator.getId());
            log.setOperatorName(operator.getName());
        }
        RequestContext.ClientCall clientCall = RequestContext.clientCall();
        if (clientCall != null) {
            log.setClientIp(clientCall.clientIp());
            log.setPeerIp(clientCall.peerIp());
        }
        auditLogDAO.save(AdminAuditLogMapper.toPO(log));
    }
}
