package com.dati.datasource.server.controller;

import com.dati.base.pojo.PageReq;
import com.dati.base.pojo.PageResponse;
import com.dati.datasource.domain.service.MetadataSyncService;
import com.dati.datasource.server.pojo.MetadataSyncLogVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/data-sources/{datasourceId}")
public class MetadataSyncController {

    private final MetadataSyncService metadataSyncService;

    public MetadataSyncController(MetadataSyncService metadataSyncService) {
        this.metadataSyncService = metadataSyncService;
    }

    @GetMapping("/metadata-sync-logs")
    public PageResponse<MetadataSyncLogVO> getLogs(@PathVariable String datasourceId, @Valid PageReq pageReq) {
        return metadataSyncService.getLogs(datasourceId, pageReq);
    }

    @PostMapping("/metadata-sync")
    public MetadataSyncLogVO triggerSync(@PathVariable String datasourceId) {
        return MetadataSyncLogVO.from(metadataSyncService.syncDataSourceManually(datasourceId));
    }
}
