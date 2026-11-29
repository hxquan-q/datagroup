package com.dati.semantic.server.controller;

import com.dati.base.pojo.IdResponse;
import com.dati.semantic.domain.service.AssistantChatService;
import com.dati.semantic.domain.service.AssistantChatService.ChatOutcome;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.po.AssistantMessagePO;
import com.dati.semantic.repository.po.AssistantSessionPO;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Conversational assistant endpoints. Chat is read-only: the model inspects the
 * catalog and drafts proposals, writes happen only through the apply endpoint
 * after the user confirms. Sessions are owned by their creator.
 */
@RestController
@RequestMapping("/v1/assistant")
public class AssistantChatController {

    public record ChatRequest(String session_id, String message) {
    }

    public record ApplyRequest(String kind, String target_id, String target_name, String field,
                               String current_value, String proposed_value, String reason) {
    }

    public record ApplyResponse(String result) {
    }

    public record SessionVO(String id, String title, String updated_at) {
    }

    public record MessageVO(String role, String content, List<Map<String, Object>> proposals) {
    }

    private final AssistantChatService chatService;

    public AssistantChatController(AssistantChatService chatService) {
        this.chatService = chatService;
    }

    @PostMapping("/chat")
    public ChatOutcome chat(@RequestBody ChatRequest request) {
        return chatService.chat(request.session_id(), request.message());
    }

    /**
     * Streaming chat over SSE: emits `delta` events with raw tokens as the model
     * generates, one `done` event with the final ChatOutcome JSON, or `error`.
     */
    @PostMapping(value = "/chat/stream", produces = org.springframework.http.MediaType.TEXT_EVENT_STREAM_VALUE)
    public org.springframework.web.servlet.mvc.method.annotation.SseEmitter chatStream(@RequestBody ChatRequest request) {
        org.springframework.web.servlet.mvc.method.annotation.SseEmitter emitter =
            new org.springframework.web.servlet.mvc.method.annotation.SseEmitter(300_000L);
        // The turn runs on a worker thread, so the authenticated user is captured
        // on the request thread and propagated into the worker's RequestContext.
        com.dati.auth.authentication.User user = com.dati.base.RequestContext.getUser();
        STREAM_EXECUTOR.execute(() -> {
            com.dati.base.RequestContext.setUser(user);
            try {
                chatService.chatStream(request.session_id(), request.message(),
                    new AssistantChatService.StreamListener() {
                        @Override
                        public void onStatus(String status) {
                            send(emitter, "status", status);
                        }

                        @Override
                        public void onDelta(String token) {
                            send(emitter, "delta", token);
                        }

                        @Override
                        public void onDone(ChatOutcome outcome) {
                            send(emitter, "done", com.dati.common.JsonUtils.toJson(outcome));
                            emitter.complete();
                        }

                        @Override
                        public void onError(RuntimeException error) {
                            send(emitter, "error", error.getMessage() == null ? "chat failed" : error.getMessage());
                            emitter.complete();
                        }
                    });
            } catch (RuntimeException e) {
                send(emitter, "error", e.getMessage() == null ? "chat failed" : e.getMessage());
                emitter.complete();
            } finally {
                com.dati.base.RequestContext.clear();
            }
        });
        return emitter;
    }

    private static final java.util.concurrent.ExecutorService STREAM_EXECUTOR =
        java.util.concurrent.Executors.newCachedThreadPool();

    private static void send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter emitter,
                             String event, String data) {
        try {
            emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event()
                .name(event).data(data));
        } catch (Exception ignored) {
            // Client disconnected mid-stream; the turn finishes regardless.
        }
    }

    @GetMapping("/sessions")
    public List<SessionVO> sessions() {
        return chatService.listSessions().stream()
            .map(po -> new SessionVO(po.getId(), po.getTitle(),
                po.getUpdatedAt() == null ? null : po.getUpdatedAt().toString()))
            .toList();
    }

    @GetMapping("/sessions/{id}/messages")
    public List<MessageVO> messages(@PathVariable String id) {
        return chatService.sessionMessages(id).stream()
            .map(po -> new MessageVO(po.getRole(), po.getContent(), po.getProposals()))
            .toList();
    }

    @DeleteMapping("/sessions/{id}")
    public void deleteSession(@PathVariable String id) {
        chatService.deleteSession(id);
    }

    @PostMapping("/proposals/apply")
    public ApplyResponse apply(@RequestBody ApplyRequest request) {
        Proposal proposal = new Proposal(request.kind(), request.target_id(), request.target_name(),
            request.field(), request.current_value(), request.proposed_value(), request.reason());
        return new ApplyResponse(chatService.applyProposal(proposal));
    }
}
