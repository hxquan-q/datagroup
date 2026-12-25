package com.dati.mcp.repository.po;

import com.dati.mcp.domain.model.McpQaResolutionMode;
import com.dati.mcp.domain.model.McpQaSourceType;
import com.dati.mcp.domain.model.McpQaTriageStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldNameConstants;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

/**
 * One answered data question or reported feedback turn of an MCP service, written by report_query_session or
 * Experience Chat active feedback. Carries triage lifecycle state and server-verified resolution evidence.
 */
@Getter
@Setter
@FieldNameConstants
@Entity
@Table(
    name = "mcp_qa_log",
    indexes = {
        @Index(name = "idx_mcp_qa_svc_created", columnList = "service_id, created_at"),
        @Index(name = "idx_mcp_qa_created", columnList = "created_at"),
        @Index(name = "idx_mcp_qa_svc_status", columnList = "service_id, triage_status, created_at")
    }
)
public class McpQaLogPO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(length = 36)
    private String id;

    @Column(name = "created_at", nullable = false)
    @CreationTimestamp
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    @UpdateTimestamp
    private Instant updatedAt;

    @Column(name = "service_id", length = 64, nullable = false)
    private String serviceId;

    /** Published snapshot version serving the call; null when reported outside a published snapshot call. */
    @Column(name = "snapshot_version")
    private Integer snapshotVersion;

    @Column(name = "client_ip", length = 45)
    private String clientIp;

    /** Address of the connection peer; differs from clientIp when a registered proxy forwarded the call. */
    @Column(name = "peer_ip", length = 45)
    private String peerIp;

    @Column(name = "client_app", length = 128)
    private String clientApp;

    /** Version the calling application reported during the initialize handshake; null when unknown. */
    @Column(name = "client_version", length = 64)
    private String clientVersion;

    @Column(name = "user_agent", length = 512)
    private String userAgent;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String question;

    @Column(name = "answer_summary", nullable = false, columnDefinition = "TEXT")
    private String answerSummary;

    /** answered, partial, clarification, or failed. */
    @Column(length = 32)
    private String outcome;

    @Column(name = "knowledge_gaps", columnDefinition = "TEXT")
    private String knowledgeGaps;

    @Enumerated(EnumType.STRING)
    @Column(name = "triage_status", nullable = false, length = 16)
    private McpQaTriageStatus triageStatus = McpQaTriageStatus.NONE;

    @Enumerated(EnumType.STRING)
    @Column(name = "resolution_mode", length = 32)
    private McpQaResolutionMode resolutionMode;

    /** Snapshot version that first introduced the verified fix; null for pure live-metadata fixes. */
    @Column(name = "resolved_in_version")
    private Integer resolvedInVersion;

    /** Active online snapshot version on which the admin verified the fix. */
    @Column(name = "verified_in_version")
    private Integer verifiedInVersion;

    @Column(name = "triage_reason", length = 512)
    private String triageReason;

    @Column(name = "triaged_by", length = 64)
    private String triagedBy;

    @Column(name = "triaged_at")
    private Instant triagedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_type", nullable = false, length = 32)
    private McpQaSourceType sourceType = McpQaSourceType.MCP_CLIENT;

    @Column(name = "source_category", length = 128)
    private String sourceCategory;

    @Column(name = "source_message_id", length = 36, unique = true)
    private String sourceMessageId;

    /** Server-verified resolution evidence JSON (changes[] + verification). */
    @Column(name = "resolution_evidence", columnDefinition = "TEXT")
    private String resolutionEvidence;
}
