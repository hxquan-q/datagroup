package com.dati.mcp.server.pojo;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class RollbackRequest {

    @NotNull
    @JsonProperty("target_version_number")
    private Integer targetVersionNumber;

    @Size(min = 1, max = 36)
    @Schema(description = "Exact snapshot ID from the history list. Required when multiple snapshots share the requested version number.")
    @JsonProperty("target_snapshot_id")
    private String targetSnapshotId;

    @JsonProperty("release_note")
    private String releaseNote;

}
