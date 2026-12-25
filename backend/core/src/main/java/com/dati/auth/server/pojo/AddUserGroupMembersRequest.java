package com.dati.auth.server.pojo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class AddUserGroupMembersRequest {

    @NotEmpty
    private List<@NotBlank @Size(max = 36) String> userIds;
}
