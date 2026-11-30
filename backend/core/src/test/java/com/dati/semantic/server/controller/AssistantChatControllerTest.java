package com.dati.semantic.server.controller;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.exception.GlobalExceptionHandler;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryReference;
import com.dati.semantic.domain.model.AssistantTrace;
import com.dati.semantic.domain.model.AssistantTrace.Tool;
import com.dati.semantic.domain.model.AssistantTrace.ToolEvent;
import com.dati.semantic.domain.service.AssistantChatService;
import com.dati.semantic.domain.service.AssistantConfigService;
import com.dati.semantic.domain.service.AssistantConversationService;
import com.dati.semantic.domain.service.AssistantGovernedQuery;
import com.dati.semantic.domain.service.AssistantProposalService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.async.WebAsyncTask;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AssistantChatControllerTest {
    private final AssistantConfigService.BehaviorSettings behavior =
        new AssistantConfigService.BehaviorSettings(null, 6, 125);

    private AssistantConfigService config() {
        var config = mock(AssistantConfigService.class);
        when(config.behavior()).thenReturn(behavior);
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
            .thenReturn(new QueryReference("query", "service", arguments));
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
            .thenReturn(new AssistantConversationService.StartedTurn("conversation", "turn", "attempt", null, List.of()));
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
        var canceled = new AssistantConversationService.StartedTurn("c", "t", "canceled", null, List.of());
        var live = new AssistantConversationService.StartedTurn("c", "t", "live", null, List.of());
        when(conversations.start("alice", "c", "Hello", false, null, null, Duration.ofSeconds(125)))
            .thenReturn(canceled, live);
        when(conversations.isActive("alice", live)).thenReturn(true);
        var reply = new AssistantChatService.ChatReply("answer", List.of(), true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY);
        when(chat.chat(eq(List.of()), eq(null), eq(behavior), anyLong(), any(), any(), any())).thenAnswer(call -> {
            Consumer<String> reasoning = call.getArgument(5);
            Consumer<ToolEvent> tool = call.getArgument(6);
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
}
