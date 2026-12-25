package com.dati.permission.domain.model;

/** Kind of object recorded in the admin audit log. */
public enum AuditTargetType {
    ATTRIBUTE_DEF,
    ATTRIBUTE_VALUE,
    ROW_POLICY,
    DATA_SOURCE,
    SUBJECT,
    MCP_SERVICE
}
