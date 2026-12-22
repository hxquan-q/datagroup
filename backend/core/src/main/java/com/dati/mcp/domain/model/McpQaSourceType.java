package com.dati.mcp.domain.model;

/** Origin of a QA log row. */
public enum McpQaSourceType {
    /** Reported by an external MCP client via report_query_session. */
    MCP_CLIENT,
    /** Actively reported by an internal Experience Chat user on feedback or a failed turn. */
    CHAT_FEEDBACK
}
