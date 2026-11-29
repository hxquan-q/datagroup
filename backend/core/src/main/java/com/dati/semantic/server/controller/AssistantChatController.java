package com.dati.semantic.server.controller;

import com.dati.semantic.domain.service.AssistantChatService;
import com.dati.semantic.domain.service.AssistantChatService.ChatReply;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Conversational semantic assistant endpoints. Chat is read-only: the model may
 * inspect the catalog and draft proposals, but writes only happen through the
 * apply endpoint once the user confirms a proposal in the UI.
 */
@RestController
@RequestMapping("/v1/assistant")
public class AssistantChatController {

    public record ChatRequest(List<Map<String, String>> messages) {
    }

    public record ApplyRequest(String kind, String target_id, String target_name, String field,
                               String current_value, String proposed_value, String reason) {
    }

    public record ApplyResponse(String result) {
    }

    private final AssistantChatService chatService;

    public AssistantChatController(AssistantChatService chatService) {
        this.chatService = chatService;
    }

    @PostMapping("/chat")
    public ChatReply chat(@RequestBody ChatRequest request) {
        return chatService.chat(request.messages() == null ? List.of() : request.messages());
    }

    @PostMapping("/proposals/apply")
    public ApplyResponse apply(@RequestBody ApplyRequest request) {
        Proposal proposal = new Proposal(request.kind(), request.target_id(), request.target_name(),
            request.field(), request.current_value(), request.proposed_value(), request.reason());
        return new ApplyResponse(chatService.applyProposal(proposal));
    }
}
