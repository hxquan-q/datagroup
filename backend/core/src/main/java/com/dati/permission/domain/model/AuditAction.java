package com.dati.permission.domain.model;

/** Operation recorded in the admin audit log. */
public enum AuditAction {
    CREATE,
    UPDATE,
    DELETE,
    ENABLE,
    DISABLE,
    TEST_CONNECTION,
    EXPORT,
    ROTATE_ACCESS_KEY,
    RESET_PASSWORD,
    CHANGE_PASSWORD
}
