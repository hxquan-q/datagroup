package com.dati.auth.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;

import java.nio.charset.StandardCharsets;

/**
 * Shared password rule for account creation, import, reset and self-service change: at least eight
 * characters and at most 72 bytes in UTF-8, the limit accepted by BCrypt.
 */
public final class PasswordPolicy {

    public static final int MIN_CHARACTERS = 8;
    public static final int MAX_UTF8_BYTES = 72;
    private static final String MESSAGE =
            "password must be at least " + MIN_CHARACTERS + " characters and at most " + MAX_UTF8_BYTES + " UTF-8 bytes";

    private PasswordPolicy() {
    }

    public static boolean isValid(String password) {
        if (password == null || password.isEmpty()) {
            return false;
        }
        if (password.codePointCount(0, password.length()) < MIN_CHARACTERS) {
            return false;
        }
        return password.getBytes(StandardCharsets.UTF_8).length <= MAX_UTF8_BYTES;
    }

    public static void requireValid(String password) {
        if (!isValid(password)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, MESSAGE);
        }
    }
}
