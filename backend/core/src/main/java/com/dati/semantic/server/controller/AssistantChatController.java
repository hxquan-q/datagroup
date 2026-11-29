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
