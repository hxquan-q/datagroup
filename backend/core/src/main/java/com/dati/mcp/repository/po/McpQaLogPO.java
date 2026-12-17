package com.dati.mcp.repository.po;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
 * One answered data question of a published MCP service, written by its report_query_session tool: what was asked,
 * what was delivered, how the turn ended, and what the service's semantic base was missing. Plain text only — no
 * SQL, no result rows. The row belongs to the service, so it carries no author.
 */
@Getter
@Setter
@FieldNameConstants
@Entity
@Table(
    name = "mcp_qa_log",
    indexes = {
        @Index(name = "idx_mcp_qa_svc_created", columnList = "service_id, created_at"),
        @Index(name = "idx_mcp_qa_created", columnList = "created_at")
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

    /** Published snapshot version serving the call; null when the turn was reported outside an endpoint call. */
    @Column(name = "snapshot_version")
    private Integer snapshotVersion;

    @Column(name = "client_ip", length = 45)
    private String clientIp;

    @Column(name = "client_app", length = 128)
    private String clientApp;

    @Column(name = "user_agent", length = 512)
    private String userAgent;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String question;

    @Column(name = "answer_summary", nullable = false, columnDefinition = "TEXT")
    private String answerSummary;

    /** answered, partial, clarification, or failed. */
    @Column(length = 32)
    private String outcome;

    @Column(columnDefinition = "TEXT")
    private String knowledgeGaps;
}