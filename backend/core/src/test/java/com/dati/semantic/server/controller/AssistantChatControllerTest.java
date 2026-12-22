package com.dati.semantic.server.controller;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.exception.GlobalExceptionHandler;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryReference;
import com.dati.semantic.domain.model.AssistantMode;
import com.dati.semantic.domain.model.AssistantPageContext;
import com.dati.semantic.domain.model.AssistantReasoningEffort;
import com.dati.semantic.domain.model.AssistantTrace;
import com.dati.semantic.domain.model.AssistantTrace.Tool;
import com.dati.semantic.domain.model.AssistantTrace.ToolEvent;
import com.dati.semantic.domain.service.AssistantChatService;
import com.dati.semantic.domain.service.AssistantConfigService;
import com.dati.semantic.domain.service.AssistantConversationService;
import com.dati.semantic.domain.service.AssistantGovernedQuery;
import com.dati.semantic.domain.service.AssistantProposalService;
import com.dati.semantic.repository.po.AssistantMessagePO.Feedback;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.async.WebAsyncTask;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AssistantChatControllerTest {
    private final AssistantConfigService.BehaviorSettings behavior =
        new AssistantConfigService.BehaviorSettings(null, 125, true, true);
    private final AssistantConfigService.ChatModel model = new AssistantConfigService.ChatModel(
        new AssistantConfigService.EffectiveConfig("http://localhost/v1", null, "chosen", "database"), null);

    private AssistantConfigService config() {
        var config = mock(AssistantConfigService.class);
        when(config.behavior(any())).thenReturn(behavior);
        when(config.resolveChat(null, null)).thenReturn(model);
        return config;
    }
    @Test
    void rerunUsesTheChatDeadlineAndPreservesTheAuthenticatedUser() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        var queries = mock(AssistantGovernedQuery.class);
        var controller = new AssistantChatController(mock(AssistantChatService.class), conversations,
            mock(AssistantProposalService.class), mock(AssistantTurnStream.class), queries, config());
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        var arguments = Map.<String, Object>of("metric", "m1");
        when(conversations.queryReference("alice", "conversation", "turn", "query"))
            .thenReturn(new QueryReference("query", "service", "s1", arguments));
        Object response;
        RequestContext.setUser(user);
        try {
            response = controller.rerunQuery("conversation", "turn", "query");
        } finally {
            RequestContext.clear();
        }
        assertThat(response).isInstanceOf(WebAsyncTask.class);
        var task = (WebAsyncTask<?>) response;
        assertThat(task.getTimeout()).isEqualTo(125_000L);
        when(queries.query(eq("service"), eq(arguments), anyLong())).thenAnswer(call -> {
            assertThat(RequestContext.getUser()).isSameAs(user);
            return List.of();
        });
        assertThat(task.getCallable().call()).isNotNull();
        assertThat(RequestContext.getUser()).isNull();
    }

    @Test
    void aNewMessageCanOmitRetry() {
        var request = JsonUtils.fromJson("""
            {"conversation_id":"conversation","message":"New message"}
            """, AssistantChatController.ChatRequest.class);
        var conversations = mock(AssistantConversationService.class);
        var streams = mock(AssistantTurnStream.class);
        var controller = new AssistantChatController(mock(AssistantChatService.class), conversations,
            mock(AssistantProposalService.class), streams, mock(AssistantGovernedQuery.class), config());
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        when(conversations.start("alice", "conversation", "New message", false, null, null, Duration.ofSeconds(125)))
            .thenReturn(new AssistantConversationService.StartedTurn("conversation", "turn", "attempt", AssistantMode.chat, null, List.of()));
        var emitter = new SseEmitter();
        when(streams.open(eq(user), eq("attempt"), eq(Duration.ofSeconds(125)), any(), any())).thenReturn(emitter);
        RequestContext.setUser(user);
        try {
            assertThat(controller.chat(request).getBody()).isSameAs(emitter);
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void conversationsAreCreatedAndListedPerModeAndATurnRunsInItsConversationsMode() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        var chat = mock(AssistantChatService.class);
        var config = config();
        var platformBehavior = new AssistantConfigService.BehaviorSettings(null, 125, true, false);
        when(conversations.mode("alice", "c")).thenReturn(AssistantMode.platform);
        when(config.behavior(AssistantMode.platform)).thenReturn(platformBehavior);
        var started = new AssistantConversationService.StartedTurn("c", "t", "attempt", AssistantMode.platform, null, List.of());
        when(conversations.start("alice", "c", "Connect", false, null, null, platformBehavior.timeout())).thenReturn(started);
        when(conversations.isActive("alice", started)).thenReturn(true);
        var reply = new AssistantChatService.ChatReply("answer", List.of(), true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY);
        when(chat.chat(eq(List.of()), eq(null), eq(model), eq(platformBehavior), eq(AssistantMode.platform), anyLong(),
            any(), any(), any())).thenReturn(reply);
        when(conversations.finish("alice", started, reply)).thenReturn(new AssistantConversationService.TurnResult(null, true));
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        var streams = new AssistantTurnStream();
        try {
            var controller = new AssistantChatController(chat, conversations, mock(AssistantProposalService.class),
                streams, mock(AssistantGovernedQuery.class), config);
            var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
            RequestContext.setUser(user);
            try {
                mvc.perform(post("/v1/assistant/sessions").contentType("application/json").content("{}"))
                    .andExpect(status().isBadRequest());
                mvc.perform(get("/v1/assistant/sessions")).andExpect(status().isBadRequest());
                mvc.perform(get("/v1/assistant/sessions").param("mode", "admin")).andExpect(status().isBadRequest());
                verifyNoInteractions(conversations);

                mvc.perform(post("/v1/assistant/sessions").contentType("application/json").content("{\"mode\":\"platform\"}"))
                    .andExpect(status().isOk());
                mvc.perform(get("/v1/assistant/sessions").param("mode", "platform")).andExpect(status().isOk());
                verify(conversations).create("alice", AssistantMode.platform);
                verify(conversations).list("alice", AssistantMode.platform, null);

                var result = mvc.perform(post("/v1/assistant/chat").contentType("application/json")
                        .accept("text/event-stream").content("{\"conversation_id\":\"c\",\"message\":\"Connect\"}"))
                    .andExpect(request().asyncStarted()).andReturn();
                var response = mvc.perform(asyncDispatch(result)).andExpect(status().isOk()).andReturn().getResponse();
                assertThat(response.getContentAsString()).contains("event:done");
                verify(chat).chat(eq(List.of()), eq(null), eq(model), eq(platformBehavior), eq(AssistantMode.platform),
                    anyLong(), any(), any(), any());
            } finally {
                RequestContext.clear();
            }
        } finally {
            streams.close();
        }
    }

    @Test
    void cancelCommitsBeforeStoppingTheMatchingWorker() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        var streams = mock(AssistantTurnStream.class);
        var controller = new AssistantChatController(mock(AssistantChatService.class), conversations,
            mock(AssistantProposalService.class), streams, mock(AssistantGovernedQuery.class), config());
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        when(conversations.cancelActive("alice", "c", "old-attempt")).thenReturn("old-attempt");
        when(conversations.cancelActive("alice", "c", "stale")).thenReturn(null);
        RequestContext.setUser(user);
        try {
            mvc.perform(delete("/v1/assistant/sessions/c/active-turn").param("attempt_id", "old-attempt"))
                .andExpect(status().isNoContent());
            mvc.perform(delete("/v1/assistant/sessions/c/active-turn").param("attempt_id", "stale"))
                .andExpect(status().isNoContent());
            var order = inOrder(conversations, streams);
            order.verify(conversations).cancelActive("alice", "c", "old-attempt");
            order.verify(streams).cancel("old-attempt");
            order.verify(conversations).cancelActive("alice", "c", "stale");
            order.verifyNoMoreInteractions();
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void anAttemptCanceledBeforeRegistrationDoesNotRunAndLiveEventsUseSseFrames() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        var chat = mock(AssistantChatService.class);
        var streams = new AssistantTurnStream();
        var controller = new AssistantChatController(chat, conversations, mock(AssistantProposalService.class),
            streams, mock(AssistantGovernedQuery.class), config());
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        var canceled = new AssistantConversationService.StartedTurn("c", "t", "canceled", AssistantMode.chat, null, List.of());
        var live = new AssistantConversationService.StartedTurn("c", "t", "live", AssistantMode.chat, null, List.of());
        when(conversations.start("alice", "c", "Hello", false, null, null, Duration.ofSeconds(125)))
            .thenReturn(canceled, live);
        when(conversations.isActive("alice", live)).thenReturn(true);
        var reply = new AssistantChatService.ChatReply("answer", List.of(), true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY);
        when(chat.chat(eq(List.of()), eq(null), eq(model), eq(behavior), any(), anyLong(), any(), any(), any())).thenAnswer(call -> {
            Consumer<String> reasoning = call.getArgument(7);
            Consumer<ToolEvent> tool = call.getArgument(8);
            reasoning.accept("Analyzing");
            tool.accept(ToolEvent.start("safe-id", "list_subjects"));
            tool.accept(ToolEvent.end(new Tool("safe-id", "list_subjects", null, AssistantTrace.Status.succeeded, "summary", 1)));
            return reply;
        });
        when(conversations.finish("alice", live, reply)).thenReturn(new AssistantConversationService.TurnResult(null, true));
        RequestContext.setUser(user);
        try {
            var request = post("/v1/assistant/chat").contentType("application/json").accept("text/event-stream")
                .content("{\"conversation_id\":\"c\",\"message\":\"Hello\"}");
            var first = mvc.perform(request).andExpect(request().asyncStarted()).andReturn();
            mvc.perform(asyncDispatch(first)).andExpect(status().isOk());
            verifyNoInteractions(chat);
            verify(conversations).fail("alice", canceled);

            var second = mvc.perform(request).andExpect(request().asyncStarted()).andReturn();
            var response = mvc.perform(asyncDispatch(second)).andExpect(status().isOk()).andReturn().getResponse();
            assertThat(response.getContentAsString()).containsSubsequence("event:ready", "\"attempt_id\":\"live\"", "event:reasoning",
                "\"text\":\"Analyzing\"", "event:tool", "\"phase\":\"start\"", "event:tool",
                "\"phase\":\"end\"", "\"status\":\"succeeded\"", "event:done");
        } finally {
            RequestContext.clear();
            streams.close();
        }
    }

    @Test
    void capabilitiesRequireOnlyAuthenticationAndModelValidationPrecedesTheAttempt() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        var config = config();
        when(config.capabilities(AssistantMode.chat)).thenReturn(new AssistantConfigService.Capabilities(List.of(), false, true));
        when(config.resolveChat("missing", AssistantReasoningEffort.high))
            .thenThrow(new DatiException(ErrorCode.INVALID_PARAMETER, "model_id"));
        var controller = new AssistantChatController(mock(AssistantChatService.class), conversations,
            mock(AssistantProposalService.class), mock(AssistantTurnStream.class), mock(AssistantGovernedQuery.class), config);
        var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
        var user = mock(User.class);
        when(user.getName()).thenReturn("ordinary-user");
        RequestContext.setUser(user);
        try {
            mvc.perform(get("/v1/assistant/capabilities"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.models").isEmpty())
                .andExpect(jsonPath("$.commands_enabled").value(false))
                .andExpect(jsonPath("$.mcp_enabled").value(true));
            mvc.perform(post("/v1/assistant/chat").contentType("application/json").accept("text/event-stream")
                    .content("""
                        {"conversation_id":"c","message":"ask","model_id":"missing","reasoning_effort":"high"}
                        """))
                .andExpect(status().isBadRequest());
            mvc.perform(post("/v1/assistant/chat").contentType("application/json").accept("text/event-stream")
                    .content("""
                        {"conversation_id":"c","message":"ask","reasoning_effort":0}
                        """))
                .andExpect(status().isBadRequest());
            verifyNoInteractions(conversations);
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void disablingMcpBlocksQueryRerunsButKeepsServiceContextForNewMessagesAndRetries() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        var chat = mock(AssistantChatService.class);
        var queries = mock(AssistantGovernedQuery.class);
        var config = config();
        var disabled = new AssistantConfigService.BehaviorSettings(null, 125, false, false);
        when(config.behavior(any())).thenReturn(disabled);
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        var stored = new AssistantConversationService.StartedTurn("c", "t", "attempt", AssistantMode.chat,
            new AssistantPageContext(null, "old-service", null, null, null), List.of());
        when(conversations.start("alice", "c", null, true, null, null, disabled.timeout())).thenReturn(stored);
        when(conversations.start("alice", "c", "ask", false, null, stored.context(), disabled.timeout())).thenReturn(stored);
        when(conversations.isActive("alice", stored)).thenReturn(true);
        var reply = new AssistantChatService.ChatReply("answer", List.of(), true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY);
        when(conversations.finish("alice", stored, reply)).thenReturn(new AssistantConversationService.TurnResult(null, true));
        var streams = new AssistantTurnStream();
        try {
            var controller = new AssistantChatController(chat, conversations, mock(AssistantProposalService.class),
                streams, queries, config);
            var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
            RequestContext.setUser(user);
            try {
                mvc.perform(post("/v1/assistant/sessions/c/turns/t/queries/q")).andExpect(status().isBadRequest());
                verify(conversations, never()).queryReference(any(), any(), any(), any());
                verifyNoInteractions(queries);

                var catalogContext = stored.context();
                when(chat.chat(eq(List.of()), eq(catalogContext), eq(model), eq(disabled), any(), anyLong(), any(), any(), any()))
                    .thenReturn(reply);
                for (String body : List.of("""
                    {"conversation_id":"c","message":"ask","context":{"mcp_service_id":"old-service"}}
                    """, "{\"conversation_id\":\"c\",\"retry\":true}")) {
                    var result = mvc.perform(post("/v1/assistant/chat").contentType("application/json")
                            .accept("text/event-stream").content(body))
                        .andExpect(request().asyncStarted()).andReturn();
                    var response = mvc.perform(asyncDispatch(result)).andExpect(status().isOk()).andReturn().getResponse();
                    assertThat(response.getContentAsString()).contains("event:done");
                }
                verify(chat, times(2)).chat(eq(List.of()), eq(catalogContext), eq(model), eq(disabled),
                    eq(AssistantMode.chat), anyLong(), any(), any(), any());
                verifyNoInteractions(queries);
            } finally {
                RequestContext.clear();
            }
        } finally {
            streams.close();
        }
    }

    @Test
    void applyPassesTheConfirmationSecretThroughAndWorksWithoutABody() throws Exception {
        var proposals = mock(AssistantProposalService.class);
        var controller = new AssistantChatController(mock(AssistantChatService.class), mock(AssistantConversationService.class),
            proposals, mock(AssistantTurnStream.class), mock(AssistantGovernedQuery.class), config());
        var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        when(proposals.decide("alice", "stale", true, null)).thenThrow(new DatiException(ErrorCode.SM_ASSISTANT_CONFLICT));
        RequestContext.setUser(user);
        try {
            mvc.perform(post("/v1/assistant/proposals/p1/apply").contentType("application/json")
                    .content("{\"secret\":\"sk-typed-in-card\"}"))
                .andExpect(status().isOk());
            mvc.perform(post("/v1/assistant/proposals/p2/apply")).andExpect(status().isOk());
            mvc.perform(post("/v1/assistant/proposals/p3/reject")).andExpect(status().isOk());
            mvc.perform(post("/v1/assistant/proposals/stale/apply"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SM014"));
            verify(proposals).decide("alice", "p1", true, "sk-typed-in-card");
            verify(proposals).decide("alice", "p2", true, null);
            verify(proposals).decide("alice", "p3", false, null);
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void feedbackAcceptsExplicitNullAndConflictReturnsJsonBeforeStreaming() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        var streams = mock(AssistantTurnStream.class);
        var controller = new AssistantChatController(mock(AssistantChatService.class), conversations,
            mock(AssistantProposalService.class), streams, mock(AssistantGovernedQuery.class), config());
        var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        when(conversations.start("alice", "c", null, true, "t", null, Duration.ofSeconds(125)))
            .thenThrow(new DatiException(ErrorCode.SM_ASSISTANT_CONFLICT));
        RequestContext.setUser(user);
        try {
            mvc.perform(put("/v1/assistant/messages/reply/feedback").contentType("application/json")
                    .content("{\"feedback\":null}"))
                .andExpect(status().isNoContent());
            verify(conversations).setFeedback("alice", "reply", null);
            mvc.perform(put("/v1/assistant/messages/reply/feedback").contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
            mvc.perform(post("/v1/assistant/chat").contentType("application/json").accept("text/event-stream")
                    .content("{\"conversation_id\":\"c\",\"turn_id\":\"t\",\"retry\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SM014"));
            verifyNoInteractions(streams);
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void feedbackKeepsOrdinaryRatingAndWithdrawalCallsWithoutReportFields() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        var mvc = conversationMvc(conversations);
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        RequestContext.setUser(user);
        try {
            mvc.perform(put("/v1/assistant/messages/reply-1/feedback").contentType("application/json")
                    .content("{\"feedback\":\"UP\"}"))
                .andExpect(status().isNoContent());
            mvc.perform(put("/v1/assistant/messages/reply-1/feedback").contentType("application/json")
                    .content("{\"feedback\":\"DOWN\",\"report_gap\":false,\"category\":\"WRONG_ANSWER\"}"))
                .andExpect(status().isNoContent());
            mvc.perform(put("/v1/assistant/messages/reply-1/feedback").contentType("application/json")
                    .content("{\"feedback\":null}"))
                .andExpect(status().isNoContent());
            verify(conversations).setFeedback("alice", "reply-1", Feedback.UP);
            verify(conversations).setFeedback("alice", "reply-1", Feedback.DOWN);
            verify(conversations).setFeedback("alice", "reply-1", null);
            verify(conversations, never()).setFeedback(any(), any(), any(), anyBoolean(), any(), any());
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void feedbackReportsGapForEveryLegalCategoryOnlyWhenExplicitlyRequested() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        var mvc = conversationMvc(conversations);
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        RequestContext.setUser(user);
        try {
            for (String category : List.of("WRONG_ANSWER", "MISSING_KNOWLEDGE", "QUERY_FAILED", "OTHER")) {
                mvc.perform(put("/v1/assistant/messages/reply-1/feedback").contentType("application/json")
                        .content("{\"feedback\":\"DOWN\",\"report_gap\":true,\"category\":\"" + category + "\"}"))
                    .andExpect(status().isNoContent());
                verify(conversations).setFeedback("alice", "reply-1", Feedback.DOWN, true, category, null);
            }
            mvc.perform(put("/v1/assistant/messages/reply-1/feedback").contentType("application/json")
                    .content("{\"feedback\":\"DOWN\",\"report_gap\":true,\"category\":\"WRONG_ANSWER\","
                        + "\"description\":\"wrong total\"}"))
                .andExpect(status().isNoContent());
            verify(conversations).setFeedback("alice", "reply-1", Feedback.DOWN, true, "WRONG_ANSWER", "wrong total");
            verify(conversations, never()).setFeedback(any(), any(), any());
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void feedbackRejectsGapReportsThatAreNotDownOrHaveInvalidCategory() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        var mvc = conversationMvc(conversations);
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        RequestContext.setUser(user);
        try {
            for (String body : List.of(
                "{\"feedback\":\"DOWN\",\"report_gap\":true}",
                "{\"feedback\":\"DOWN\",\"report_gap\":true,\"category\":null}",
                "{\"feedback\":\"DOWN\",\"report_gap\":true,\"category\":\"UNKNOWN\"}",
                "{\"feedback\":\"DOWN\",\"report_gap\":true,\"category\":\"wrong_answer\"}",
                "{\"feedback\":\"UP\",\"report_gap\":true,\"category\":\"WRONG_ANSWER\"}",
                "{\"feedback\":null,\"report_gap\":true,\"category\":\"WRONG_ANSWER\"}"
            )) {
                mvc.perform(put("/v1/assistant/messages/reply-1/feedback").contentType("application/json")
                        .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("CM001"));
            }
            verifyNoInteractions(conversations);
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void gapRequestsRejectClientSuppliedOwnershipFields() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        var mvc = conversationMvc(conversations);
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        RequestContext.setUser(user);
        try {
            for (String field : List.of(
                "service_id", "mcp_service_id", "service_version", "version", "user_id", "created_by"
            )) {
                mvc.perform(put("/v1/assistant/messages/reply-1/feedback").contentType("application/json")
                        .content("{\"feedback\":\"DOWN\",\"report_gap\":true,\"category\":\"WRONG_ANSWER\",\""
                            + field + "\":\"forged\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("CM001"))
                    .andExpect(jsonPath("$.message").value(containsString(field)));
                mvc.perform(post("/v1/assistant/turns/turn-1/report-gap").contentType("application/json")
                        .content("{\"category\":\"QUERY_FAILED\",\"" + field + "\":\"forged\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("CM001"))
                    .andExpect(jsonPath("$.message").value(containsString(field)));
            }
            mvc.perform(put("/v1/assistant/messages/reply-1/feedback").contentType("application/json")
                    .content("{\"feedback\":\"UP\",\"service_id\":\"forged\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CM001"))
                .andExpect(jsonPath("$.message").value(containsString("service_id")));
            verifyNoInteractions(conversations);
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void failedTurnGapReportPostsCategoryAndOptionalDescriptionThroughTheService() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        var mvc = conversationMvc(conversations);
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        RequestContext.setUser(user);
        try {
            mvc.perform(post("/v1/assistant/turns/turn-1/report-gap").contentType("application/json")
                    .content("{\"category\":\"QUERY_FAILED\",\"description\":\"timeout\"}"))
                .andExpect(status().isNoContent());
            mvc.perform(post("/v1/assistant/turns/turn-1/report-gap").contentType("application/json")
                    .content("{\"category\":\"OTHER\"}"))
                .andExpect(status().isNoContent());
            verify(conversations).reportFailedGap("alice", "turn-1", "QUERY_FAILED", "timeout");
            verify(conversations).reportFailedGap("alice", "turn-1", "OTHER", null);
            verify(conversations, never()).setFeedback(any(), any(), any());
            verify(conversations, never()).setFeedback(any(), any(), any(), anyBoolean(), any(), any());
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void failedTurnGapReportRejectsMissingOrInvalidCategory() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        var mvc = conversationMvc(conversations);
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        RequestContext.setUser(user);
        try {
            for (String body : List.of(
                "{}",
                "{\"category\":null}",
                "{\"category\":\"UNKNOWN\"}",
                "{\"category\":\"other\"}"
            )) {
                mvc.perform(post("/v1/assistant/turns/turn-1/report-gap").contentType("application/json")
                        .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("CM001"));
            }
            verifyNoInteractions(conversations);
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void gapEndpointsRequireAuthenticationAndPropagateOwnershipFailures() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        var mvc = conversationMvc(conversations);
        try {
            mvc.perform(put("/v1/assistant/messages/reply-1/feedback").contentType("application/json")
                    .content("{\"feedback\":\"DOWN\",\"report_gap\":true,\"category\":\"WRONG_ANSWER\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH009"));
            mvc.perform(post("/v1/assistant/turns/turn-1/report-gap").contentType("application/json")
                    .content("{\"category\":\"QUERY_FAILED\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH009"));
            verifyNoInteractions(conversations);

            var user = mock(User.class);
            when(user.getName()).thenReturn("alice");
            RequestContext.setUser(user);
            doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(conversations)
                .setFeedback("alice", "reply-1", Feedback.DOWN, true, "WRONG_ANSWER", null);
            doThrow(new DatiException(ErrorCode.NOT_FOUND)).when(conversations)
                .reportFailedGap("alice", "turn-1", "QUERY_FAILED", null);
            mvc.perform(put("/v1/assistant/messages/reply-1/feedback").contentType("application/json")
                    .content("{\"feedback\":\"DOWN\",\"report_gap\":true,\"category\":\"WRONG_ANSWER\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
            mvc.perform(post("/v1/assistant/turns/turn-1/report-gap").contentType("application/json")
                    .content("{\"category\":\"QUERY_FAILED\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CM002"));
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void otherAssistantEndpointsKeepGlobalUnknownPropertyHandling() throws Exception {
        var conversations = mock(AssistantConversationService.class);
        when(conversations.create("alice", AssistantMode.chat)).thenReturn(
            new AssistantConversationService.Conversation("c", "title", "now", AssistantMode.chat));
        var mvc = conversationMvc(conversations);
        var user = mock(User.class);
        when(user.getName()).thenReturn("alice");
        RequestContext.setUser(user);
        try {
            mvc.perform(post("/v1/assistant/sessions").contentType("application/json")
                    .content("{\"mode\":\"chat\",\"service_id\":\"ignored\"}"))
                .andExpect(status().isOk());
            verify(conversations).create("alice", AssistantMode.chat);
        } finally {
            RequestContext.clear();
        }
    }

    private MockMvc conversationMvc(AssistantConversationService conversations) {
        var controller = new AssistantChatController(mock(AssistantChatService.class), conversations,
            mock(AssistantProposalService.class), mock(AssistantTurnStream.class),
            mock(AssistantGovernedQuery.class), config());
        return MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    }
}
