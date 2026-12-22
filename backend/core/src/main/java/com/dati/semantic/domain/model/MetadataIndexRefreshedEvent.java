package com.dati.semantic.domain.model;

/**
 * Raised after live metadata search index updates complete so MCP L1 metadata cache entries
 * are evicted only once the index already reflects the committed relational state.
 * A null scope (both datasourceId and subjectId null) indicates a full index rebuild.
 */
public record MetadataIndexRefreshedEvent(String datasourceId, String subjectId) {

    public static MetadataIndexRefreshedEvent forDatasource(String datasourceId) {
        return new MetadataIndexRefreshedEvent(datasourceId, null);
    }

    public static MetadataIndexRefreshedEvent forSubject(String subjectId) {
        return new MetadataIndexRefreshedEvent(null, subjectId);
    }

    public static MetadataIndexRefreshedEvent fullRebuild() {
        return new MetadataIndexRefreshedEvent(null, null);
    }
}
