package com.dati.semantic.domain.service;

import com.dati.semantic.domain.model.MetadataIndexRefreshedEvent;
import com.dati.semantic.repository.dao.SemanticChangeFactDAO;
import com.dati.semantic.repository.po.SemanticChangeFactPO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Records server-observed live metadata and snapshot revision facts plus after-commit index sync outcomes.
 * Persists facts into {@code semantic_change_fact} when JPA is wired (falling back to in-memory storage in unit tests)
 * so QA log closure verifies real database-recorded changes across restarts.
 */
@Slf4j
@Service
public class SemanticRevisionRegistry {

    public enum IndexSyncStatus {
        PENDING, SYNCED, FAILED, NOT_APPLICABLE
    }

    public enum ObjectType {
        TABLE, COLUMN, COLUMN_VALUE, TERM, METRIC, TABLE_RELATION, CONCEPT, CONCEPT_RELATION
    }

    private static final EnumSet<ObjectType> LIVE_TYPES = EnumSet.of(
            ObjectType.TABLE, ObjectType.COLUMN, ObjectType.COLUMN_VALUE, ObjectType.TERM);
    private static final EnumSet<IndexSyncStatus> REBUILDABLE_STATUSES = EnumSet.of(
            IndexSyncStatus.PENDING, IndexSyncStatus.FAILED);

    public record ChangeFact(
            ObjectType objectType,
            String objectId,
            String datasourceId,
            String subjectId,
            String beforeRef,
            String afterRef,
            Instant changedAt,
            IndexSyncStatus indexSyncStatus,
            String indexSyncError
    ) {
        public ChangeFact withSyncStatus(IndexSyncStatus status, String error) {
            return new ChangeFact(objectType, objectId, datasourceId, subjectId,
                    beforeRef, afterRef, changedAt, status, error);
        }

        public boolean isLiveMetadata() {
            return LIVE_TYPES.contains(objectType);
        }
    }

    private static final int MAX_FACTS_PER_OBJECT = 10;
    private static final int ERROR_LIMIT = 512;
    private static final int MARK_BATCH_SIZE = 500;

    private final ApplicationEventPublisher events;
    private final SemanticChangeFactDAO factDAO;
    private final TransactionTemplate requiresNewTx;
    private final Map<String, List<ChangeFact>> factsByKey = new ConcurrentHashMap<>();

    public SemanticRevisionRegistry(ApplicationEventPublisher events) {
        this(events, null, null);
    }

    @Autowired
    public SemanticRevisionRegistry(
            ApplicationEventPublisher events,
            @Autowired(required = false) SemanticChangeFactDAO factDAO,
            @Autowired(required = false) PlatformTransactionManager txManager) {
        this.events = events;
        this.factDAO = factDAO;
        if (txManager != null) {
            this.requiresNewTx = new TransactionTemplate(txManager);
            this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        } else {
            this.requiresNewTx = null;
        }
    }

    public static String key(ObjectType type, String objectId) {
        return type.name() + ":" + objectId;
    }

    /** Records a change fact in the active transaction (when DB-backed) only if before and after differ. */
    public ChangeFact record(ObjectType type, String objectId, String datasourceId, String subjectId,
                             String beforeRef, String afterRef, IndexSyncStatus initialStatus) {
        if (type == null || objectId == null || objectId.isBlank() || Objects.equals(beforeRef, afterRef)) {
            return null;
        }
        Instant now = Instant.now();
        if (factDAO != null) {
            SemanticChangeFactPO po = new SemanticChangeFactPO();
            po.setObjectType(type);
            po.setObjectId(objectId);
            po.setDatasourceId(datasourceId);
            po.setSubjectId(subjectId);
            po.setBeforeRef(truncate(beforeRef, 128));
            po.setAfterRef(truncate(afterRef, 128));
            po.setChangedAt(now);
            po.setIndexSyncStatus(initialStatus);
            factDAO.save(po);
            return toFact(po);
        }
        ChangeFact fact = new ChangeFact(type, objectId, datasourceId, subjectId,
                beforeRef, afterRef, now, initialStatus, null);
        factsByKey.compute(key(type, objectId), (k, existing) -> {
            List<ChangeFact> next = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
            next.add(fact);
            if (next.size() > MAX_FACTS_PER_OBJECT) {
                next = new ArrayList<>(next.subList(next.size() - MAX_FACTS_PER_OBJECT, next.size()));
            }
            return List.copyOf(next);
        });
        return fact;
    }

