package com.dati.semantic.server.controller;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.semantic.domain.model.AssistantPageContext;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryResult;
import com.dati.semantic.domain.service.AssistantChatService;
import com.dati.semantic.domain.service.AssistantConfigService;
import com.dati.semantic.domain.service.AssistantConversationService;
import com.dati.semantic.domain.service.AssistantConversationService.Conversation;
import com.dati.semantic.domain.service.AssistantConversationService.ConversationDetail;
import com.dati.semantic.domain.service.AssistantConversationService.SavedProposal;
import com.dati.semantic.domain.service.AssistantProposalService;
import com.dati.semantic.domain.service.AssistantGovernedQuery;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.async.WebAsyncTask;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.concurrent.CancellationException;

/**
 * Conversational semantic assistant endpoints. Chat is read-only: the model may
 * inspect the catalog and draft proposals, but writes only happen through the
 * apply endpoint once the user confirms a proposal in the UI.
 */
@RestController
@RequestMapping("/v1/assistant")
public class AssistantChatController {

    public record ChatRequest(String conversationId, String message, Boolean retry, AssistantPageContext context) {}
    public record RenameRequest(String title) {}

    private final AssistantChatService chatService;
    private final AssistantConversationService conversations;
    private final AssistantProposalService proposals;
    private final AssistantTurnStream streams;
    private final AssistantGovernedQuery queries;
    private final AssistantConfigService config;

    public AssistantChatController(AssistantChatService chatService, AssistantConversationService conversations,
                                   AssistantProposalService proposals, AssistantTurnStream streams,
                                   AssistantGovernedQuery queries, AssistantConfigService config) {
        this.chatService = chatService;
        this.conversations = conversations;
        this.proposals = proposals;
        this.streams = streams;
        this.queries = queries;
        this.config = config;
    }

    @GetMapping("/sessions")
    public List<Conversation> list() {
        return conversations.list(actor());
    }

    @PostMapping("/sessions")
    public Conversation create() {
        return conversations.create(actor());
    }

    @GetMapping("/sessions/{id}")
    public ConversationDetail read(@PathVariable String id) {
        return conversations.read(actor(), id);
    }

    @PatchMapping("/sessions/{id}")
    public Conversation rename(@PathVariable String id, @RequestBody RenameRequest request) {
        return conversations.rename(actor(), id, request.title());
    }

    @DeleteMapping("/sessions/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        conversations.delete(actor(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> chat(@RequestBody ChatRequest request) {
        String userId = actor();
        if (request.conversationId() == null || request.conversationId().isBlank()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "conversation_id");
        }
        var behavior = config.behavior();
        var timeout = behavior.timeout();
        var started = conversations.start(userId, request.conversationId(), request.message(), Boolean.TRUE.equals(request.retry()),
            request.context(), timeout);
        long deadline = System.nanoTime() + timeout.toNanos();
        var emitter = streams.open(RequestContext.getUser(), started.conversationId(), timeout, (deltas, onTool) -> {
            var reply = chatService.chat(started.history(), started.context(), behavior, deadline, deltas, onTool);
            if (Thread.currentThread().isInterrupted()) throw new CancellationException("Assistant turn ended");
            return conversations.finish(userId, started, reply);
        }, () -> conversations.fail(userId, started));
        return ResponseEntity.ok().header("X-Accel-Buffering", "no").header("Cache-Control", "no-store").body(emitter);
    }

    @DeleteMapping("/sessions/{id}/active-turn")
    public ResponseEntity<Void> cancel(@PathVariable String id) {
        actor();
        streams.cancel(RequestContext.currentUserId(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/sessions/{id}/turns/{turnId}/queries/{queryId}")
    public WebAsyncTask<ResponseEntity<List<QueryResult>>> rerunQuery(@PathVariable String id, @PathVariable String turnId,
                                                                      @PathVariable String queryId) {
        String userId = actor();
        var user = RequestContext.getUser();
        var timeout = config.behavior().timeout();
        long deadline = System.nanoTime() + timeout.toNanos();
        var task = new WebAsyncTask<ResponseEntity<List<QueryResult>>>(timeout.toMillis(), () -> {
            RequestContext.setUser(user);
            try {
                var query = conversations.queryReference(userId, id, turnId, queryId);
                return ResponseEntity.ok().header("Cache-Control", "no-store")
                    .body(queries.query(query.serviceId(), query.arguments(), deadline));
            } finally {
                RequestContext.clear();
            }
        });
        task.onTimeout(() -> ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT).build());
        return task;
    }

    @PostMapping("/proposals/{id}/apply")
    public SavedProposal apply(@PathVariable String id) {
        return proposals.decide(actor(), id, true);
    }

    @PostMapping("/proposals/{id}/reject")
    public SavedProposal reject(@PathVariable String id) {
        return proposals.decide(actor(), id, false);
    }

    private String actor() {
        var user = RequestContext.getUser();
        if (user == null) throw new DatiException(ErrorCode.AUTH_TOKEN_REQUIRED);
        return user.getName();
    }
}
