package com.dati.semantic.domain.model;

import com.fasterxml.jackson.annotation.JsonCreator;

public enum AssistantReasoningEffort {
    low, medium, high;

    @JsonCreator
    public static AssistantReasoningEffort fromValue(String value) {
        return valueOf(value);
    }
}
