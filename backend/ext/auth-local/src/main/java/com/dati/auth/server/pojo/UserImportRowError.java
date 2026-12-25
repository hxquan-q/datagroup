package com.dati.auth.server.pojo;

import com.dati.auth.domain.model.UserImportErrorType;

/** One validation failure on a row of the user import file; messages never contain passwords. */
public record UserImportRowError(int rowNumber, String column, UserImportErrorType type, String message) {
}
