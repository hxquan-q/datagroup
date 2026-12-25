package com.dati.auth.server.pojo;

import com.dati.auth.domain.model.UserStatus;

/** Summary of a successful import; imported accounts must change their password on first login. */
public record UserImportResult(int created, UserStatus initialStatus, boolean passwordChangeRequired,
                               String message) {
}
