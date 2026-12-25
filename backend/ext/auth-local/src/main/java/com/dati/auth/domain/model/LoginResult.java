package com.dati.auth.domain.model;

/** Outcome of one login attempt, recorded in the login log. */
public enum LoginResult {
    SUCCESS,
    BAD_PASSWORD,
    UNKNOWN_USER,
    LOCKED,
    DISABLED
}
