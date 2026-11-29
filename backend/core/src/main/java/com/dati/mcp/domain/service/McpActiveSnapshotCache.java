package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.repository.dao.McpServiceSnapshotDAO;
import com.dati.mcp.repository.mapper.McpServiceSnapshotMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;

@Component
public class McpActiveSnapshotCache {

    private record Key(String serviceId, String versionId) {}

    private final McpServiceSnapshotDAO snapshotDAO;
    private final Cache<Key, SnapshotContent> snapshots = Caffeine.newBuilder()
            .maximumSize(512)
            .expireAfterAccess(Duration.ofMinutes(10))
            .build();

    public McpActiveSnapshotCache(McpServiceSnapshotDAO snapshotDAO) {
        this.snapshotDAO = snapshotDAO;
    }

    public SnapshotContent get(String serviceId, String versionId) {
        if (versionId == null) {
            return null;
        }
        return snapshots.get(new Key(serviceId, versionId), key -> snapshotDAO.findById(key.versionId())
                .map(McpServiceSnapshotMapper::toModel)
                .map(snapshot -> snapshot.getContent())
                .orElse(null));
    }

    public void invalidateAfterCommit(String serviceId, String versionId) {
        if (versionId == null) {
            return;
        }
        Key key = new Key(serviceId, versionId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    snapshots.invalidate(key);
                }
            });
        } else {
            snapshots.invalidate(key);
        }
    }
}
