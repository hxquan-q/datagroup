package com.dati.mcp.server.controller;

import com.dati.mcp.domain.service.PlaygroundChatService;
import com.dati.mcp.server.pojo.PlaygroundChatRequest;
import com.dati.mcp.server.pojo.PlaygroundChatResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/v1/mcp-services/{serviceId}/playground")
@Tag(name = "mcp-playground-controller")
public class PlaygroundController {

    private final PlaygroundChatService playgroundChatService;

    public PlaygroundController(PlaygroundChatService playgroundChatService) {
        this.playgroundChatService = playgroundChatService;
    }

    @PostMapping("/chat")
    public PlaygroundChatResponse chat(@PathVariable String serviceId,
                                       @Valid @RequestBody PlaygroundChatRequest request) {
        List<Map<String, String>> history = request.history() == null ? List.of()
            : request.history().stream()
                .map(entry -> Map.of("role", entry.role(), "content", entry.content()))
                .collect(Collectors.toList());
        PlaygroundChatService.PlaygroundResult result = playgroundChatService.chat(serviceId, history, request.message());
        List<PlaygroundChatResponse.ToolCallTrace> traces = result.toolCalls().stream()
            .map(trace -> new PlaygroundChatResponse.ToolCallTrace(
                trace.name(), trace.arguments(), trace.success(), trace.resultPreview()))
            .collect(Collectors.toList());
        return new PlaygroundChatResponse(result.reply(), traces);
    }
}
