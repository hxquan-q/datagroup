package com.dati.permission.server.pojo;

import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import lombok.Data;

import java.time.Instant;

@Data
public class AdminAuditLogVO {

    private String id;

    private Instant createdAt;

    private AuditTargetType targetType;

    private String targetId;

    private String targetKey;

    private AuditAction action;

    private String oldValue;

    private String newValue;

    private String operatorId;

    private String operatorName;

    private String clientIp;

    private String peerIp;
}
