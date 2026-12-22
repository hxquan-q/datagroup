package com.dati.mcp.domain.model;

/** Lifecycle state of a QA log entry in the governance triage pool. */
public enum McpQaTriageStatus {
    /** Normal answered question with no recorded semantic gap; does not enter the open gap pool. */
    NONE,
    /** Unresolved semantic gap or failed/partial turn awaiting governance action. */
    OPEN,
    /** Resolved with server-verified metadata or snapshot evidence and admin verification. */
    RESOLVED,
    /** Dismissed by a service editor with a recorded reason; not re-opened by user feedback. */
    IGNORED,
    /** Withdrawn by the chat user who reported it; eligible to re-open if the user reports again. */
    WITHDRAWN
}
