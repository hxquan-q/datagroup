package com.dati.semantic.domain.service;

import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.repository.dao.SemanticSearchDAO;
import com.dati.semantic.search.EntityReference;
import com.dati.semantic.search.SemanticSearchDocument;
import com.dati.semantic.search.elasticsearch.ElasticsearchSemanticSearchEngine;
import com.dati.semantic.repository.po.ElasticsearchDocument;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.data.elasticsearch.core.query.Query;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SemanticIndexService unit tests")
class SemanticIndexServiceTest {

    @Mock
    private SemanticSearchDAO semanticSearchDAO;

    @Mock
    private ElasticsearchOperations elasticsearchOperations;

    @InjectMocks
    private ElasticsearchSemanticSearchEngine semanticIndexService;

    @Captor
    ArgumentCaptor<List<ElasticsearchDocument>> captor;

    @Captor
    ArgumentCaptor<List<? extends Query>> queries;

    @Test
    @DisplayName("Batches independent subject and endpoint limits in one Elasticsearch request")
    void batchesScopedMetadataQueries(@Mock SearchHits<ElasticsearchDocument> subjectHits,
                                       @Mock SearchHits<ElasticsearchDocument> endpointHits) {
        when(elasticsearchOperations.multiSearch(anyList(), eq(ElasticsearchDocument.class)))
                .thenReturn(List.of(subjectHits, endpointHits));

        assertThat(semanticIndexService.searchRelationEndpoints(List.of("Buyer"),
                List.of("subject-1"), List.of("table-1")))
                .containsExactly(List.of(), List.of());
        verify(elasticsearchOperations).multiSearch(queries.capture(), eq(ElasticsearchDocument.class));
        assertThat(queries.getValue()).extracting(query -> query.getPageable().getPageSize())
                .containsExactly(100, 200);
    }

    @Test
    @DisplayName("Save document - timestamps are written in UTC")
    void save_shouldUseUtcTimestamps() {
        TimeZone original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        try {
            SemanticSearchDocument doc = SemanticSearchDocument.builder()
                    .id("field:utc-test")
                    .type(SemanticEntityType.FIELD)
                    .keywords(List.of("utc"))
                    .build();

            semanticIndexService.save(doc);

            LocalDateTime utcNow = LocalDateTime.now(ZoneOffset.UTC);
            assertThat(doc.getCreatedTime()).isBetween(utcNow.minusSeconds(5), utcNow.plusSeconds(5));
            assertThat(doc.getUpdatedTime()).isEqualTo(doc.getCreatedTime());
        } finally {
            TimeZone.setDefault(original);
        }
    }

