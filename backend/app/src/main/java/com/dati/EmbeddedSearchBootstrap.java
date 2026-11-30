package com.dati;

import com.dati.semantic.domain.service.SemanticIndexRebuildService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "xiaoai.search.engine", havingValue = "embedded", matchIfMissing = true)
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
