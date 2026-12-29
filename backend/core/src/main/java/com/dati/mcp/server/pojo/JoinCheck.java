package com.dati.mcp.server.pojo;

/** Whether the aggregates of a free SQL statement were checked for values repeated by its joins. */
public enum JoinCheck {
    /** No SUM, AVG or COUNT reads joined rows. */
    not_needed,
    /** Confirmed relations show that no aggregated value is repeated. */
    verified,
    /** The joins could not be fully checked, so the figure may count values more than once. */
    unverified
}
