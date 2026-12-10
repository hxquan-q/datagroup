package com.dati.semantic.repository.po;

import com.dati.base.pojo.BasePO;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "assistant_proposal", indexes = @Index(columnList = "conversation_id,turn_id"))
@Getter
@Setter
public class AssistantProposalPO extends BasePO {
    public enum Status { PENDING, APPLIED, REJECTED, SUPERSEDED }

    public static final int LAST_ERROR_LENGTH = 512;

    @Column(name = "conversation_id", nullable = false, length = 36)
    private String conversationId;

    @Column(name = "turn_id", nullable = false, length = 36)
    private String turnId;

    @Column(nullable = false, columnDefinition = "text")
    private String draft;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status;

    @Column(name = "decided_by", length = 64)
    private String decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    /** ID of the object an applied proposal created. */
    @Column(name = "result_id", length = 36)
    private String resultId;

    /** Why the latest confirmation of a still pending proposal failed, as {@code <error code>: <message>}. */
    @Column(name = "last_error", length = LAST_ERROR_LENGTH)
    private String lastError;
}
