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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Append-only trail of administrative operations. The operator and client addresses are read from the
 * request context; values are stored as JSON and callers keep secrets out of them.
 */
@Service
public class AdminAuditService {

    private static final int TARGET_ID_WIDTH = 64;
    private static final int TARGET_KEY_WIDTH = 256;
    private static final int OPERATOR_ID_WIDTH = 64;
    private static final int OPERATOR_NAME_WIDTH = 64;
    private static final String ACTIVE_TRANSACTION_MESSAGE =
        "recordInNewTransaction cannot run inside an active transaction: the outer transaction keeps its "
            + "database connection checked out while this method opens a second connection, which exhausts "
            + "the connection pool under concurrency. Finish the read work and exit the transaction before "
            + "writing the audit entry, or use record() to write inside the caller's transaction.";

    private final AdminAuditLogDAO auditLogDAO;
    private final TransactionTemplate newTransaction;

    public AdminAuditService(AdminAuditLogDAO auditLogDAO, PlatformTransactionManager transactionManager) {
        this.auditLogDAO = auditLogDAO;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Writes one entry in the caller's transaction; a caller rollback discards the entry. */
    @Transactional
    public void record(AuditTargetType targetType, String targetId, String targetKey,
                       AuditAction action, Object oldValue, Object newValue) {
        save(targetType, targetId, targetKey, action, oldValue, newValue);
    }

    /**
     * Writes one entry in an independent transaction that commits before this method returns.
     * Must not be called while the current thread has an active transaction: the outer transaction holds
     * its connection while the independent transaction opens another one, so concurrent callers can exhaust
     * the connection pool. Finish the transactional read and let that transaction end first, or use
     * {@link #record} to write inside the caller's transaction.
     */
    public void recordInNewTransaction(AuditTargetType targetType, String targetId, String targetKey,
                                       AuditAction action, Object oldValue, Object newValue) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(ACTIVE_TRANSACTION_MESSAGE);
        }
        newTransaction.executeWithoutResult(status ->
            save(targetType, targetId, targetKey, action, oldValue, newValue));
    }

    private void save(AuditTargetType targetType, String targetId, String targetKey,
                      AuditAction action, Object oldValue, Object newValue) {
        AdminAuditLog log = new AdminAuditLog();
        log.setTargetType(targetType);
        log.setTargetId(fit(targetId, TARGET_ID_WIDTH));
        log.setTargetKey(fit(targetKey, TARGET_KEY_WIDTH));
        log.setAction(action);
        log.setOldValue(oldValue == null ? null : JsonUtils.toJson(oldValue));
        log.setNewValue(newValue == null ? null : JsonUtils.toJson(newValue));
        User operator = RequestContext.getUser();
        if (operator != null) {
            log.setOperatorId(fit(operator.getId(), OPERATOR_ID_WIDTH));
            log.setOperatorName(fit(operator.getName(), OPERATOR_NAME_WIDTH));
        }
        RequestContext.ClientCall clientCall = RequestContext.clientCall();
        if (clientCall != null) {
            log.setClientIp(clientCall.clientIp());
            log.setPeerIp(clientCall.peerIp());
        }
        auditLogDAO.save(AdminAuditLogMapper.toPO(log));
    }

    /** Fits text to a column width: drops NUL and unpaired surrogates, then truncates without splitting a code point. */
    private static String fit(String value, int limit) {
        if (value == null) {
            return null;
        }
        StringBuilder fitted = new StringBuilder(Math.min(value.length(), limit));
        for (int offset = 0; offset < value.length() && fitted.length() < limit;) {
            int codePoint = value.codePointAt(offset);
            int chars = Character.charCount(codePoint);
            offset += chars;
            if (codePoint == 0 || (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE)) {
                continue;
            }
            if (fitted.length() + chars > limit) {
                break;
            }
            fitted.appendCodePoint(codePoint);
        }
        return fitted.toString();
    }
}
