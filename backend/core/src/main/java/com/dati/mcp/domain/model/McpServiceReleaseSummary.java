package com.dati.mcp.domain.model;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** How a release differs from the version it replaced, counted by object kind and action. */
@Schema(name = "McpServiceReleaseSummary")
public record McpServiceReleaseSummary(boolean firstRelease, List<Item> items) {

    @Schema(name = "McpServiceReleaseSummaryItem")
    public record Item(McpChangeObjectType objectType, McpChangeAction action, int count) {
    }

    public McpServiceReleaseSummary {
        items = items == null ? List.of() : List.copyOf(items);
    }

    /** Summary of the first snapshot of a service, which has no earlier version to compare with. */
    public static McpServiceReleaseSummary initial() {
        return new McpServiceReleaseSummary(true, List.of());
    }
}
