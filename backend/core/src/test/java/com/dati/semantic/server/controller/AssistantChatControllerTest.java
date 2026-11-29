package com.dati.semantic.server.controller;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.service.AssistantChatService;
import com.dati.semantic.domain.service.AssistantConversationService;
import com.dati.semantic.domain.service.AssistantGovernedQuery;
import com.dati.semantic.domain.service.AssistantProposalService;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AssistantChatControllerTest {
    @Test
    void aNewMessageCanOmitRetry() {
        var request = JsonUtils.fromJson("""
            {"conversation_id":"conversation","message":"New message"}
            """, AssistantChatController.ChatRequest.class);
        var conversations = mock(AssistantConversationService.class);
        var streams = mock(AssistantTurnStream.class);
        var controller = new AssistantChatController(mock(AssistantChatService.class), conversations,
            mock(AssistantProposalService.class), streams, mock(AssistantGovernedQuery.class));
        var user = mock(User.class);
        when(user.getId()).thenReturn("alice");
        when(conversations.start("alice", "conversation", "New message", false, null))
            .thenReturn(new AssistantConversationService.StartedTurn("conversation", "turn", Instant.now(), null, List.of()));
        var emitter = new SseEmitter();
        when(streams.open(eq(user), eq("conversation"), any(), any())).thenReturn(emitter);
        RequestContext.setUser(user);
        try {
            assertThat(controller.chat(request).getBody()).isSameAs(emitter);
        } finally {
            RequestContext.clear();
        }
    }
}
