package com.dati.permission.domain.model;

import com.dati.auth.domain.service.UserGroupService;

public enum PrincipalType {
    /** A single user account. */
    USER,
    /** A user group; {@link #ALL_USERS} is the built-in group containing every account. */
    GROUP;

    /** Built-in all-users group id; grants to it apply to every authenticated user. */
    public static final String ALL_USERS = UserGroupService.ALL_USERS;
}
