package com.dati.datasource.domain.service;

public record DatasourceRefreshedEvent(String datasourceId, boolean evictMetadataTier) {
    public DatasourceRefreshedEvent(String datasourceId) {
        this(datasourceId, true);
    }

    public static DatasourceRefreshedEvent nonMetadataOnly(String datasourceId) {
        return new DatasourceRefreshedEvent(datasourceId, false);
    }
}
