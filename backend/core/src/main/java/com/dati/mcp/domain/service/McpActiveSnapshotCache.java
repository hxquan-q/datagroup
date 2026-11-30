package com.dati.mcp.domain.service;

import com.dati.datasource.domain.service.DatasourceRefreshedEvent;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.repository.dao.McpServiceSnapshotDAO;
import com.dati.mcp.repository.mapper.McpServiceSnapshotMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;
import java.util.Collections;

@Component
public class McpActiveSnapshotCache {

    private record Key(String serviceId, String versionId) {}

    private final McpServiceSnapshotDAO snapshotDAO;
    private final Cache<Key, SnapshotContent> snapshots;

    public McpActiveSnapshotCache(McpServiceSnapshotDAO snapshotDAO) {
        this(snapshotDAO, 512, Duration.ofMinutes(30));
    }

    @Autowired
    public McpActiveSnapshotCache(McpServiceSnapshotDAO snapshotDAO,
                                  @Value("${dati.cache.snapshot.maximum-size:512}") long maxSize,
                                  @Value("${dati.cache.snapshot.ttl:PT30M}") Duration ttl) {
        this.snapshotDAO = snapshotDAO;
        this.snapshots = Caffeine.newBuilder().maximumSize(maxSize).expireAfterWrite(ttl).recordStats().build();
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

    @TransactionalEventListener(fallbackExecution = true)
    public void onSnapshotPublished(SnapshotPublishedEvent event) {
        snapshots.asMap().entrySet().removeIf(entry ->
            (entry.getKey().serviceId().equals(event.serviceId())
                && entry.getKey().versionId().equals(event.previousVersionId()))
                || !Collections.disjoint(SnapshotCacheScope.subjects(entry.getValue()), event.subjectIds()));
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onDatasourceRefreshed(DatasourceRefreshedEvent event) {
        snapshots.asMap().values().removeIf(content -> SnapshotCacheScope.datasources(content).contains(event.datasourceId()));
    }

    public CacheStats stats() {
        return snapshots.stats();
    }
}
