package com.dati.permission.server.pojo;

import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/** Grant and revocation of subject VIEW permissions for one principal, up to 500 subjects per list. */
@Data
public class BatchGrantRequest {

    @NotNull
    private ResourceType resourceType;

    @NotNull
    private PrincipalType principalType;

    @NotBlank
    private String principalId;

    @Size(max = 500)
    private List<String> grantSubjectIds = List.of();

    @Size(max = 500)
    private List<String> revokeSubjectIds = List.of();
}