    /** Updates the sync status of a recorded live-metadata change fact in an isolated post-commit transaction. */
    public void markIndexSync(ObjectType type, String objectId, String afterRef,
                              IndexSyncStatus status, String error) {
        if (type == null || objectId == null) {
            return;
        }
        String truncatedError = truncate(error, ERROR_LIMIT);
        if (factDAO != null) {
            Runnable update = () -> factDAO
                    .findTopByObjectTypeAndObjectIdAndAfterRefOrderByChangedAtDesc(type, objectId, truncate(afterRef, 128))
                    .ifPresent(po -> {
                        po.setIndexSyncStatus(status);
                        po.setIndexSyncError(truncatedError);
                        factDAO.save(po);
                    });
            runInNewTx(update);
            return;
        }
        factsByKey.computeIfPresent(key(type, objectId), (k, existing) -> {
            List<ChangeFact> next = new ArrayList<>(existing.size());
            boolean updated = false;
            for (int i = existing.size() - 1; i >= 0; i--) {
                ChangeFact item = existing.get(i);
                if (!updated && Objects.equals(item.afterRef(), afterRef)) {
                    next.add(0, item.withSyncStatus(status, truncatedError));
                    updated = true;
                } else {
                    next.add(0, item);
                }
            }
            return List.copyOf(next);
        });
    }

    /** Marks all FAILED/PENDING live facts in the rebuilt scope as SYNCED and publishes cache eviction. */
    public void markRebuilt(String datasourceId) {
        if (factDAO != null) {
            runInNewTx(() -> factDAO.markRebuilt(datasourceId, LIVE_TYPES, REBUILDABLE_STATUSES, IndexSyncStatus.SYNCED));
        } else {
            factsByKey.replaceAll((k, list) -> {
                boolean changed = false;
                List<ChangeFact> next = new ArrayList<>(list.size());
                for (ChangeFact item : list) {
                    boolean matchesScope = datasourceId == null || datasourceId.equals(item.datasourceId());
                    if (item.isLiveMetadata() && matchesScope
                            && REBUILDABLE_STATUSES.contains(item.indexSyncStatus())) {
                        next.add(item.withSyncStatus(IndexSyncStatus.SYNCED, null));
                        changed = true;
                    } else {
                        next.add(item);
                    }
                }
                return changed ? List.copyOf(next) : list;
            });
        }
        publishDatasourceRefreshed(datasourceId);
    }

    /** Marks all rebuildable live facts in every scope as SYNCED and publishes a full cache eviction. */
    public void markAllRebuilt() {
        markRebuilt(null);
    }

    /** Marks rebuildable facts of one exact metadata object as SYNCED and evicts the cache for its datasource. */
    public void markObjectRebuilt(ObjectType type, String objectId, String datasourceId) {
        if (type == null || objectId == null || objectId.isBlank()) {
            return;
        }
        if (factDAO != null) {
            runInNewTx(() -> factDAO.markObjectRebuilt(type, objectId, REBUILDABLE_STATUSES, IndexSyncStatus.SYNCED));
        } else {
            factsByKey.computeIfPresent(key(type, objectId), (k, list) -> {
                boolean changed = false;
                List<ChangeFact> next = new ArrayList<>(list.size());
                for (ChangeFact item : list) {
                    if (REBUILDABLE_STATUSES.contains(item.indexSyncStatus())) {
                        next.add(item.withSyncStatus(IndexSyncStatus.SYNCED, null));
                        changed = true;
                    } else {
                        next.add(item);
                    }
                }
                return changed ? List.copyOf(next) : list;
            });
        }
        publishDatasourceRefreshed(datasourceId);
    }

