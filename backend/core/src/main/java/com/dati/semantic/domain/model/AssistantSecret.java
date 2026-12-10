package com.dati.semantic.domain.model;

import com.fasterxml.jackson.annotation.JsonCreator;

/**
 * A credential the user types into a proposal's confirmation card. It is passed to the apply call once and is
 * never part of the drafted change.
 */
public enum AssistantSecret {
    api_key, database_password;

    @JsonCreator
    public static AssistantSecret fromValue(String value) {
        return valueOf(value);
    }
}
