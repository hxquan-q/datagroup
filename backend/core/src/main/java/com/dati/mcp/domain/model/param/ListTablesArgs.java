package com.dati.mcp.domain.model.param;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/** LIST_TABLES tool parameters: optional keyword filter and per-data-source table limit. */
public record ListTablesArgs(
    @Size(max = 128, message = "must be at most 128 characters")
    @JsonProperty("keyword")
    @JsonPropertyDescription("Optional case-insensitive substring filter matched against table names, descriptions, aliases, terms, and relation table names; omit to list the full scope")
    String keyword,

    @Min(1) @Max(500)
    @JsonProperty("limit")
    @JsonPropertyDescription("Optional maximum number of tables returned per data source (1-500); omit to return all matching tables")
    Integer limit
) {
    @JsonCreator
    public ListTablesArgs {}

    public ListTablesArgs() {
        this(null, null);
    }
}
