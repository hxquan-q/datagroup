package com.dati.auth.server.pojo;

import com.dati.auth.domain.model.UserStatus;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class UpdateUserStatusRequest {

    @NotNull
    private UserStatus status;
}
