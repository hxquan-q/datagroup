package com.dati.semantic.repository.po;

import com.dati.base.pojo.BaseResourcePO;
import com.dati.semantic.domain.model.AssistantReasoningEffort;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.io.Serial;
import java.util.List;

/** A model available on a provider; exactly one may be the default. */
@Setter
@Getter
@Entity
@Table(name = "assistant_model")
public class AssistantModelPO extends BaseResourcePO {

    @Serial
    private static final long serialVersionUID = 1L;

    @Column(name = "provider_id", nullable = false, length = 36)
    private String providerId;

    @Column(name = "model_name", nullable = false, length = 256)
    private String modelName;

    @ColumnDefault("false")
    private Boolean isDefault = false;

    @ColumnDefault("true")
    private Boolean enabled = true;

    // Null means discovered or a legacy row whose chat capability was not confirmed.
    private Boolean chatCapable;

    @JdbcTypeCode(SqlTypes.JSON)
    private List<AssistantReasoningEffort> reasoningEfforts;

    @Enumerated(EnumType.STRING)
    @Column(length = 6)
    private AssistantReasoningEffort defaultReasoningEffort;
}
