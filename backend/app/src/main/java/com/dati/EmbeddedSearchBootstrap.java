package com.dati;

import com.dati.semantic.domain.service.SemanticIndexRebuildService;
import com.dati.semantic.search.ConditionalOnSearchEngine;
import com.dati.semantic.search.SearchEngineMode;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnSearchEngine(SearchEngineMode.EMBEDDED)
class EmbeddedSearchBootstrap implements ApplicationRunner {
    private final SemanticIndexRebuildService rebuild;

    EmbeddedSearchBootstrap(SemanticIndexRebuildService rebuild) {
        this.rebuild = rebuild;
    }

    @Override
    public void run(ApplicationArguments args) {
        rebuild.rebuildIndex();
    }
}
