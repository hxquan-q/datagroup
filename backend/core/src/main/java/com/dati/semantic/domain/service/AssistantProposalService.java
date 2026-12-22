package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.domain.service.AssistantConversationService.SavedProposal;
import com.dati.semantic.repository.dao.AssistantProposalDAO;
import com.dati.semantic.repository.po.AssistantProposalPO;
import com.dati.semantic.repository.po.AssistantProposalPO.Status;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;

@Service
public class AssistantProposalService {
    private final AssistantProposalDAO proposals;
    private final AssistantProposalRegistry registry;
    private final TransactionTemplate transactions;

    public AssistantProposalService(AssistantProposalDAO proposals, AssistantProposalRegistry registry,
                                    PlatformTransactionManager transactionManager) {
        this.proposals = proposals;
        this.registry = registry;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /**
     * Applies or rejects a pending proposal of the user. {@code secret} is the credential typed into the
     * confirmation card; it reaches the handler and is not stored. The decision runs in one transaction that holds
     * the proposal's row lock. When applying fails with a domain error, that transaction rolls back, a second one
     * records the error on the still pending proposal, and the error is rethrown; a later decision clears it.
     */
    public SavedProposal decide(String userId, String id, boolean apply, String secret) {
        try (var warnings = IndexSyncWarningContext.begin()) {
            SavedProposal saved = transactions.execute(status -> decideLocked(userId, id, apply, secret));
            String warning = warnings.summary();
            return warning != null && saved != null ? saved.withIndexSyncWarning(warning) : saved;
        } catch (DatiException error) {
            if (apply) {
                transactions.executeWithoutResult(status -> recordFailure(userId, id, error));
            }
            throw error;
        }
    }

    private SavedProposal decideLocked(String userId, String id, boolean apply, String secret) {
        var stored = proposals.lockOwned(id, userId).orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND));
        var status = apply ? Status.APPLIED : Status.REJECTED;
        if (stored.getStatus() == status) return SavedProposal.of(stored, registry);
        if (stored.getStatus() != Status.PENDING) throw new DatiException(ErrorCode.SM_ASSISTANT_CONFLICT);
        if (apply) {
            stored.setResultId(registry.apply(JsonUtils.fromJson(stored.getDraft(), Proposal.class), secret));
        }
        stored.setStatus(status);
        stored.setLastError(null);
        stored.setDecidedBy(userId);
        stored.setDecidedAt(Instant.now());
        return SavedProposal.of(stored, registry);
    }

    private void recordFailure(String userId, String id, DatiException error) {
        String text = error.getCode().name() + ": " + error.getMessage();
        proposals.lockOwned(id, userId).filter(stored -> stored.getStatus() == Status.PENDING).ifPresent(stored ->
            stored.setLastError(text.length() > AssistantProposalPO.LAST_ERROR_LENGTH
                ? text.substring(0, AssistantProposalPO.LAST_ERROR_LENGTH) : text));
    }
}
