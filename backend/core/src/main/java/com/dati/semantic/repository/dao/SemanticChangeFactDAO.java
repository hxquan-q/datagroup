package com.dati.semantic.repository.dao;

import com.dati.semantic.domain.service.SemanticRevisionRegistry.IndexSyncStatus;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.ObjectType;
import com.dati.semantic.repository.po.SemanticChangeFactPO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface SemanticChangeFactDAO extends JpaRepository<SemanticChangeFactPO, String> {

    List<SemanticChangeFactPO> findByObjectTypeAndObjectIdOrderByChangedAtAsc(ObjectType objectType, String objectId);

    Optional<SemanticChangeFactPO> findTopByObjectTypeAndObjectIdAndAfterRefOrderByChangedAtDesc(
            ObjectType objectType, String objectId, String afterRef);

    @Query("""
            select f from SemanticChangeFactPO f
            where f.objectType = :objectType
              and f.objectId = :objectId
              and (:after is null or f.changedAt >= :after)
            order by f.changedAt desc
            """)
    List<SemanticChangeFactPO> findRecentAfter(
            @Param("objectType") ObjectType objectType,
            @Param("objectId") String objectId,
            @Param("after") Instant after);

    @Modifying
    @Query("""
            update SemanticChangeFactPO f
            set f.indexSyncStatus = :synced, f.indexSyncError = null
            where f.objectType in :liveTypes
              and f.indexSyncStatus in :pendingOrFailed
              and (:datasourceId is null or f.datasourceId = :datasourceId)
            """)
    int markRebuilt(
            @Param("datasourceId") String datasourceId,
            @Param("liveTypes") Collection<ObjectType> liveTypes,
            @Param("pendingOrFailed") Collection<IndexSyncStatus> pendingOrFailed,
            @Param("synced") IndexSyncStatus synced);

    @Modifying
    @Query("""
            update SemanticChangeFactPO f
            set f.indexSyncStatus = :synced, f.indexSyncError = null
            where f.objectType = :objectType
              and f.objectId = :objectId
              and f.indexSyncStatus in :pendingOrFailed
            """)
    int markObjectRebuilt(
            @Param("objectType") ObjectType objectType,
            @Param("objectId") String objectId,
            @Param("pendingOrFailed") Collection<IndexSyncStatus> pendingOrFailed,
            @Param("synced") IndexSyncStatus synced);

    @Modifying
    @Query("""
            update SemanticChangeFactPO f
            set f.indexSyncStatus = :failed, f.indexSyncError = :error
            where f.objectType = :objectType
              and f.objectId = :objectId
              and f.indexSyncStatus in :pendingOrFailed
            """)
    int markObjectFailed(
            @Param("objectType") ObjectType objectType,
            @Param("objectId") String objectId,
            @Param("pendingOrFailed") Collection<IndexSyncStatus> pendingOrFailed,
            @Param("failed") IndexSyncStatus failed,
            @Param("error") String error);

    @Modifying
    @Query("""
            update SemanticChangeFactPO f
            set f.indexSyncStatus = :synced, f.indexSyncError = null
            where f.objectType = :objectType
              and f.objectId in :objectIds
              and f.indexSyncStatus in :pendingOrFailed
            """)
    int markObjectsRebuilt(
            @Param("objectType") ObjectType objectType,
            @Param("objectIds") Collection<String> objectIds,
            @Param("pendingOrFailed") Collection<IndexSyncStatus> pendingOrFailed,
            @Param("synced") IndexSyncStatus synced);
}
