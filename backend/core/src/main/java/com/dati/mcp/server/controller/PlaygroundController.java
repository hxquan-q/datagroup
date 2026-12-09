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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import java.io.IOException;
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
        PlaygroundChatService.PlaygroundResult result = playgroundChatService.chat(serviceId, history, request.message(),
            request.modelId(), request.reasoningEffort(), trace -> {}, delta -> {});
        List<PlaygroundChatResponse.ToolCallTrace> traces = result.toolCalls().stream()
            .map(trace -> new PlaygroundChatResponse.ToolCallTrace(
                trace.name(), trace.arguments(), trace.success(), trace.resultPreview()))
            .collect(Collectors.toList());
        return new PlaygroundChatResponse(result.reply(), traces);
    }

    private static final ExecutorService STREAM_EXECUTOR = Executors.newFixedThreadPool(8);

    /** Streaming variant: emits one `trace` event per executed tool call, then `done` with the final payload. */
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> chatStream(@PathVariable String serviceId,
                                                 @Valid @RequestBody PlaygroundChatRequest request) {
        List<Map<String, String>> history = request.history() == null ? List.of()
            : request.history().stream()
                .map(entry -> Map.of("role", entry.role(), "content", entry.content()))
                .collect(Collectors.toList());
        playgroundChatService.requireAccess(serviceId);
        SseEmitter emitter = new SseEmitter(300_000L);
        var user = RequestContext.getUser();
        var cancelled = new AtomicBoolean();
        var task = STREAM_EXECUTOR.submit(() -> {
            RequestContext.setUser(user);
            try {
                PlaygroundChatService.PlaygroundResult result = playgroundChatService.chat(
                    serviceId, history, request.message(), request.modelId(), request.reasoningEffort(),
                    trace -> send(emitter, "trace", JsonUtils.toJson(Map.of(
                        "name", trace.name(),
                        "arguments", trace.arguments(),
                        "success", trace.success(),
                        "preview", trace.resultPreview() == null ? "" : trace.resultPreview()))),
                    delta -> send(emitter, "delta", JsonUtils.toJson(Map.of("text", delta))),
                    piece -> send(emitter, "reasoning", JsonUtils.toJson(Map.of("text", piece))),
                    cancelled::get);
                List<PlaygroundChatResponse.ToolCallTrace> traces = result.toolCalls().stream()
                    .map(trace -> new PlaygroundChatResponse.ToolCallTrace(
                        trace.name(), trace.arguments(), trace.success(), trace.resultPreview()))
                    .collect(Collectors.toList());
                send(emitter, "done", JsonUtils.toJson(new PlaygroundChatResponse(result.reply(), traces)));
                emitter.complete();
            } catch (CancellationException e) {
                emitter.complete();
            } catch (RuntimeException e) {
                if (cancelled.get()) return;
                send(emitter, "error", e.getMessage() == null ? "playground failed" : e.getMessage());
                emitter.complete();
            } finally {
                RequestContext.clear();
            }
        });
        Runnable cancel = () -> {
            cancelled.set(true);
            task.cancel(true);
        };
        emitter.onTimeout(cancel);
        emitter.onError(error -> cancel.run());
        emitter.onCompletion(cancel);
        return ResponseEntity.ok(emitter);
    }

    private static void send(SseEmitter emitter, String event, String data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data));
        } catch (IOException | IllegalStateException e) {
            throw new RuntimeException(e);
        }
    }
}