    /** Marks rebuildable facts of one exact metadata object as FAILED without evicting caches. */
    public void markObjectSyncFailed(ObjectType type, String objectId, String error) {
        if (type == null || objectId == null || objectId.isBlank()) {
            return;
        }
        String truncatedError = truncate(error, ERROR_LIMIT);
        log.warn("Semantic index rebuild failed for {}:{} ({})", type, objectId, truncatedError);
        IndexSyncWarningContext.record(IndexSyncWarningContext.INDEX_SYNC_FAILED);
        if (factDAO != null) {
            runInNewTx(() -> factDAO.markObjectFailed(
                    type, objectId, REBUILDABLE_STATUSES, IndexSyncStatus.FAILED, truncatedError));
            return;
        }
        factsByKey.computeIfPresent(key(type, objectId), (k, list) -> {
            boolean changed = false;
            List<ChangeFact> next = new ArrayList<>(list.size());
            for (ChangeFact item : list) {
                if (REBUILDABLE_STATUSES.contains(item.indexSyncStatus())) {
                    next.add(item.withSyncStatus(IndexSyncStatus.FAILED, truncatedError));
                    changed = true;
                } else {
                    next.add(item);
                }
            }
            return changed ? List.copyOf(next) : list;
        });
    }

    /** Marks rebuildable facts of the objects actually written by a full rebuild and publishes a full eviction. */
    public void markIndexedRebuilt(Map<ObjectType, ? extends Collection<String>> indexedIdsByType) {
        Map<ObjectType, List<String>> indexed = new EnumMap<>(ObjectType.class);
        if (indexedIdsByType != null) {
            indexedIdsByType.forEach((type, ids) -> {
                if (type == null || ids == null) {
                    return;
                }
                List<String> distinct = ids.stream().filter(Objects::nonNull).distinct().toList();
                if (!distinct.isEmpty()) {
                    indexed.put(type, distinct);
                }
            });
        }
        if (!indexed.isEmpty()) {
            if (factDAO != null) {
                runInNewTx(() -> indexed.forEach((type, ids) -> {
                    for (int from = 0; from < ids.size(); from += MARK_BATCH_SIZE) {
                        List<String> chunk = ids.subList(from, Math.min(from + MARK_BATCH_SIZE, ids.size()));
                        factDAO.markObjectsRebuilt(type, chunk, REBUILDABLE_STATUSES, IndexSyncStatus.SYNCED);
                    }
                }));
            } else {
                factsByKey.replaceAll((k, list) -> {
                    boolean changed = false;
                    List<ChangeFact> next = new ArrayList<>(list.size());
                    for (ChangeFact item : list) {
                        List<String> ids = indexed.get(item.objectType());
                        if (ids != null && ids.contains(item.objectId())
                                && REBUILDABLE_STATUSES.contains(item.indexSyncStatus())) {
                            next.add(item.withSyncStatus(IndexSyncStatus.SYNCED, null));
                            changed = true;
                        } else {
                            next.add(item);
                        }
                    }
                    return changed ? List.copyOf(next) : list;
                });
            }
        }
        publishDatasourceRefreshed(null);
    }

