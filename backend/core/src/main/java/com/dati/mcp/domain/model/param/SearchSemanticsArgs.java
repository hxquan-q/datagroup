package com.dati.mcp.domain.model.param;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import java.util.List;

/** SEARCH_SEMANTICS tool parameters. */
public record SearchSemanticsArgs(
    @Size(max = 10, message = "must contain at most 10 items")
    @JsonProperty("keywords")
    @JsonPropertyDescription("Business keywords, metric names, aliases, or questions fragments. Empty returns the published metric catalog")
    List<String> keywords,

    @Min(1) @Max(50)
    @JsonProperty("limit")
    @JsonPropertyDescription("Optional maximum number of metrics per page (1-50, default 10)")
    Integer limit,

    @Min(0) @Max(500)
    @JsonProperty("offset")
    @JsonPropertyDescription("Optional zero-based offset for metric pagination (0-500, default 0)")
    Integer offset
) {
    @JsonCreator
    public SearchSemanticsArgs(
        @JsonProperty("keywords") List<String> keywords,
        @JsonProperty("limit") Integer limit,
        @JsonProperty("offset") Integer offset
    ) {
        this.keywords = keywords == null ? List.of() : List.copyOf(keywords);
        this.limit = limit;
        this.offset = offset;
    }

    public SearchSemanticsArgs(List<String> keywords) {
        this(keywords, null, null);
    }

    public SearchSemanticsArgs() {
        this(List.of(), null, null);
    }

    public int effectiveLimit(int defaultLimit) {
        return limit == null ? defaultLimit : limit;
    }

    public int effectiveOffset() {
        return offset == null ? 0 : offset;
    }
}