    @Test
    @DisplayName("Save document - index failure is logged and does not escape")
    void save_shouldNotFailWhenIndexIsUnavailable() {
        doThrow(new DataAccessResourceFailureException("ES down"))
                .when(semanticSearchDAO).save(any());
        SemanticSearchDocument doc = SemanticSearchDocument.builder()
                .id("field:down")
                .type(SemanticEntityType.FIELD)
                .build();

        assertThatCode(() -> semanticIndexService.save(doc)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Delete by subject - index failure is logged and does not escape")
    void deleteByEntity_SubjectId_shouldNotFailWhenIndexIsUnavailable() {
        doThrow(new DataAccessResourceFailureException("conflict"))
                .when(semanticSearchDAO).deleteByEntity_SubjectId("subject-001");

        assertThatCode(() -> semanticIndexService.deleteByEntity_SubjectId("subject-001"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Save document - programming errors still propagate")
    void save_shouldPropagateNonIndexFailures() {
        doThrow(new IllegalStateException("programming bug")).when(semanticSearchDAO).save(any());
        SemanticSearchDocument doc = SemanticSearchDocument.builder()
                .id("field:bug")
                .type(SemanticEntityType.FIELD)
                .build();

        assertThatThrownBy(() -> semanticIndexService.save(doc))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("programming bug");
    }

    @Test
    @DisplayName("Save document - sets createdTime and updatedTime on first save")
    void save_shouldSetCreatedTimeAndUpdatedTimeWhenFirstSave() {
        // given
        SemanticSearchDocument doc = SemanticSearchDocument.builder()
                .id("field:test-id")
                .type(SemanticEntityType.FIELD)
                .keywords(List.of("test_column"))
                .description("Test description")
                .entity(EntityReference.builder()
                        .tableId("table-001")
                        .tableName("test_table")
                        .field("test_column")
                        .build())
                .build();

        // when
        semanticIndexService.save(doc);

        // then
        ArgumentCaptor<ElasticsearchDocument> captor = ArgumentCaptor.forClass(ElasticsearchDocument.class);
        verify(semanticSearchDAO).save(captor.capture());

        ElasticsearchDocument savedDoc = captor.getValue();
        assertThat(savedDoc.getCreatedTime()).isNotNull();
        assertThat(savedDoc.getUpdatedTime()).isNotNull();
        assertThat(savedDoc.getCreatedTime()).isEqualTo(savedDoc.getUpdatedTime());
    }

    @Test
    @DisplayName("Save document - keeps createdTime, only updates updatedTime on update")
    void save_shouldKeepCreatedTimeWhenUpdating() {
        // given
        LocalDateTime originalCreatedTime = LocalDateTime.now().minusDays(1);
        SemanticSearchDocument doc = SemanticSearchDocument.builder()
                .id("field:test-id")
                .type(SemanticEntityType.FIELD)
                .keywords(List.of("test_column"))
                .description("Updated description")
                .createdTime(originalCreatedTime)
                .entity(EntityReference.builder()
                        .tableId("table-001")
                        .tableName("test_table")
                        .field("test_column")
                        .build())
                .build();

        // when
        semanticIndexService.save(doc);

        // then
        ArgumentCaptor<ElasticsearchDocument> captor = ArgumentCaptor.forClass(ElasticsearchDocument.class);
        verify(semanticSearchDAO).save(captor.capture());

        ElasticsearchDocument savedDoc = captor.getValue();
        assertThat(savedDoc.getCreatedTime()).isEqualTo(originalCreatedTime);
        assertThat(savedDoc.getUpdatedTime()).isNotNull();
        assertThat(savedDoc.getUpdatedTime()).isAfter(originalCreatedTime);
    }

    @Test
    @DisplayName("Save document - preserves createdTime from the existing index document")
    void save_shouldPreserveExistingCreatedTimeWhenDocHasNone() {
        LocalDateTime originalCreatedTime = LocalDateTime.now().minusDays(2);
        ElasticsearchDocument existing = ElasticsearchDocument.builder()
                .id("field:test-id")
                .createdTime(originalCreatedTime)
                .build();
        when(semanticSearchDAO.findById("field:test-id")).thenReturn(Optional.of(existing));

        SemanticSearchDocument doc = SemanticSearchDocument.builder()
                .id("field:test-id")
                .type(SemanticEntityType.FIELD)
                .keywords(List.of("test_column"))
                .description("Updated description")
                .build();

        semanticIndexService.save(doc);

        ArgumentCaptor<ElasticsearchDocument> captor = ArgumentCaptor.forClass(ElasticsearchDocument.class);
        verify(semanticSearchDAO).save(captor.capture());
        assertThat(captor.getValue().getCreatedTime()).isEqualTo(originalCreatedTime);
        assertThat(captor.getValue().getUpdatedTime()).isAfter(originalCreatedTime);
    }

    @Test
    @DisplayName("Batch save documents - preserves createdTime from existing index documents")
    void saveBatch_shouldPreserveExistingCreatedTimes() {
        LocalDateTime originalCreatedTime = LocalDateTime.now().minusDays(3);
        ElasticsearchDocument existing = ElasticsearchDocument.builder()
                .id("field:test-id-1")
                .createdTime(originalCreatedTime)
                .build();
        when(semanticSearchDAO.findAllById(List.of("field:test-id-1", "field:test-id-2")))
                .thenReturn(List.of(existing));

        SemanticSearchDocument doc1 = SemanticSearchDocument.builder()
                .id("field:test-id-1")
                .type(SemanticEntityType.FIELD)
                .build();
        SemanticSearchDocument doc2 = SemanticSearchDocument.builder()
                .id("field:test-id-2")
                .type(SemanticEntityType.FIELD)
                .build();

        semanticIndexService.saveBatch(List.of(doc1, doc2));

        verify(semanticSearchDAO).saveAll(captor.capture());
        List<ElasticsearchDocument> savedDocs = captor.getValue();
        assertThat(savedDocs.get(0).getCreatedTime()).isEqualTo(originalCreatedTime);
        assertThat(savedDocs.get(1).getCreatedTime()).isNotNull();
        assertThat(savedDocs.get(1).getCreatedTime()).isNotEqualTo(originalCreatedTime);
    }

    @Test
    @DisplayName("Batch save documents - sets timestamps on all documents")
    void saveBatch_shouldSetTimeForAllDocuments() {
        // given
        LocalDateTime yesterday = LocalDateTime.now().minusDays(1);
        
        SemanticSearchDocument doc1 = SemanticSearchDocument.builder()
                .id("field:test-id-1")
                .type(SemanticEntityType.FIELD)
                .keywords(List.of("col1"))
                .description("Description 1")
                .build();

        SemanticSearchDocument doc2 = SemanticSearchDocument.builder()
                .id("field:test-id-2")
                .type(SemanticEntityType.FIELD)
                .keywords(List.of("col2"))
                .description("Description 2")
                .createdTime(yesterday)
                .build();

        // when
        semanticIndexService.saveBatch(List.of(doc1, doc2));

        // then
        verify(semanticSearchDAO).saveAll(anyList());

        verify(semanticSearchDAO).saveAll(captor.capture());

        List<ElasticsearchDocument> savedDocs = captor.getValue();
        assertThat(savedDocs).hasSize(2);
        assertThat(savedDocs.getFirst().getCreatedTime()).isNotNull();
        assertThat(savedDocs.get(0).getUpdatedTime()).isNotNull();
        assertThat(savedDocs.get(0).getCreatedTime()).isEqualTo(savedDocs.get(0).getUpdatedTime());
        assertThat(savedDocs.get(1).getUpdatedTime()).isNotNull();
        assertThat(savedDocs.get(1).getCreatedTime()).isEqualTo(yesterday);
    }

    @Test
    void rebuildBatchPropagatesWriteFailureAndDoesNotReadExistingDocuments() {
        SemanticSearchDocument source = SemanticSearchDocument.builder().id("field:rebuild").build();
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("ES down");
        doThrow(failure).when(semanticSearchDAO).saveAll(anyList());

        assertThatThrownBy(() -> semanticIndexService.rebuildBatch(List.of(source))).isSameAs(failure);

        verify(semanticSearchDAO).saveAll(captor.capture());
        assertThat(captor.getValue()).extracting(ElasticsearchDocument::getId).containsExactly(source.getId());
        verifyNoMoreInteractions(semanticSearchDAO);
    }

    @Test
    @DisplayName("Delete documents by tableId - calls DAO batch delete method")
    void deleteByEntityTableId_shouldCallDaoDeleteMethod() {
        // given
        String tableId = "table-001";

        // when
        semanticIndexService.deleteByEntityTableId(tableId);

        // then
        verify(semanticSearchDAO).deleteByEntity_TableIdIn(List.of(tableId));
    }

    @Test
    @DisplayName("Batch delete documents by tableIds - calls DAO batch delete method")
    void deleteByEntityTableIds_shouldCallDaoBatchDeleteMethod() {
        // given
        List<String> tableIds = List.of("table-001", "table-002");

        // when
        semanticIndexService.deleteByEntityTableIds(tableIds);

        // then
        verify(semanticSearchDAO).deleteByEntity_TableIdIn(tableIds);
    }

    @Test
    @DisplayName("Delete documents by subjectId - calls DAO delete method")
    void deleteByEntity_SubjectId_shouldCallDaoDeleteMethod() {
        // given
        String subjectId = "subject-001";

        // when
        semanticIndexService.deleteByEntity_SubjectId(subjectId);

        // then
        verify(semanticSearchDAO).deleteByEntity_SubjectId(subjectId);
    }

    @Test
    @DisplayName("Delete documents by ID - calls DAO delete method")
    void deleteById_shouldCallDaoDeleteMethod() {
        // given
        String id = "term:123";

        // when
        semanticIndexService.deleteById(id);

        // then
        verify(semanticSearchDAO).deleteById(id);
    }

    @Test
    @DisplayName("Deletes multiple value IDs with one repository call")
    void deleteByIdsBatchesValues() {
        var ids = List.of("first", "second");

        semanticIndexService.deleteByIds(ids);

        verify(semanticSearchDAO).deleteAllById(ids);
        org.mockito.Mockito.verifyNoMoreInteractions(semanticSearchDAO);
    }

    @Test
    @DisplayName("Paged query documents - null keyword calls no-keyword query")
    void findByTableFieldAndTypePaginated_withNullKeyword_shouldCallQueryWithoutKeyword() {
        // given
        String tableId = "table1";
        String field = "status";
        Pageable pageable = PageRequest.of(1, 10);
        ElasticsearchDocument doc = ElasticsearchDocument.builder()
                .id("doc1")
                .keywords(List.of("active"))
                .type(SemanticEntityType.FIELD_VALUE)
                .build();
        when(semanticSearchDAO.findByTableFieldAndType(tableId, field, "FIELD_VALUE", pageable))
                .thenReturn(new PageImpl<>(List.of(doc), pageable, 11));

        // when
        Page<SemanticSearchDocument> result = semanticIndexService.findByTableFieldAndTypePaginated(
                tableId, field, SemanticEntityType.FIELD_VALUE, null, pageable);

        // then
        verify(semanticSearchDAO).findByTableFieldAndType(tableId, field, "FIELD_VALUE", pageable);
        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getTotalElements()).isEqualTo(11);
        assertThat(result.getContent().getFirst().getKeywords()).containsExactly("active");
    }

    @Test
    @DisplayName("Paged query documents - empty string keyword calls no-keyword query")
    void findByTableFieldAndTypePaginated_withEmptyKeyword_shouldCallQueryWithoutKeyword() {
        // given
        String tableId = "table1";
        String field = "status";
        Pageable pageable = PageRequest.of(0, 10);
        ElasticsearchDocument doc = ElasticsearchDocument.builder()
                .id("doc1")
                .keywords(List.of("active"))
                .type(SemanticEntityType.FIELD_VALUE)
                .build();
        when(semanticSearchDAO.findByTableFieldAndType(tableId, field, "FIELD_VALUE", pageable))
                .thenReturn(new PageImpl<>(List.of(doc)));

        // when
        Page<SemanticSearchDocument> result = semanticIndexService.findByTableFieldAndTypePaginated(
                tableId, field, SemanticEntityType.FIELD_VALUE, "", pageable);

        // then
        verify(semanticSearchDAO).findByTableFieldAndType(tableId, field, "FIELD_VALUE", pageable);
        assertThat(result.getContent()).hasSize(1);
    }

    @Test
    @DisplayName("Paged query documents - non-empty keyword calls keyword query")
    void findByTableFieldAndTypePaginated_withKeyword_shouldCallQueryWithKeyword() {
        // given
        String tableId = "table1";
        String field = "status";
        String keyword = "active";
        Pageable pageable = PageRequest.of(0, 10);
        ElasticsearchDocument doc = ElasticsearchDocument.builder()
                .id("doc1")
                .keywords(List.of("active"))
                .type(SemanticEntityType.FIELD_VALUE)
                .build();
        when(semanticSearchDAO.searchByTableFieldAndKeyword(
                tableId, field, keyword, SemanticEntityType.FIELD_VALUE.name(), pageable))
                .thenReturn(new PageImpl<>(List.of(doc), pageable, 1));

        // when
        Page<SemanticSearchDocument> result = semanticIndexService.findByTableFieldAndTypePaginated(
                tableId, field, SemanticEntityType.FIELD_VALUE, keyword, pageable);

        // then
        verify(semanticSearchDAO).searchByTableFieldAndKeyword(tableId, field, keyword, SemanticEntityType.FIELD_VALUE.name(), pageable);
        assertThat(result.getContent()).hasSize(1);
    }

    @Test
    @DisplayName("Delete by table id and type - delegates to DAO")
    void deleteByTableIdAndType_shouldDelegateToDAO() {
        // when
        semanticIndexService.deleteByTableIdAndType("table-001", SemanticEntityType.FIELD);

        // then
        verify(semanticSearchDAO).deleteByEntity_TableIdAndType("table-001", SemanticEntityType.FIELD);
    }
}
