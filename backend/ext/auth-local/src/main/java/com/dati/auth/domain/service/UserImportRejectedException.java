package com.dati.auth.domain.service;

import com.dati.auth.server.pojo.UserImportRowError;

import java.util.List;

/** Raised when an import file fails row validation; carries every row error for the AUTH013 response. */
public class UserImportRejectedException extends RuntimeException {

    private final List<UserImportRowError> errors;

    public UserImportRejectedException(List<UserImportRowError> errors) {
        super("user import rejected with " + errors.size() + " error(s)");
        this.errors = List.copyOf(errors);
    }

    public List<UserImportRowError> getErrors() {
        return errors;
    }
}
