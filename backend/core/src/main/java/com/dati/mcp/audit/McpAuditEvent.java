package com.dati.mcp.audit;

import java.time.Instant;

public record McpAuditEvent(String id, String traceId, String serviceId, String subjectId,
                            String principalType, String principalId, String channel, Integer snapshotVersion,
                            String toolName, String generatedSql, long durationMs, Long scannedRows,
                            Long returnedRows, boolean truncated, String cacheLevel, String guardrailStatus,
                            String guardrailReason, String status, String errorCode, Instant createdAt) {
}
