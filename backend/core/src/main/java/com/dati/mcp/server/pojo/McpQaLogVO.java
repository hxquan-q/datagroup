package com.dati.mcp.server.pojo;

import lombok.Data;

import java.time.Instant;

/** One recorded data question of an MCP service, as the QA log page shows it. */
@Data
public class McpQaLogVO {

    private String id;

    private String serviceId;

    private Integer snapshotVersion;

    private String clientIp;

    private String clientApp;

    private String userAgent;

    private String question;

    private String answerSummary;

    private String outcome;

    private String knowledgeGaps;

    private Instant createdAt;
}