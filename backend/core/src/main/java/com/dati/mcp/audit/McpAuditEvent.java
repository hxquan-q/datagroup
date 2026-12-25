package com.dati.mcp.audit;

import java.time.Instant;

/**
 * @param arguments    the call's arguments as JSON, truncated to the audit column limit
 * @param errorMessage the first failure message of the call: the thrown error or a failed statement's database message
 */
public record McpAuditEvent(String id, String traceId, String serviceId, String subjectId,
                            String principalType, String principalId, String clientIp, String peerIp,
                            String channel, Integer snapshotVersion, String toolName, String arguments,
                            String generatedSql, long durationMs, Long scannedRows, Long returnedRows,
                            boolean truncated, String cacheLevel, String guardrailStatus, String guardrailReason,
                            String status, String errorCode, String errorMessage, Instant createdAt) {
}
