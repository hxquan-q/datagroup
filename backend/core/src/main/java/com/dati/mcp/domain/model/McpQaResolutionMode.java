package com.dati.mcp.domain.model;

/** How a resolved QA gap took effect at runtime. */
public enum McpQaResolutionMode {
    /** Only live metadata (table/column docs, column values, terms) changed; no snapshot version is claimed. */
    LIVE_METADATA,
    /** At least one snapshot-backed asset (metric, relation, ontology, scope, tool, prompt) changed and was published. */
    PUBLISHED_SNAPSHOT
}
