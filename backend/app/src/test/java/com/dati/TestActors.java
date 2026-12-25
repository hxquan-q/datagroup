package com.dati;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;

/** Builds request actors with an explicit role for tests. */
public final class TestActors {

    private TestActors() {
    }

    public static User admin(String id) {
        return actor(id, id, UserRole.ADMIN);
    }

    public static User admin(String id, String name) {
        return actor(id, name, UserRole.ADMIN);
    }

    public static User user(String id) {
        return actor(id, id, UserRole.USER);
    }

    public static User user(String id, String name) {
        return actor(id, name, UserRole.USER);
    }

    public static User actor(String id, String name, UserRole role) {
        User user = new User();
        user.setId(id);
        user.setName(name);
        user.setRole(role);
        return user;
    }
}
