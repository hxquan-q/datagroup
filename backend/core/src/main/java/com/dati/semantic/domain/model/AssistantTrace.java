package com.dati.semantic.domain.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

public record AssistantTrace(@Schema(nullable = true) String reasoning, List<Tool> tools) {
    public static final AssistantTrace EMPTY = new AssistantTrace(null, List.of());

    public enum Phase { start, end }
    public enum Status { succeeded, failed }

    public record Tool(String id, String name, @Schema(nullable = true) String arguments, Status status, String output,
                       long durationMs) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ToolEvent(String id, String name, Phase phase, String arguments, Status status,
                            String output, Long durationMs) {
        public static ToolEvent start(String id, String name) {
            return new ToolEvent(id, name, Phase.start, null, null, null, null);
        }

        public static ToolEvent end(Tool tool) {
            return new ToolEvent(tool.id(), tool.name(), Phase.end, tool.arguments(), tool.status(),
                tool.output(), tool.durationMs());
        }
    }
}
