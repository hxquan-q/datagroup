package com.dati.datasource.repository.po;

import com.dati.base.pojo.BasePO;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldNameConstants;

import java.io.Serial;

@Setter
@Getter
@FieldNameConstants
@Entity
@Table(name = "metadata_sync_log")
public class MetadataSyncLogPO extends BasePO {
    @Serial private static final long serialVersionUID = 1L;

    @Column(length = 64, nullable = false)
    private String datasourceId;

    /** UNCHANGED, CHANGED, PARTIAL or FAILED. */
    @Column(length = 16, nullable = false)
    private String status;

    @Column(nullable = false)
    private Integer changeCount = 0;

    /** JSON array of change entries: tableName, changeType, detail. */
    @Lob
    @Column(columnDefinition = "TEXT")
    private String changesJson;

    @Column(length = 2048)
    private String errorMessage;

    @Column(nullable = false)
    private Long durationMs = 0L;
}
