package com.dati.auth.server.pojo;

import com.dati.auth.domain.model.UserStatus;

import java.util.List;

/**
 * Validation result for an uploaded user import file without writing anything. Imported accounts
 * start active, take the role from the file (USER when blank) and must change their password on
 * first login; passwords are never echoed back.
 */
public record UserImportPreview(int total, int valid, int invalid, UserStatus initialStatus,
                                boolean passwordChangeRequired, String notice,
                                List<UserImportRow> rows) {
}
