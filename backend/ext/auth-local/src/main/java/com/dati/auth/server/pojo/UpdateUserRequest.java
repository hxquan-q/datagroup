package com.dati.auth.server.pojo;

import com.dati.auth.domain.model.UserRole;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/** Editable account fields; the login name is immutable and absent from the request. */
@Data
public class UpdateUserRequest {

    @Size(max = 64)
    private String displayName;

    private UserRole role;

    @Size(max = 1024)
    private String org;

    @Size(max = 1024)
    private String dept;

    private List<String> groupIds;
}
