package com.dati.semantic.domain.service;

import com.dati.semantic.domain.model.AssistantSecret;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import tools.jackson.databind.JsonNode;

import java.util.Set;

/** One family of platform changes the assistant drafts and applies once the user confirms them. */
public interface AssistantProposalHandler {

    /** The version and value of a target in the same form a draft stores them. */
    record Current(String version, String value) {}

    Set<String> kinds();

    /** Payload documentation for one kind, embedded in the propose_platform_action tool description. */
    String describe(String kind);

    /** Drafts a change after checking the user may make it; throws SM_ASSISTANT_INVALID_DRAFT for a bad payload. */
    Proposal propose(String kind, String targetId, JsonNode payload, String reason);

    /** The target as it is now (lock it if the domain has a lock), or null when the kind creates its target. */
    Current current(Proposal proposal);

    /** Applies a confirmed change; returns the id of the object it created, or null. */
    String apply(Proposal proposal, String secret);

    /** The secret the confirmation card must ask for, or null. */
    default AssistantSecret secret(String kind) {
        return null;
    }
}
