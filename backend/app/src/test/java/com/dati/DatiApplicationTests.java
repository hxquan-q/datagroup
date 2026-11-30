package com.dati;

import com.dati.semantic.search.SemanticSearchEngine;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import com.dati.semantic.search.EmbeddedSemanticSearchEngine;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class DatiApplicationTests {

    @Autowired private ApplicationContext context;

    @Test
    void contextLoads() {
        assertThat(context.getBean(SemanticSearchEngine.class)).isInstanceOf(EmbeddedSemanticSearchEngine.class);
        assertThat(context.getBeansOfType(ElasticsearchOperations.class)).isEmpty();
    }

}
