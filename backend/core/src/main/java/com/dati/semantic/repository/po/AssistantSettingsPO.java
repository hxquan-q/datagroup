package com.dati.semantic.repository.po;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

/**
 * Assistant behavior settings, one row per scope ("default" for chat, "platform" for the platform assistant).
 * Does not extend BasePO: its generated UUID id would replace the fixed scope id on first save, so the row
 * could never be found again.
 */
@Setter
@Getter
@Entity
@Table(name = "assistant_settings")
public class AssistantSettingsPO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @Column(length = 36)
    private String id = "default";

    @Column(name = "created_by", length = 64)
    private String createdBy;

    @Column(name = "created_at")
    @CreationTimestamp
    private Instant createdAt;

    @Column(name = "updated_by", length = 64)
    private String updatedBy;

    @Column(name = "updated_at")
    @UpdateTimestamp
    private Instant updatedAt;

    @Column(name = "system_prompt", columnDefinition = "text")
    private String systemPrompt;

    @Column(name = "max_rounds")
    private Integer maxRounds;

    @Column(name = "timeout_seconds")
    private Integer timeoutSeconds;

    private Boolean commandsEnabled;

    private Boolean mcpEnabled;

    public boolean commandsEnabled() {
        return !Boolean.FALSE.equals(commandsEnabled);
    }

    public boolean mcpEnabled() {
        return !Boolean.FALSE.equals(mcpEnabled);
    }
}
