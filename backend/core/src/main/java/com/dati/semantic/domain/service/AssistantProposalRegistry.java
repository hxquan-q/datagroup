package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.semantic.domain.model.AssistantSecret;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Every kind of change the platform assistant can propose, each owned by one handler. Applying a proposal
 * first compares the target with the version and value the user reviewed, so a confirmed card never
 * overwrites a change made after it was drafted.
 */
@Service
public class AssistantProposalRegistry {

    private final Map<String, AssistantProposalHandler> handlers = new TreeMap<>();

    public AssistantProposalRegistry(List<AssistantProposalHandler> handlers) {
        for (var handler : handlers) {
            for (String kind : handler.kinds()) {
                if (this.handlers.putIfAbsent(kind, handler) != null) {
                    throw new IllegalStateException("Duplicate assistant proposal kind " + kind);
                }
            }
        }
    }

    /** All kinds, sorted. */
    public List<String> kinds() {
        return List.copyOf(handlers.keySet());
    }

    /** Payload documentation of every kind, for the propose_platform_action tool description. */
    public String describe() {
        return handlers.entrySet().stream()
            .map(entry -> entry.getKey() + " (" + entry.getValue().describe(entry.getKey()) + ")")
            .collect(Collectors.joining("; "));
    }

    public Proposal propose(String kind, String targetId, JsonNode payload, String reason) {
        return handler(kind).propose(kind, targetId, payload, reason);
    }

    /** Applies a confirmed proposal; returns the id of the object it created, or null. */
    @Transactional
    public String apply(Proposal proposal, String secret) {
        var handler = handler(proposal.kind());
        var current = handler.current(proposal);
        if (current != null && (!Objects.equals(proposal.objectVersion(), current.version())
                || !Objects.equals(proposal.currentValue(), current.value()))) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_CONFLICT);
        }
        return handler.apply(proposal, secret);
    }

    public AssistantSecret secret(String kind) {
        return handler(kind).secret(kind);
    }

    private AssistantProposalHandler handler(String kind) {
        var handler = kind == null ? null : handlers.get(kind);
        if (handler == null) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "unsupported kind " + kind);
        }
        return handler;
    }
}
