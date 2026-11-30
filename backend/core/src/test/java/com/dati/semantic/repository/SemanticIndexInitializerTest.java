package com.dati.semantic.repository;

import com.dati.config.ElasticsearchAnalyzerConfig;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.semantic.domain.service.SemanticIndexRebuildService;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.ElasticsearchDocument;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.search.SemanticSearchEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.document.Document;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.data.elasticsearch.core.query.Query;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
        stubCreation();

        new ElasticsearchSearchBootstrap(initializer, rebuild).run(null);

        var order = inOrder(indexOperations, rebuild);
        order.verify(indexOperations).create(SemanticIndexSettings.build("ik_max_word", "ik_smart"), mapping);
        order.verify(rebuild).backfillIndex();
        verify(indexOperations, never()).delete();
        verify(rebuild, never()).rebuildIndex();
    }

    @Test
    void rebuildsExistingEmptyIndexAtStartup() {
        stubExistingIndex(0);
        when(indexOperations.getMapping()).thenReturn(mappingWithEntityType("nested"));
        var subjects = mock(SubjectDAO.class);
        var tables = mock(TableInfoDAO.class);
        var fields = mock(ColumnInfoDAO.class);
        var terms = mock(TermDAO.class);
        var metrics = mock(MetricDAO.class);
        var values = mock(ColumnValueDAO.class);
        var engine = mock(SemanticSearchEngine.class);
        var subject = new SubjectPO();
        subject.setId("fixture");
        subject.setName("Assembly");
        when(subjects.findAll(any(Pageable.class))).thenReturn(new PageImpl<>(List.of(subject)));
        when(tables.findAll(any(Pageable.class))).thenReturn(Page.empty());
        when(fields.findAll(any(Pageable.class))).thenReturn(Page.empty());
        when(terms.findAll(any(Pageable.class))).thenReturn(Page.empty());
        when(metrics.findAll(any(Pageable.class))).thenReturn(Page.empty());
        when(values.findAll(any(Pageable.class))).thenReturn(Page.empty());
        var service = new SemanticIndexRebuildService(subjects, tables, fields, terms, metrics, values, engine, null);

        new ElasticsearchSearchBootstrap(initializer, service).run(null);

        verify(engine).rebuildBatch(argThat(docs -> docs.size() == 1 && docs.getFirst().getId().equals("subject:fixture")));
        verify(engine, never()).reset();
        verify(indexOperations, never()).delete();
    }

    @Test
    void resetsExistingEmptyIndexWithIncompatibleMappingAtStartup() {
        stubExistingIndex(0);
        when(indexOperations.getMapping()).thenReturn(mappingWithEntityType("object"));

        new ElasticsearchSearchBootstrap(initializer, rebuild).run(null);

        verify(rebuild).rebuildIndex();
        verify(rebuild, never()).backfillIndex();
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

    private static Map<String, Object> mappingWithEntityType(String type) {
        return Map.of("properties", Map.of("description", Map.of("type", "text"), "entity", Map.of("type", type)));
    }
}
