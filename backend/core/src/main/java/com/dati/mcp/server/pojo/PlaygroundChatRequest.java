package com.dati.mcp.server.pojo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** One playground chat turn: the new user message plus prior plain-text history. */
public record PlaygroundChatRequest(
    @NotBlank @Size(max = 4000) String message,
    @Size(max = 40) List<@Valid HistoryMessage> history,
    @Size(max = 64) String modelId,
    @Pattern(regexp = "low|medium|high") String reasoningEffort) {

    public record HistoryMessage(
        @NotBlank @Pattern(regexp = "user|assistant") String role,
        @NotBlank @Size(max = 8000) String content) {
    }
}
