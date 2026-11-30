package com.dati.semantic;

import com.dati.semantic.search.elasticsearch.ElasticsearchEngineImportFilter;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class ElasticsearchEngineImportFilterTest {
    private static final String[] CANDIDATES = {
            "org.springframework.boot.elasticsearch.autoconfigure.ElasticsearchClientAutoConfiguration",
            "org.springframework.boot.data.elasticsearch.autoconfigure.DataElasticsearchAutoConfiguration",
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration"
    };

    @ParameterizedTest
    @ValueSource(strings = {"elasticsearch", "Elasticsearch", "ELASTICSEARCH"})
    void enablesElasticsearchAutoConfigurationRegardlessOfCase(String configuredEngine) {
        var filter = new ElasticsearchEngineImportFilter();
        filter.setEnvironment(new MockEnvironment().withProperty("xiaoai.search.engine", configuredEngine));

        assertThat(filter.match(CANDIDATES, null)).containsExactly(true, true, true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"embedded", "EMBEDDED"})
    void disablesOnlyElasticsearchAutoConfigurationInEmbeddedMode(String configuredEngine) {
        var filter = new ElasticsearchEngineImportFilter();
        filter.setEnvironment(new MockEnvironment().withProperty("xiaoai.search.engine", configuredEngine));

        assertThat(filter.match(CANDIDATES, null)).containsExactly(false, false, true);
    }
}
