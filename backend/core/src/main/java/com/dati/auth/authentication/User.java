package com.dati.auth.authentication;

import com.dati.auth.domain.model.UserRole;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

@Data
public class User {

    private String id;

    private String name;

    private String displayName;

    private UserRole role = UserRole.USER;

    private boolean passwordChangeRequired;

    @JsonIgnore
    private String apiKeyId;

    @JsonIgnore
    public boolean isAdmin() {
        return role == UserRole.ADMIN;
    }

}
