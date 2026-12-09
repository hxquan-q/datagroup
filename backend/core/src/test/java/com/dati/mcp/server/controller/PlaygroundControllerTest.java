package com.dati.mcp.server.controller;

import com.dati.mcp.domain.service.PlaygroundChatService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PlaygroundController.class)
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
@DisplayName("PlaygroundController tests")
class PlaygroundControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PlaygroundChatService playgroundChatService;

    @Test
    @DisplayName("POST chat - returns reply and tool trace")
    void chat_shouldReturnReply() throws Exception {
        when(playgroundChatService.chat(eq("svc-1"), anyList(), eq("hi"), eq("model-1"), eq("high"), any(), any()))
            .thenReturn(new PlaygroundChatService.PlaygroundResult("answer", List.of(
                new PlaygroundChatService.ToolTrace("search_metadata", java.util.Map.of("keyword", "a"), true, "{}"))));

        mockMvc.perform(post("/v1/mcp-services/svc-1/playground/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"message": "hi", "model_id": "model-1", "reasoning_effort": "high",
                             "history": [{"role": "user", "content": "earlier"}]}
                            """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value("answer"))
                .andExpect(jsonPath("$.tool_calls[0].name").value("search_metadata"))
                .andExpect(jsonPath("$.tool_calls[0].success").value(true));
    }

    @Test
    @DisplayName("POST chat - blank message is rejected")
    void chat_blankMessage_should400() throws Exception {
        mockMvc.perform(post("/v1/mcp-services/svc-1/playground/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\": \" \"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST chat - invalid history role is rejected")
    void chat_invalidRole_should400() throws Exception {
        mockMvc.perform(post("/v1/mcp-services/svc-1/playground/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"message": "hi", "history": [{"role": "system", "content": "x"}]}
                            """))
                .andExpect(status().isBadRequest());
    }
}
