package com.dati.semantic.domain.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

public record AssistantTrace(@Schema(nullable = true) String reasoning, List<Tool> tools,
                             @Schema(nullable = true) Completion completion) {
    public static final AssistantTrace EMPTY = new AssistantTrace(null, List.of(), null);

    public enum Phase { start, end }
    public enum Status { succeeded, failed }
    /**
     * Set when the turn did not end with the model's own final answer; null for a normal finish.
     * {@code timeout} means the turn time limit cut the tools or the answer short.
     */
    public enum Completion { rounds_exhausted, timeout }

    /** @param errorCode name of the error a failed call ended with, never its message; null for a successful call */
    public record Tool(String id, String name, @Schema(nullable = true) String arguments, Status status, String output,
                       long durationMs, @Schema(nullable = true) String errorCode) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ToolEvent(String id, String name, Phase phase, String arguments, Status status,
                            String output, Long durationMs,
                            @JsonInclude(JsonInclude.Include.ALWAYS) String errorCode) {
        public static ToolEvent start(String id, String name) {
            return new ToolEvent(id, name, Phase.start, null, null, null, null, null);
        }

        public static ToolEvent end(Tool tool) {
            return new ToolEvent(tool.id(), tool.name(), Phase.end, tool.arguments(), tool.status(),
                tool.output(), tool.durationMs(), tool.errorCode());
        }
    }
}
