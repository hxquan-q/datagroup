package com.dati.semantic.repository.po;

import com.dati.semantic.domain.service.SemanticRevisionRegistry.IndexSyncStatus;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.ObjectType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

/**
 * Server-recorded semantic or metadata change fact persisted upon domain write so QA log closure can verify
 * before/after revisions and post-commit index sync outcomes even across application restarts.
 */
@Getter
@Setter
@Entity
@Table(
    name = "semantic_change_fact",
    indexes = {
        @Index(name = "idx_sem_fact_obj_time", columnList = "object_type, object_id, changed_at"),
        @Index(name = "idx_sem_fact_ds_sync", columnList = "datasource_id, index_sync_status")
    }
)
public class SemanticChangeFactPO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(length = 36)
    private String id;

    @Enumerated(EnumType.STRING)
    @Column(name = "object_type", nullable = false, length = 32)
    private ObjectType objectType;

    @Column(name = "object_id", nullable = false, length = 64)
    private String objectId;

    @Column(name = "datasource_id", length = 64)
    private String datasourceId;

    @Column(name = "subject_id", length = 64)
    private String subjectId;

    @Column(name = "before_ref", length = 128)
    private String beforeRef;

    @Column(name = "after_ref", nullable = false, length = 128)
    private String afterRef;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "index_sync_status", nullable = false, length = 24)
    private IndexSyncStatus indexSyncStatus;

    @Column(name = "index_sync_error", length = 512)
    private String indexSyncError;
}
