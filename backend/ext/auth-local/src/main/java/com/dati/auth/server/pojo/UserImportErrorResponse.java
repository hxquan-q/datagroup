package com.dati.auth.server.pojo;

import java.util.List;

/**
 * Error body for AUTH013: the standard error fields plus every row error found while validating the
 * uploaded file. No account is created when this body is returned.
 */
public record UserImportErrorResponse(String code, String message, List<UserImportRowError> errors,
                                      long timestamp) {
}
