package com.dati.mcp.repository.po;

import com.dati.base.pojo.BaseResourcePO;
import com.dati.mcp.domain.model.McpServiceStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldNameConstants;
import org.hibernate.annotations.DynamicUpdate;

import java.io.Serial;
import java.time.Instant;

@Setter
@Getter
@FieldNameConstants
@Entity
@DynamicUpdate
@Table(name = "mcp_service")
public class McpServicePO extends BaseResourcePO {

    @Serial
    private static final long serialVersionUID = 1L;

    @Column(length = 64, unique = true, nullable = false)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private McpServiceStatus status;

    @Column(name = "active_version_id")
    private String activeVersionId;

    @Column(name = "active_version_number")
    private Integer activeVersionNumber;

    /** Encrypted key that external callers present as a Bearer token on the published endpoint. */
    @Column(name = "access_key")
    private String accessKey;

    @Column(name = "access_key_rotated_at")
    private Instant accessKeyRotatedAt;

    @Column(name = "access_key_rotated_by", length = 64)
    private String accessKeyRotatedBy;

    /** Client addresses allowed to call the published endpoint, one IP or CIDR block per line; null allows any. */
    @Column(name = "ip_allowlist", columnDefinition = "text")
    private String ipAllowlist;

    /** Upper bound in seconds for one published tool call; null leaves only the per-tool limits. */
    @Column(name = "call_timeout_seconds")
    private Integer callTimeoutSeconds;

}
