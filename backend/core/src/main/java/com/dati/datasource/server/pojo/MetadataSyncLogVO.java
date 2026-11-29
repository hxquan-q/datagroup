package com.dati.datasource.server.pojo;

import com.dati.common.JsonUtils;
import com.dati.datasource.repository.po.MetadataSyncLogPO;
import com.fasterxml.jackson.core.type.TypeReference;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record MetadataSyncLogVO(
    String id,
    String datasourceId,
    String status,
    Integer changeCount,
    List<Map<String, String>> changes,
    String errorMessage,
    Long durationMs,
    Instant createdAt
) {
    public static MetadataSyncLogVO from(MetadataSyncLogPO po) {
        List<Map<String, String>> changes = po.getChangesJson() == null || po.getChangesJson().isBlank()
            ? List.of()
            : JsonUtils.fromJson(po.getChangesJson(), new TypeReference<>() {});
        return new MetadataSyncLogVO(po.getId(), po.getDatasourceId(), po.getStatus(), po.getChangeCount(),
            changes, po.getErrorMessage(), po.getDurationMs(), po.getCreatedAt());
    }
}
