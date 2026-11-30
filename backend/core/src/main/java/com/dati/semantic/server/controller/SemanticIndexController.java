package com.dati.semantic.server.controller;

import com.dati.semantic.domain.service.SemanticIndexRebuildService;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SemanticIndexController {

    private final SemanticIndexRebuildService rebuildService;

    public SemanticIndexController(SemanticIndexRebuildService rebuildService) {
        this.rebuildService = rebuildService;
    }

    @Operation(summary = "Rebuild the semantic search index from relational metadata (admin only)")
    @PostMapping("/v1/semantic-index/rebuild")
    public SemanticIndexRebuildService.RebuildResult rebuild() {
        return rebuildService.rebuild();
    }
}
