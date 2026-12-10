package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.domain.service.AssistantConversationService.SavedProposal;
import com.dati.semantic.repository.dao.AssistantProposalDAO;
import com.dati.semantic.repository.po.AssistantProposalPO.Status;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
public class AssistantProposalService {
    private final AssistantProposalDAO proposals;
    private final AssistantProposalRegistry registry;

    public AssistantProposalService(AssistantProposalDAO proposals, AssistantProposalRegistry registry) {
        this.proposals = proposals;
        this.registry = registry;
    }

    /**
     * Applies or rejects a pending proposal of the user. {@code secret} is the credential typed into the
     * confirmation card; it reaches the handler and is not stored.
     */
    @Transactional
    public SavedProposal decide(String userId, String id, boolean apply, String secret) {
        var stored = proposals.lockOwned(id, userId).orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND));
        var status = apply ? Status.APPLIED : Status.REJECTED;
        if (stored.getStatus() == status) return SavedProposal.of(stored, registry);
        if (stored.getStatus() != Status.PENDING) throw new DatiException(ErrorCode.SM_ASSISTANT_CONFLICT);
        if (apply) {
            stored.setResultId(registry.apply(JsonUtils.fromJson(stored.getDraft(), Proposal.class), secret));
        }
        stored.setStatus(status);
        stored.setDecidedBy(userId);
        stored.setDecidedAt(Instant.now());
        return SavedProposal.of(stored, registry);
    }
}
