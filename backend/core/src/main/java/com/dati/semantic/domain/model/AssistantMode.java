package com.dati.semantic.domain.model;

import com.fasterxml.jackson.annotation.JsonCreator;

/**
 * Which assistant a conversation belongs to. {@code chat} answers questions over governed data and never
 * changes the platform; {@code platform} configures the platform through user-confirmed proposals.
 */
public enum AssistantMode {
    chat, platform;

    @JsonCreator
    public static AssistantMode fromValue(String value) {
        return valueOf(value);
    }

    /** ID of the settings row that holds this mode's behavior. */
    public String settingsId() {
        return this == platform ? "platform" : "default";
    }

    /** Governed MCP queries are on for chat and off for platform until an administrator changes it. */
    public boolean mcpEnabledByDefault() {
        return this == chat;
    }
}
