package com.dati.auth.server.pojo;

import com.dati.auth.domain.model.UserRole;

import java.util.List;

/** One previewed import row: the normalized values that will be stored and any validation failures. */
public record UserImportRow(int rowNumber, String name, String displayName, UserRole role,
                            String org, String dept, List<String> groups,
                            List<UserImportRowError> errors) {
}
