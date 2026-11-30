package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceSnapshot.DataScopeDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.McpResolvedTable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public final class SnapshotCacheScope {
    private SnapshotCacheScope() {}

    public static Set<String> subjects(SnapshotContent content) {
        return content.getDataScopes() == null ? Set.of() : content.getDataScopes().stream()
            .filter(scope -> scope.scopeType() == McpDataScopeType.SUBJECT)
            .map(scope -> scope.referenceId()).collect(Collectors.toUnmodifiableSet());
    }

    public static Set<String> datasources(SnapshotContent content) {
        Set<String> sources = new HashSet<>();
        for (var scope : content.getDataScopes() == null ? List.<DataScopeDraft>of()
            : content.getDataScopes()) {
            if (scope.scopeType() == McpDataScopeType.DATA_SOURCE) sources.add(scope.referenceId());
            scope.resolvedTables().stream().map(McpResolvedTable::dataSourceId).forEach(sources::add);
        }
        if (content.getMetrics() != null) content.getMetrics().forEach(metric -> sources.add(metric.dataSourceId()));
        sources.remove(null);
        return sources;
    }
}