    /**
     * Runs an after-commit index update; publishes {@link MetadataIndexRefreshedEvent} only if the index update
     * succeeds. On failure, marks the fact FAILED and does NOT evict L1 cache or pretend the index succeeded.
     */
    public boolean runIndexAndEvict(ObjectType type, String objectId, String afterRef,
                                    MetadataIndexRefreshedEvent evictionEvent, Runnable indexUpdate) {
        try {
            indexUpdate.run();
            if (type != null && objectId != null) {
                markIndexSync(type, objectId, afterRef, IndexSyncStatus.SYNCED, null);
            }
            if (events != null && evictionEvent != null) {
                events.publishEvent(evictionEvent);
            }
            return true;
        } catch (RuntimeException e) {
            log.warn("Post-commit semantic index update failed for {}:{} ({}): {}",
                    type, objectId, e.getClass().getSimpleName(), e.getMessage());
            String truncatedError = truncate(e.getMessage(), ERROR_LIMIT);
            if (type != null && objectId != null) {
                markIndexSync(type, objectId, afterRef, IndexSyncStatus.FAILED, truncatedError);
            }
            IndexSyncWarningContext.record(IndexSyncWarningContext.INDEX_SYNC_FAILED);
            return false;
        }
    }

    public List<ChangeFact> factsFor(ObjectType type, String objectId) {
        if (type == null || objectId == null) {
            return List.of();
        }
        if (factDAO != null) {
            return factDAO.findByObjectTypeAndObjectIdOrderByChangedAtAsc(type, objectId).stream()
                    .map(SemanticRevisionRegistry::toFact)
                    .toList();
        }
        return factsByKey.getOrDefault(key(type, objectId), List.of());
    }

    public ChangeFact latestAfter(ObjectType type, String objectId, Instant createdAfter) {
        if (type == null || objectId == null) {
            return null;
        }
        if (factDAO != null) {
            List<SemanticChangeFactPO> recent = factDAO.findRecentAfter(type, objectId, createdAfter);
            return recent.isEmpty() ? null : toFact(recent.getFirst());
        }
        List<ChangeFact> list = factsFor(type, objectId);
        for (int i = list.size() - 1; i >= 0; i--) {
            ChangeFact fact = list.get(i);
            if (createdAfter == null || !fact.changedAt().isBefore(createdAfter)) {
                return fact;
            }
        }
        return null;
    }

    public ChangeFact findMatchingAfter(ObjectType type, String objectId, String afterRef, Instant createdAfter) {
        if (type == null || objectId == null || afterRef == null) {
            return null;
        }
        String ref = truncate(afterRef, 128);
        if (factDAO != null) {
            return factDAO.findTopByObjectTypeAndObjectIdAndAfterRefOrderByChangedAtDesc(type, objectId, ref)
                    .filter(po -> createdAfter == null || !po.getChangedAt().isBefore(createdAfter))
                    .map(SemanticRevisionRegistry::toFact)
                    .orElse(null);
        }
        List<ChangeFact> list = factsFor(type, objectId);
        for (int i = list.size() - 1; i >= 0; i--) {
            ChangeFact fact = list.get(i);
            if (Objects.equals(fact.afterRef(), ref)
                    && (createdAfter == null || !fact.changedAt().isBefore(createdAfter))) {
                return fact;
            }
        }
        return null;
    }

    public void clear() {
        factsByKey.clear();
        if (factDAO != null) {
            runInNewTx(factDAO::deleteAll);
        }
    }

    private void runInNewTx(Runnable action) {
        if (requiresNewTx != null) {
            requiresNewTx.executeWithoutResult(status -> action.run());
        } else {
            action.run();
        }
    }

    private void publishDatasourceRefreshed(String datasourceId) {
        if (events == null) {
            return;
        }
        events.publishEvent(datasourceId == null
                ? MetadataIndexRefreshedEvent.fullRebuild()
                : MetadataIndexRefreshedEvent.forDatasource(datasourceId));
    }

    private static ChangeFact toFact(SemanticChangeFactPO po) {
        return new ChangeFact(
                po.getObjectType(),
                po.getObjectId(),
                po.getDatasourceId(),
                po.getSubjectId(),
                po.getBeforeRef(),
                po.getAfterRef(),
                po.getChangedAt(),
                po.getIndexSyncStatus(),
                po.getIndexSyncError());
    }

    private static String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() > max ? value.substring(0, max) : value;
    }
}
