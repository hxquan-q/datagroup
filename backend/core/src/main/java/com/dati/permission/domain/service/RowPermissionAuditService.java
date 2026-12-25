package com.dati.permission.domain.service;

import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.RowPermissionChangedEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Audit trail entry point for attribute and row policy changes.
 * Attribute value entries use the user id as target id and the attribute key as target key.
 * Every recorded change is also published as a {@link RowPermissionChangedEvent}.
 */
@Service
public class RowPermissionAuditService {

    private final AdminAuditService adminAuditService;
    private final ApplicationEventPublisher events;

    public RowPermissionAuditService(AdminAuditService adminAuditService, ApplicationEventPublisher events) {
        this.adminAuditService = adminAuditService;
        this.events = events;
    }

    @Transactional
    public void record(AuditTargetType targetType, String targetId, String targetKey,
                       AuditAction action, Object oldValue, Object newValue) {
        adminAuditService.record(targetType, targetId, targetKey, action, oldValue, newValue);
        events.publishEvent(new RowPermissionChangedEvent());
    }
}
