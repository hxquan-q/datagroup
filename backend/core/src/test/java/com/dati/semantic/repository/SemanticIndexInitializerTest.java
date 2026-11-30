package com.dati.semantic.repository;

import com.dati.config.ElasticsearchAnalyzerConfig;
import com.dati.semantic.repository.po.SemanticSearchDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.document.Document;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SemanticIndexInitializerTest {

    @Mock
    private ObjectProvider<ElasticsearchOperations> operationsProvider;
    @Mock
    private ElasticsearchOperations operations;
    @Mock
    private IndexOperations indexOperations;

    private SemanticIndexInitializer initializer;
    private final Document mapping = Document.create();

    @BeforeEach
    void setUp() {
        when(operationsProvider.getObject()).thenReturn(operations);
        when(operations.indexOps(SemanticSearchDocument.class)).thenReturn(indexOperations);
        ElasticsearchAnalyzerConfig analyzers = new ElasticsearchAnalyzerConfig();
        analyzers.setIndexAnalyzer("ik_max_word");
        analyzers.setSearchAnalyzer("ik_smart");
        initializer = new SemanticIndexInitializer(operationsProvider, analyzers);
        when(indexOperations.getIndexCoordinates()).thenReturn(IndexCoordinates.of("semantic_search"));
        when(indexOperations.createMapping()).thenReturn(mapping);
        when(indexOperations.create(SemanticIndexSettings.build("ik_max_word", "ik_smart"), mapping)).thenReturn(true);
    }

    @Test
    void recreatesMissingIndexWithConfiguredAnalyzersAndMapping() {
        initializer.recreateIndex();

        verify(indexOperations).create(SemanticIndexSettings.build("ik_max_word", "ik_smart"), mapping);
    }

    @Test
    void replacesExistingIndexDuringRebuild() {
        when(indexOperations.exists()).thenReturn(true);
        when(indexOperations.delete()).thenReturn(true);

        initializer.recreateIndex();

        var order = inOrder(indexOperations);
        order.verify(indexOperations).delete();
        order.verify(indexOperations).create(SemanticIndexSettings.build("ik_max_word", "ik_smart"), mapping);
    }
}
