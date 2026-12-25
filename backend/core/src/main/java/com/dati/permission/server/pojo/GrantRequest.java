package com.dati.permission.server.pojo;

import com.dati.permission.domain.model.PrincipalType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class GrantRequest {

    @NotNull
    private PrincipalType principalType;

    @NotBlank
    @Size(max = 64)
    private String principalId;
}
