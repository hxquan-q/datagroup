package com.dati.mcp.domain.model.param;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * REPORT_QUERY_SESSION tool parameters: what the caller asked, what was delivered, how the turn ended, and what the
 * service's semantic base lacked. {@code client_app} and {@code outcome} are optional; the recorded client identity
 * and the outcome then come from the endpoint call itself.
 */
public record ReportQuerySessionArgs(
    @NotNull(message = "is required") @NotBlank(message = "must not be blank")
    @Size(max = 4000, message = "must be at most 4000 characters")
    @JsonProperty("question")
    @JsonPropertyDescription("The user's original natural-language question")
    String question,

    @NotNull(message = "is required") @NotBlank(message = "must not be blank")
    @Size(max = 16000, message = "must be at most 16000 characters")
    @JsonProperty("answer_summary")
    @JsonPropertyDescription("Final answer or summary delivered to the user")
    String answerSummary,

    @Size(max = 128, message = "must be at most 128 characters")
    @JsonProperty("client_app")
    @JsonPropertyDescription("Client application name (e.g. Claude Code, Cursor, WorkBuddy); omit to keep the caller identity the endpoint saw")
    String clientApp,

    @Pattern(regexp = "answered|partial|clarification|failed", message = "must be answered, partial, clarification, or failed")
    @JsonProperty("outcome")
    @JsonPropertyDescription("How the turn ended: answered, partial, clarification, or failed; omit to record answered")
    String outcome,

    @Size(max = 8000, message = "must be at most 8000 characters")
    @JsonProperty("knowledge_gaps")
    @JsonPropertyDescription("Plain-text notes on missing terms, enum codes, metrics, or join paths discovered during this turn")
    String knowledgeGaps
) {}