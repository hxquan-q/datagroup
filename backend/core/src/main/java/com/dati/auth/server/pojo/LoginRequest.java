package com.dati.auth.server.pojo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotBlank String type,
        @NotBlank @Size(min = 1, max = 64) String name,
        @NotBlank String password) {
}
