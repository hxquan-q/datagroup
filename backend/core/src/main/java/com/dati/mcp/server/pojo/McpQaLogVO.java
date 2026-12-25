package com.dati.mcp.server.pojo;

import com.dati.mcp.domain.model.McpQaResolutionMode;
import com.dati.mcp.domain.model.McpQaSourceType;
import com.dati.mcp.domain.model.McpQaTriageStatus;
import lombok.Data;

import java.time.Instant;

/** One recorded data question or feedback turn of an MCP service, as the QA log page shows it. */
@Data
public class McpQaLogVO {

    private String id;

    private String serviceId;

    private Integer snapshotVersion;

    private String clientIp;

    private String clientApp;

    private String clientVersion;

    private String userAgent;

    private String question;

    private String answerSummary;

    private String outcome;

    private String knowledgeGaps;

    private McpQaTriageStatus triageStatus;

    private McpQaResolutionMode resolutionMode;

    private Integer resolvedInVersion;

    private Integer verifiedInVersion;

    private String triageReason;

    private String triagedBy;

    private Instant triagedAt;

    private McpQaSourceType sourceType;

    private String sourceCategory;

    private String resolutionEvidence;

    private Instant createdAt;

    private Instant updatedAt;
}
