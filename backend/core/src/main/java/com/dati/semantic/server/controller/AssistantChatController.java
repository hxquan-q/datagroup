package com.dati.semantic.server.controller;

import com.dati.base.RequestContext;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.exception.ErrorResponse;
import com.dati.config.Interceptor.OpenToUsers;
import com.dati.semantic.domain.model.AssistantMode;
import com.dati.semantic.domain.model.AssistantPageContext;
import com.dati.semantic.domain.model.AssistantReasoningEffort;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryResult;
import com.dati.semantic.domain.service.AssistantChatService;
import com.dati.semantic.domain.service.AssistantConfigService;
import com.dati.semantic.domain.service.AssistantConversationService;
import com.dati.semantic.domain.service.AssistantConversationService.Conversation;
import com.dati.semantic.domain.service.AssistantConversationService.ConversationDetail;
import com.dati.semantic.domain.service.AssistantConversationService.SavedProposal;
import com.dati.semantic.domain.service.AssistantProposalService;
import com.dati.semantic.domain.service.AssistantGovernedQuery;
import com.dati.semantic.repository.po.AssistantMessagePO.Feedback;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.async.WebAsyncTask;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.CancellationException;

/**
 * Conversational semantic assistant endpoints. Chat is read-only: the model may
 * inspect the catalog and draft proposals, but writes only happen through the
 * apply endpoint once the user confirms a proposal in the UI.
 */
@RestController
@RequestMapping("/v1/assistant")
public class AssistantChatController {

    public record ChatRequest(@JsonProperty("conversation_id") String conversationId, String message, Boolean retry,
                              AssistantPageContext context,
                              @JsonProperty("turn_id")
                              @Schema(description = "User message ID of the turn to edit or retry. Retry defaults to the latest turn.")
                              String turnId,
                              @JsonProperty("model_id") String modelId,
                              @JsonProperty("reasoning_effort") AssistantReasoningEffort reasoningEffort) {}
    public record CreateConversationRequest(@NotNull AssistantMode mode) {}
    public record RenameRequest(String title) {}
    public record ApplyProposalRequest(@Schema(nullable = true) String secret) {}
    public static final class FeedbackRequest {
        @JsonProperty(value = "feedback", required = true)
        @Schema(nullable = true)
        private Feedback feedback;
        @JsonProperty("report_gap")
        private Boolean reportGap;
        @JsonProperty
        private String category;
        @JsonProperty
        private String description;
        private boolean feedbackPresent;
        private final List<String> unknownFields = new ArrayList<>();

        @JsonSetter("feedback")
        public void setFeedback(Feedback feedback) {
            this.feedbackPresent = true;
            this.feedback = feedback;
        }

        @JsonAnySetter
        public void collectUnknown(String name, Object value) {
            unknownFields.add(name);
        }
    }
    public static final class ReportGapRequest {
        @JsonProperty
        private String category;
        @JsonProperty
        private String description;
        private final List<String> unknownFields = new ArrayList<>();

        @JsonAnySetter
        public void collectUnknown(String name, Object value) {
            unknownFields.add(name);
        }
    }
    private static final Set<String> GAP_CATEGORIES =
        Set.of("WRONG_ANSWER", "MISSING_KNOWLEDGE", "QUERY_FAILED", "OTHER");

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

    @Operation(operationId = "getAssistantCapabilities")
    @OpenToUsers
    @GetMapping("/capabilities")
    public AssistantConfigService.Capabilities capabilities(
            @RequestParam(name = "scope", defaultValue = "chat") AssistantMode scope) {
        actor();
        return config.capabilities(scope);
    }

    @Operation(operationId = "listAssistantSessions")
    @OpenToUsers
    @GetMapping("/sessions")
    public List<Conversation> list(@RequestParam(name = "mode") AssistantMode mode,
                                   @RequestParam(name = "keyword", required = false) String keyword) {
        return conversations.list(actor(), mode, keyword);
    }

    @Operation(operationId = "createAssistantSession")
    @OpenToUsers
    @PostMapping("/sessions")
    public Conversation create(@Valid @RequestBody CreateConversationRequest request) {
        return conversations.create(actor(), request.mode());
    }

    @Operation(operationId = "getAssistantSession")
    @OpenToUsers
    @GetMapping("/sessions/{id}")
    public ConversationDetail read(@PathVariable String id) {
        return conversations.read(actor(), id);
    }

    @Operation(operationId = "renameAssistantSession")
    @OpenToUsers
    @PatchMapping("/sessions/{id}")
    public Conversation rename(@PathVariable String id, @RequestBody RenameRequest request) {
        return conversations.rename(actor(), id, request.title());
    }

    @Operation(operationId = "deleteAssistantSession")
    @OpenToUsers
    @DeleteMapping("/sessions/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        conversations.delete(actor(), id);
        return ResponseEntity.noContent().build();
    }

