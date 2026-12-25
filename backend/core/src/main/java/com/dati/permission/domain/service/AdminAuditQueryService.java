package com.dati.permission.domain.service;

import com.dati.base.pojo.BasePO;
import com.dati.permission.domain.model.AdminAuditLog;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.repository.dao.AdminAuditLogDAO;
import com.dati.permission.repository.mapper.AdminAuditLogMapper;
import com.dati.permission.repository.po.AdminAuditLogPO;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Read-only queries over the admin audit trail. */
@Service
public class AdminAuditQueryService {

    private static final char LIKE_ESCAPE = '!';

    private final AdminAuditLogDAO auditLogDAO;

    public AdminAuditQueryService(AdminAuditLogDAO auditLogDAO) {
        this.auditLogDAO = auditLogDAO;
    }

    /**
     * Filters are all optional; {@code operator} matches the operator id exactly or the operator name by
     * substring, {@code keyword} matches target key, target id or operator name, and the time range is inclusive.
     */
    @Transactional(readOnly = true)
    public Page<AdminAuditLog> search(AuditAction action, AuditTargetType targetType, String targetId,
                                      String operator, String keyword, Instant from, Instant to,
                                      Pageable pageable) {
        Specification<AdminAuditLogPO> specification =
                where(action, targetType, targetId, operator, keyword, from, to);
        return auditLogDAO.findAll(specification, pageable).map(AdminAuditLogMapper::toModel);
    }

    private static Specification<AdminAuditLogPO> where(AuditAction action, AuditTargetType targetType,
                                                        String targetId, String operator, String keyword,
                                                        Instant from, Instant to) {
        String targetIdValue = blankToNull(targetId);
        String operatorValue = blankToNull(operator);
        String operatorPattern = like(operatorValue);
        String keywordPattern = like(keyword);
        List<Specification<AdminAuditLogPO>> conditions = new ArrayList<>();
        if (action != null) {
            conditions.add((root, query, cb) ->
                cb.equal(root.get(AdminAuditLogPO.Fields.action), action));
        }
        if (targetType != null) {
            conditions.add((root, query, cb) ->
                cb.equal(root.get(AdminAuditLogPO.Fields.targetType), targetType));
        }
        if (targetIdValue != null) {
            conditions.add((root, query, cb) ->
                cb.equal(root.get(AdminAuditLogPO.Fields.targetId), targetIdValue));
        }
        if (operatorPattern != null) {
            conditions.add((root, query, cb) -> cb.or(
                cb.equal(root.get(AdminAuditLogPO.Fields.operatorId), operatorValue),
                cb.like(cb.lower(root.get(AdminAuditLogPO.Fields.operatorName)), operatorPattern, LIKE_ESCAPE)));
        }
        if (keywordPattern != null) {
            conditions.add((root, query, cb) -> cb.or(
                cb.like(cb.lower(root.get(AdminAuditLogPO.Fields.targetKey)), keywordPattern, LIKE_ESCAPE),
                cb.like(cb.lower(root.get(AdminAuditLogPO.Fields.targetId)), keywordPattern, LIKE_ESCAPE),
                cb.like(cb.lower(root.get(AdminAuditLogPO.Fields.operatorName)), keywordPattern, LIKE_ESCAPE)));
        }
        if (from != null) {
            conditions.add((root, query, cb) ->
                cb.greaterThanOrEqualTo(root.get(BasePO.Fields.createdAt), from));
        }
        if (to != null) {
            conditions.add((root, query, cb) ->
                cb.lessThanOrEqualTo(root.get(BasePO.Fields.createdAt), to));
        }
        return Specification.allOf(conditions);
    }

    /** Case-insensitive substring pattern with literal wildcards escaped; null when blank. */
    private static String like(String value) {
        String normalized = blankToNull(value);
        if (normalized == null) {
            return null;
        }
        String escaped = normalized.toLowerCase(Locale.ROOT)
            .replace("!", "!!")
            .replace("%", "!%")
            .replace("_", "!_");
        return "%" + escaped + "%";
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
