package com.dati.semantic.repository;

import com.dati.config.ElasticsearchAnalyzerConfig;
import com.dati.semantic.domain.service.SemanticIndexRebuildService;
import com.dati.semantic.repository.po.ElasticsearchDocument;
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
import org.springframework.data.elasticsearch.core.query.Query;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.eq;

@ExtendWith(MockitoExtension.class)
class SemanticIndexInitializerTest {

    @Mock
    private ObjectProvider<ElasticsearchOperations> operationsProvider;
    @Mock
    private ElasticsearchOperations operations;
    @Mock
    private IndexOperations indexOperations;
    @Mock
    private SemanticIndexRebuildService rebuild;

    private SemanticIndexInitializer initializer;
    private final Document mapping = Document.create();

    @BeforeEach
    void setUp() {
        when(operations.indexOps(ElasticsearchDocument.class)).thenReturn(indexOperations);
        ElasticsearchAnalyzerConfig analyzers = new ElasticsearchAnalyzerConfig();
        analyzers.setIndexAnalyzer("ik_max_word");
        analyzers.setSearchAnalyzer("ik_smart");
        initializer = new SemanticIndexInitializer(operationsProvider, analyzers);
    }

    private void stubCreation() {
        when(operationsProvider.getObject()).thenReturn(operations);
        when(indexOperations.getIndexCoordinates()).thenReturn(IndexCoordinates.of("semantic_search"));
        when(indexOperations.createMapping()).thenReturn(mapping);
        when(indexOperations.create(SemanticIndexSettings.build("ik_max_word", "ik_smart"), mapping)).thenReturn(true);
    }

    @Test
    void recreatesMissingIndexWithConfiguredAnalyzersAndMapping() {
        stubCreation();
        initializer.recreateIndex();

        verify(indexOperations).create(SemanticIndexSettings.build("ik_max_word", "ik_smart"), mapping);
    }

    @Test
    void replacesExistingIndexDuringRebuild() {
        stubCreation();
        when(indexOperations.exists()).thenReturn(true);
        when(indexOperations.delete()).thenReturn(true);

        initializer.recreateIndex();

        var order = inOrder(indexOperations);
        order.verify(indexOperations).delete();
        order.verify(indexOperations).create(SemanticIndexSettings.build("ik_max_word", "ik_smart"), mapping);
    }

    @Test
    void rebuildsMissingIndexAtStartup() {
        when(operationsProvider.getObject()).thenReturn(operations);

        new ElasticsearchSearchBootstrap(initializer, rebuild).run(null);

        verify(rebuild).rebuildIndex();
    }

    @Test
    void rebuildsExistingEmptyIndexAtStartup() {
        stubExistingIndex(0);

        new ElasticsearchSearchBootstrap(initializer, rebuild).run(null);

        verify(rebuild).rebuildIndex();
    }

    @Test
    void leavesPopulatedIndexIntactAtStartup() {
        stubExistingIndex(1);

        new ElasticsearchSearchBootstrap(initializer, rebuild).run(null);

        verifyNoInteractions(rebuild);
    }

    private void stubExistingIndex(long count) {
        when(operationsProvider.getObject()).thenReturn(operations);
        when(indexOperations.exists()).thenReturn(true);
        when(indexOperations.getIndexCoordinates()).thenReturn(IndexCoordinates.of("semantic_search"));
        when(operations.count(any(Query.class), eq(ElasticsearchDocument.class))).thenReturn(count);
    }
}
