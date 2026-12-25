package com.dati.auth.server.pojo;

import com.dati.auth.domain.model.UserRole;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class CreateUserRequest {

    @NotBlank
    @Size(max = 64)
    private String name;

    @Size(max = 64)
    private String displayName;

    @NotBlank
    private String password;

    private UserRole role;

    @Size(max = 1024)
    private String org;

    @Size(max = 1024)
    private String dept;

    private List<String> groupIds;
}
