package com.dati.semantic.domain.service;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class SemanticIndexUpdates {
    private SemanticIndexUpdates() {}

    /** The search index follows the enclosing transaction, including batched imports. */
    public static void afterCommit(Runnable update) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            update.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_COMMITTED) {
                    update.run();
                }
            }
        });
    }
}
