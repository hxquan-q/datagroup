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
    private final AssistantChatService chat;

    public AssistantProposalService(AssistantProposalDAO proposals, AssistantChatService chat) {
        this.proposals = proposals;
        this.chat = chat;
    }

    @Transactional
    public SavedProposal decide(String userId, String id, boolean apply) {
        var stored = proposals.lockOwned(id, userId).orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND));
        var draft = JsonUtils.fromJson(stored.getDraft(), Proposal.class);
        var status = apply ? Status.APPLIED : Status.REJECTED;
        if (stored.getStatus() == status) return new SavedProposal(id, status, draft);
        if (stored.getStatus() != Status.PENDING) throw new DatiException(ErrorCode.SM_ASSISTANT_CONFLICT);
        if (apply) chat.applyProposal(draft);
        stored.setStatus(status);
        stored.setDecidedBy(userId);
        stored.setDecidedAt(Instant.now());
        return new SavedProposal(id, status, draft);
    }
}
