package com.dati.mcp.server.controller;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.IdResponse;
import com.dati.mcp.domain.service.PlaygroundChatService;
import com.dati.mcp.repository.dao.PlaygroundSessionDAO;
import com.dati.mcp.repository.po.PlaygroundSessionPO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Proving-ground conversation history: save, list, restore, and delete per-user transcripts. */
@RestController
@RequestMapping("/v1/mcp-services/{serviceId}/playground/sessions")
public class PlaygroundSessionController {

    private final PlaygroundSessionDAO sessionDAO;
    private final PlaygroundChatService playgroundChatService;

    public PlaygroundSessionController(PlaygroundSessionDAO sessionDAO, PlaygroundChatService playgroundChatService) {
        this.sessionDAO = sessionDAO;
        this.playgroundChatService = playgroundChatService;
    }

    public record SessionVO(String id, String title, String transcript, java.time.Instant updated_at) {
    }

    public record SaveRequest(@NotBlank @Size(max = 200) String title,
                              @NotBlank @Size(max = 200_000) String transcript,
                              @Size(max = 64) String sessionId) {
    }

    @GetMapping
    public List<SessionVO> list(@PathVariable String serviceId) {
        playgroundChatService.requireAccess(serviceId);
        String userId = RequestContext.getUser().getId();
        return sessionDAO.findByUserIdAndServiceIdAndDeletedFalseOrderByUpdatedAtDesc(userId, serviceId).stream()
            .map(po -> new SessionVO(po.getId(), po.getTitle(), null, po.getUpdatedAt()))
            .toList();
    }

    @GetMapping("/{sessionId}")
    public SessionVO detail(@PathVariable String serviceId, @PathVariable String sessionId) {
        playgroundChatService.requireAccess(serviceId);
        PlaygroundSessionPO po = mustOwn(serviceId, sessionId);
        return new SessionVO(po.getId(), po.getTitle(), po.getTranscript(), po.getUpdatedAt());
    }

    @PostMapping
    public IdResponse save(@PathVariable String serviceId, @Valid @RequestBody SaveRequest request) {
        playgroundChatService.requireAccess(serviceId);
        String userId = RequestContext.getUser().getId();
        PlaygroundSessionPO po;
        if (request.sessionId() != null && !request.sessionId().isBlank()) {
            po = mustOwn(serviceId, request.sessionId());
        } else {
            po = new PlaygroundSessionPO();
            po.setUserId(userId);
            po.setServiceId(serviceId);
        }
        po.setTitle(request.title());
        po.setTranscript(request.transcript());
        return new IdResponse(sessionDAO.save(po).getId());
    }

    @DeleteMapping("/{sessionId}")
    public void delete(@PathVariable String serviceId, @PathVariable String sessionId) {
        playgroundChatService.requireAccess(serviceId);
        PlaygroundSessionPO po = mustOwn(serviceId, sessionId);
        po.setDeleted(true);
        sessionDAO.save(po);
    }

    private PlaygroundSessionPO mustOwn(String serviceId, String sessionId) {
        String userId = RequestContext.getUser().getId();
        PlaygroundSessionPO po = sessionDAO.findByIdAndUserIdAndDeletedFalse(sessionId, userId)
            .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND));
        if (!serviceId.equals(po.getServiceId())) {
            throw new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND);
        }
        return po;
    }
}