    @Operation(operationId = "setAssistantMessageFeedback")
    @OpenToUsers
    @PutMapping("/messages/{id}/feedback")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setFeedback(@PathVariable String id, @RequestBody FeedbackRequest request) {
        String userId = actor();
        rejectUnknownFields(request.unknownFields);
        if (!request.feedbackPresent) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "feedback");
        }
        if (!Boolean.TRUE.equals(request.reportGap)) {
            conversations.setFeedback(userId, id, request.feedback);
            return;
        }
        if (request.feedback != Feedback.DOWN) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "report_gap requires feedback DOWN");
        }
        String category = requireGapCategory(request.category);
        conversations.setFeedback(userId, id, Feedback.DOWN, true, category, request.description);
    }

    @Operation(operationId = "reportAssistantFailedGap")
    @OpenToUsers
    @PostMapping("/turns/{turnId}/report-gap")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reportFailedGap(@PathVariable String turnId, @RequestBody ReportGapRequest request) {
        String userId = actor();
        rejectUnknownFields(request.unknownFields);
        String category = requireGapCategory(request.category);
        conversations.reportFailedGap(userId, turnId, category, request.description);
    }

    @Operation(operationId = "streamAssistantChat", description = """
        Streams ready ({attempt_id}), delta and reasoning (both with {text}), tool, done, and failed events.
        Reasoning text is a fixed progress message, never model reasoning text.
        Tool events contain id, name and phase (start or end). End adds status (succeeded or failed),
        an output summary and duration_ms; raw arguments and result rows are not included in tool events.
        Done contains turn and llm_configured. Failed contains message, code and status.
        An explicit turn_id preserves that turn's context and removes later turns.
        A retry keeps the selected answer and its feedback until the replacement succeeds.
        Omit model_id to use the default. An explicit reasoning_effort must be supported by the selected model.
        If MCP is disabled, a service context still restricts catalog access, but query tools are unavailable.
        """)
    @ApiResponse(responseCode = "200", description = "Assistant event stream",
        content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE, schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "400", description = "Invalid model or reasoning effort",
        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "409", description = "The session already has a running turn",
        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @OpenToUsers
    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> chat(@RequestBody ChatRequest request) {
        String userId = actor();
        if (request.conversationId() == null || request.conversationId().isBlank()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "conversation_id");
        }
        var model = config.resolveChat(request.modelId(), request.reasoningEffort());
        var behavior = config.behavior(conversations.mode(userId, request.conversationId()));
        var timeout = behavior.timeout();
        var started = conversations.start(userId, request.conversationId(), request.message(), Boolean.TRUE.equals(request.retry()),
            request.turnId(), request.context(), timeout);
        long deadline = System.nanoTime() + timeout.toNanos();
        var emitter = streams.open(RequestContext.getUser(), started.attemptId(), timeout, events -> {
            if (!conversations.isActive(userId, started)) {
                throw new CancellationException("Assistant turn ended");
            }
            var reply = chatService.chat(started.history(), started.context(), model, behavior, started.mode(),
                deadline, events.delta(), events.reasoning(), events.tool());
            if (Thread.currentThread().isInterrupted()) {
                throw new CancellationException("Assistant turn ended");
            }
            return conversations.finish(userId, started, reply);
        }, () -> conversations.fail(userId, started));
        return ResponseEntity.ok().header("X-Accel-Buffering", "no").header("Cache-Control", "no-store").body(emitter);
    }

    @Operation(operationId = "cancelAssistantTurn", description = "Cancels the matching attempt. A stale attempt ID is a no-op; omit it to cancel the current turn.")
    @ApiResponse(responseCode = "204", description = "Attempt settled or already inactive")
    @OpenToUsers
    @DeleteMapping("/sessions/{id}/active-turn")
    public ResponseEntity<Void> cancel(@PathVariable String id,
                                       @RequestParam(name = "attempt_id", required = false) String expectedAttemptId) {
        String attemptId = conversations.cancelActive(actor(), id, expectedAttemptId);
        if (attemptId != null) {
            streams.cancel(attemptId);
        }
        return ResponseEntity.noContent().build();
    }

    @Operation(operationId = "rerunAssistantQuery")
    @ApiResponse(responseCode = "200", description = "Governed query results",
        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            array = @ArraySchema(schema = @Schema(implementation = QueryResult.class))))
    @ApiResponse(responseCode = "400", description = "MCP queries are disabled",
        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "403", description = "MS030 when the caller's data permissions refuse the query",
        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @OpenToUsers
    @PostMapping("/sessions/{id}/turns/{turnId}/queries/{queryId}")
    public WebAsyncTask<ResponseEntity<List<QueryResult>>> rerunQuery(
            @PathVariable String id,
            @PathVariable String turnId,
            @PathVariable String queryId) {
        String userId = actor();
        var user = RequestContext.getUser();
        var behavior = config.behavior(conversations.mode(userId, id));
        if (!behavior.mcpEnabled()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "MCP queries are disabled");
        }
        var timeout = behavior.timeout();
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

    @Operation(operationId = "applyAssistantProposal", description = """
        Applies a pending proposal. Send the credential the proposal's secret field names as secret; it is used
        for this call only and never stored or returned.
        Returns 409 SM_ASSISTANT_CONFLICT when the target changed after the proposal was drafted.
        """)
    @PostMapping("/proposals/{id}/apply")
    public SavedProposal apply(@PathVariable String id, @RequestBody(required = false) ApplyProposalRequest request) {
        return proposals.decide(actor(), id, true, request == null ? null : request.secret());
    }

    @Operation(operationId = "rejectAssistantProposal")
    @PostMapping("/proposals/{id}/reject")
    public SavedProposal reject(@PathVariable String id) {
        return proposals.decide(actor(), id, false, null);
    }

    private String actor() {
        var user = RequestContext.getUser();
        if (user == null) throw new DatiException(ErrorCode.AUTH_TOKEN_REQUIRED);
        return user.getName();
    }

    private static void rejectUnknownFields(List<String> fields) {
        if (!fields.isEmpty()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                "unexpected field: " + String.join(", ", fields));
        }
    }

    private static String requireGapCategory(String category) {
        if (category == null || !GAP_CATEGORIES.contains(category)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "category");
        }
        return category;
    }
}
