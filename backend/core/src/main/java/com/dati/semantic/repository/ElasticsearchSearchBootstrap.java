package com.dati.semantic.repository;

import com.dati.semantic.domain.service.SemanticIndexRebuildService;
import com.dati.semantic.search.ConditionalOnSearchEngine;
import com.dati.semantic.search.SearchEngineMode;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnSearchEngine(SearchEngineMode.ELASTICSEARCH)
class ElasticsearchSearchBootstrap implements ApplicationRunner {
    private final SemanticIndexInitializer initializer;
    private final SemanticIndexRebuildService rebuild;

    ElasticsearchSearchBootstrap(SemanticIndexInitializer initializer, SemanticIndexRebuildService rebuild) {
        this.initializer = initializer;
        this.rebuild = rebuild;
    }

    @Override
    public void run(ApplicationArguments args) {
        switch (initializer.initializeForBackfill()) {
            case BACKFILL -> rebuild.backfillIndex();
            case REBUILD -> rebuild.rebuildIndex();
            case SKIP -> {}
        }
    }
}
