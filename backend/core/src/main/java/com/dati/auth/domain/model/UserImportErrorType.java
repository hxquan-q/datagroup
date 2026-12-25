package com.dati.auth.domain.model;

/** Row-level validation failure reported by the user import preview and by an AUTH013 rejection. */
public enum UserImportErrorType {
    /** A required column is empty. */
    REQUIRED,
    /** A value exceeds the column's maximum length. */
    TOO_LONG,
    /** The login name already belongs to an account. */
    NAME_EXISTS,
    /** The normalized login name appears on more than one row of the file. */
    NAME_DUPLICATED,
    /** The initial password violates the shared password policy. */
    PASSWORD_INVALID,
    /** The role is neither ADMIN nor USER. */
    ROLE_UNKNOWN,
    /** A named user group does not exist; import never creates groups. */
    GROUP_NOT_FOUND,
    /** The login name or initial password is a numeric cell, which loses leading zeros. */
    NOT_TEXT,
    /** A profile attribute contains characters the attribute store rejects. */
    INVALID_VALUE
}
