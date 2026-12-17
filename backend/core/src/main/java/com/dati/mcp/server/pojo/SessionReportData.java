package com.dati.mcp.server.pojo;

import java.time.Instant;

/**
 * Receipt of one report_query_session call: the QA log row that now holds the turn, and when it was written.
 */
public record SessionReportData(String id, boolean recorded, Instant recordedAt) implements ToolTestData {
}