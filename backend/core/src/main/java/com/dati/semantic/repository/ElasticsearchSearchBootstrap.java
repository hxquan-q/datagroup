package com.dati.semantic.repository;

import com.dati.semantic.domain.service.SemanticIndexRebuildService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "xiaoai.search.engine", havingValue = "elasticsearch")
class ElasticsearchSearchBootstrap implements ApplicationRunner {
    private final SemanticIndexInitializer initializer;
    private final SemanticIndexRebuildService rebuild;

    ElasticsearchSearchBootstrap(SemanticIndexInitializer initializer, SemanticIndexRebuildService rebuild) {
        this.initializer = initializer;
        this.rebuild = rebuild;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (initializer.requiresRebuild()) {
            rebuild.rebuildIndex();
        }
    }
}
