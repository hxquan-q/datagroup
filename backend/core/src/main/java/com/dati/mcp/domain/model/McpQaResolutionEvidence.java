package com.dati.mcp.domain.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;

/**
 * Server-verified resolution evidence stored on a resolved QA log row.
 * Never trusts client-claimed states without server-side verification against live metadata and snapshots.
 */
public record McpQaResolutionEvidence(
        List<ChangeEntry> changes,
        Verification verification
) {
    public McpQaResolutionEvidence {
        changes = changes == null ? List.of() : List.copyOf(changes);
    }

    public record ChangeEntry(
            @JsonProperty("object_type") String objectType,
            @JsonProperty("object_id") String objectId,
            @JsonProperty("before_ref") String beforeRef,
            @JsonProperty("after_ref") String afterRef,
            @JsonProperty("changed_at") Instant changedAt,
            @JsonProperty("index_sync_status") String indexSyncStatus,
            @JsonProperty("fixed_snapshot_id") String fixedSnapshotId,
            @JsonProperty("fixed_version") Integer fixedVersion
    ) {}

    public record Verification(
            @JsonProperty("verified_by") String verifiedBy,
            @JsonProperty("verified_at") Instant verifiedAt,
            @JsonProperty("verified_snapshot_id") String verifiedSnapshotId,
            @JsonProperty("verified_version") Integer verifiedVersion,
            @JsonProperty("check_entry") String checkEntry
    ) {}
}
