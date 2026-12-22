package com.dati.base.pojo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class IdResponse {
    private String id;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("index_sync_warning")
    private String indexSyncWarning;

    public IdResponse(String id) {
        this.id = id;
    }

    public IdResponse(String id, String indexSyncWarning) {
        this.id = id;
        this.indexSyncWarning = indexSyncWarning;
    }
}
