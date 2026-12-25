package com.dati.auth.server.pojo;

import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class UpdateUserGroupRequest {

    @Size(max = 64)
    private String name;

    @Size(max = 256)
    private String description;
}
