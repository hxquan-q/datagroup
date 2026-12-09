package com.dati.mcp.domain.model.param;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** SEARCH_OBJECTS tool parameters. */
public record SearchObjectsArgs(
    @NotNull(message = "is required") @NotBlank(message = "must not be blank")
    @JsonProperty("data_source_id") @JsonPropertyDescription("MySQL data source ID from list_tables_and_terms or search results")
    String dataSourceId,

    @NotNull(message = "is required") @Pattern(regexp = "table|view|routine|trigger|event")
    @JsonProperty("object_type")
    @JsonPropertyDescription("Object kind: table, view, routine (stored procedures and functions), trigger, or event")
    String objectType,

    @Size(max = 128)
    @JsonPropertyDescription("Case-insensitive text matched inside object names and comments (for triggers, also the table name); "
        + "% and _ match literally. Omit to list every object of the kind")
    String pattern,

    @Size(max = 64)
    @JsonPropertyDescription("Schema (database) to search; defaults to the data source's default schema")
    String schema,

    @Pattern(regexp = "names|summary|full_ddl")
    @JsonProperty("detail_level")
    @JsonPropertyDescription("names: schema, name, and type; summary (default): adds comments, routine parameters and return "
        + "types, trigger table and timing, and event schedule and status; full_ddl: adds the CREATE statement, "
        + "at most 10 objects per call")
    String detailLevel,

    @Min(1) @Max(200)
    @JsonPropertyDescription("Objects per page, 1-200; default 50, or 5 for full_ddl")
    Integer limit,

    @Min(0)
    @JsonPropertyDescription("Matches to skip for paging, default 0")
    Integer offset
) {
    public SearchObjectsArgs {
        detailLevel = detailLevel == null ? "summary" : detailLevel;
        limit = limit != null ? limit : "full_ddl".equals(detailLevel) ? 5 : 50;
        offset = offset == null ? 0 : offset;
    }
}
