package com.dati.mcp.repository.po;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PostLoad;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldNameConstants;
import org.hibernate.annotations.UpdateTimestamp;
import org.springframework.data.domain.Persistable;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

@Getter
@Setter
@FieldNameConstants
@Entity
@Table(
    name = "mcp_invocation_log",
    indexes = {
        @Index(name = "idx_mcp_log_svc_created", columnList = "service_id, created_at"),
        @Index(name = "idx_mcp_log_created", columnList = "created_at")
    }
)
public class McpInvocationLogPO implements Serializable, Persistable<String> {

    @Serial
    private static final long serialVersionUID = 1L;

    /** Assigned when the invocation is queued, so replaying a spooled row targets the same row. */
    @Id
    @Column(length = 36)
    private String id;

    @Transient
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private boolean newRecord = true;

    /** When the call happened; logs are written in batches some seconds later. */
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    @UpdateTimestamp
    private Instant updatedAt;

    @Column(name = "service_id", length = 64, nullable = false)
    private String serviceId;

    @Column(name = "method", length = 32, nullable = false)
    private String method;

    @Column(name = "tool_name", length = 128)
    private String toolName;

    @Column(name = "caller_id", length = 64)
    private String callerId;

    @Column(name = "caller_name", length = 64)
    private String callerName;

    @Column(name = "client_ip", length = 45)
    private String clientIp;

    /** Address of the connection peer; differs from clientIp when a registered proxy forwarded the call. */
    @Column(name = "peer_ip", length = 45)
    private String peerIp;

    /** Application the caller identified itself as, when the endpoint could tell. */
    @Column(name = "client_app", length = 128)
    private String clientApp;

    /** Version the calling application reported during the initialize handshake; null when unknown. */
    @Column(name = "client_version", length = 64)
    private String clientVersion;

    @Column(name = "success", nullable = false)
    private Boolean success;

    @Column(name = "duration_ms", nullable = false)
    private Long durationMs;

    @Column(name = "error_message", length = 512)
    private String errorMessage;

    @Column(name = "stat_date", length = 10, nullable = false)
    private String statDate;

    @Column(name = "request_params", columnDefinition = "TEXT")
    private String requestParams;

    @Column(name = "executed_sql", columnDefinition = "TEXT")
    private String executedSql;

    @Column(name = "metric_code", length = 128)
    private String metricCode;

    @Column(name = "row_count")
    private Integer rowCount;

    /** A queued or replayed row is inserted with its pre-assigned id; a row loaded from the table is not new. */
    @Override
    @JsonIgnore
    public boolean isNew() {
        return newRecord;
    }

    @PostLoad
    void markPersisted() {
        newRecord = false;
    }
}
