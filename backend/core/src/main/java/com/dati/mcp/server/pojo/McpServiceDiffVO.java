package com.dati.mcp.server.pojo;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class McpServiceDiffVO {

    @JsonProperty("has_changes")
    private boolean hasChanges;

    @JsonProperty("active_version_number")
    private Integer activeVersionNumber;

    @JsonProperty("changes")
    private List<McpServiceChangeVO> changes = new ArrayList<>();
}
