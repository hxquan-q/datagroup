package com.dati.semantic.repository.po;

import com.dati.base.pojo.BasePO;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.io.Serial;

/** Single-row assistant behavior settings; the id is always "default". */
@Setter
@Getter
@Entity
@Table(name = "assistant_settings")
public class AssistantSettingsPO extends BasePO {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @Column(length = 36)
    private String id = "default";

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
