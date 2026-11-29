package com.dati.semantic.repository.po;

import com.dati.base.pojo.BasePO;
import com.dati.semantic.domain.model.AssistantArtifacts;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "assistant_turn", indexes = @Index(columnList = "conversation_id,created_at"))
@Getter
@Setter
public class AssistantTurnPO extends BasePO {
    public enum Status { RUNNING, SUCCEEDED, FAILED }

    @Column(name = "conversation_id", nullable = false, length = 36)
    private String conversationId;

    @Column(nullable = false, columnDefinition = "text")
    private String prompt;

    @Column(columnDefinition = "text")
    private String reply;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "json")
    private AssistantArtifacts.Persisted artifacts;

    @Column(columnDefinition = "text")
    private String context;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;
}
