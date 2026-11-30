package com.dati.semantic.search.elasticsearch;

import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.repository.SemanticIndexInitializer;
import com.dati.semantic.repository.dao.SemanticSearchDAO;
import com.dati.semantic.repository.po.ElasticsearchDocument;
import com.dati.semantic.search.ConditionalOnSearchEngine;
import com.dati.semantic.search.SearchEngineMode;
import com.dati.semantic.search.EntityReference;
import com.dati.semantic.search.SemanticSearchDocument;
import com.dati.semantic.search.SemanticSearchEngine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Maintains the semantic search index.
 *
 * <p>The relational database is the source of truth; this index is derived data. Index
 * writes and deletes from business operations are best-effort. Elasticsearch failures are
 * logged so the business transaction can proceed. Explicit rebuild writes and search queries
 * propagate Elasticsearch failures to their caller.
 *
 * <p>Callers persist and flush business data before invoking the write methods, so database
 * constraint violations surface before the index is touched.
 */
@Slf4j
@Service
@ConditionalOnSearchEngine(SearchEngineMode.ELASTICSEARCH)
public class ElasticsearchSemanticSearchEngine implements SemanticSearchEngine {

    private final SemanticSearchDAO semanticSearchDAO;
    private final ElasticsearchOperations elasticsearchOperations;
    private final SemanticIndexInitializer initializer;

    public ElasticsearchSemanticSearchEngine(SemanticSearchDAO semanticSearchDAO,
            ElasticsearchOperations elasticsearchOperations, SemanticIndexInitializer initializer) {
        this.semanticSearchDAO = semanticSearchDAO;
        this.elasticsearchOperations = elasticsearchOperations;
        this.initializer = initializer;
    }

    @Override
    public void reset() {
        initializer.recreateIndex();
    }

    public void save(SemanticSearchDocument doc) {
        runIndexUpdate("save " + doc.getId(), () -> {
            LocalDateTime now = utcNow();
            doc.setUpdatedTime(now);
            if (doc.getCreatedTime() == null) {
                doc.setCreatedTime(existingCreatedTime(doc.getId()).orElse(now));
            }
            semanticSearchDAO.save(toIndexDocument(doc));
        });
    }

    public void saveBatch(List<SemanticSearchDocument> docs) {
        runIndexUpdate("save batch of " + docs.size(), () -> writeBatch(docs, true));
    }

    public void rebuildBatch(List<SemanticSearchDocument> docs) {
        writeBatch(docs, false);
    }

    private void writeBatch(List<SemanticSearchDocument> docs, boolean lookUpCreatedTimes) {
        LocalDateTime now = utcNow();
        Map<String, LocalDateTime> existingCreatedTimes = new HashMap<>();
        if (lookUpCreatedTimes) {
            List<String> idsToLookup = docs.stream()
                    .filter(doc -> doc.getCreatedTime() == null && doc.getId() != null)
                    .map(SemanticSearchDocument::getId)
                    .toList();
            if (!idsToLookup.isEmpty()) {
                semanticSearchDAO.findAllById(idsToLookup).forEach(existingDoc -> {
                    if (existingDoc.getCreatedTime() != null) {
                        existingCreatedTimes.put(existingDoc.getId(), existingDoc.getCreatedTime());
                    }
                });
            }
        }
        docs.forEach(doc -> {
            doc.setUpdatedTime(now);
            if (doc.getCreatedTime() == null) {
                doc.setCreatedTime(existingCreatedTimes.getOrDefault(doc.getId(), now));
            }
        });
        semanticSearchDAO.saveAll(docs.stream().map(ElasticsearchSemanticSearchEngine::toIndexDocument).toList());
    }

    private Optional<LocalDateTime> existingCreatedTime(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return semanticSearchDAO.findById(id)
                .map(ElasticsearchDocument::getCreatedTime)
                .filter(createdTime -> createdTime != null);
    }

    public void deleteByEntityTableIds(List<String> tableIds) {
        runIndexUpdate("delete by table ids " + tableIds, () -> semanticSearchDAO.deleteByEntity_TableIdIn(tableIds));
    }

    public void deleteByEntityTableId(String tableId) {
        deleteByEntityTableIds(List.of(tableId));
    }

    public void deleteByEntity_SubjectId(String subjectId) {
        runIndexUpdate("delete by subject " + subjectId, () -> semanticSearchDAO.deleteByEntity_SubjectId(subjectId));
    }

    public void deleteById(String id) {
        runIndexUpdate("delete " + id, () -> semanticSearchDAO.deleteById(id));
    }

    public void deleteByIds(List<String> ids) {
        if (!ids.isEmpty()) {
            runIndexUpdate("delete batch of " + ids.size(), () -> semanticSearchDAO.deleteAllById(ids));
        }
    }

    public void deleteByTableFieldAndType(String tableId, String field, SemanticEntityType type) {
        runIndexUpdate("delete field " + tableId + "." + field + " (" + type + ")",
                () -> semanticSearchDAO.deleteByEntity_TableIdAndEntity_FieldAndType(tableId, field, type));
    }

    public void deleteByTableIdAndType(String tableId, SemanticEntityType type) {
        runIndexUpdate("delete table " + tableId + " (" + type + ")",
                () -> semanticSearchDAO.deleteByEntity_TableIdAndType(tableId, type));
    }

    public List<SemanticSearchDocument> findByTableFieldAndType(String tableId, String field, SemanticEntityType type) {
        return semanticSearchDAO.findByEntity_TableIdAndEntity_FieldAndType(tableId, field, type)
                .stream().map(ElasticsearchSemanticSearchEngine::fromIndexDocument).toList();
    }

    /** 查询某表下指定类型的文档，不区分字段，限制返回数量。 */
    public List<SemanticSearchDocument> findByTableIdAndType(String tableId, SemanticEntityType type, int maxSize) {
        return semanticSearchDAO.findByEntity_TableIdAndType(tableId, type.name(),
                PageRequest.of(0, maxSize)).map(ElasticsearchSemanticSearchEngine::fromIndexDocument).getContent();
    }

    public Map<String, List<SemanticSearchDocument>> findByTableIdsAndType(
            List<String> tableIds, SemanticEntityType type, int maxSize) {
        if (tableIds.isEmpty()) {
            return Map.of();
        }
        var queries = tableIds.stream()
                .map(tableId -> NativeQuery.builder()
                        .withQuery(q -> q.bool(b -> b
                                .must(filter -> filter.nested(n -> n.path("entity").query(nested ->
                                        nested.term(t -> t.field("entity.tableId").value(tableId)))))
                                .must(filter -> filter.term(t -> t.field("type").value(type.name())))))
                        .withPageable(PageRequest.of(0, maxSize))
                        .build())
                .toList();
        var responses = elasticsearchOperations.multiSearch(queries, ElasticsearchDocument.class);
        Map<String, List<SemanticSearchDocument>> byTable = new HashMap<>();
        for (int i = 0; i < tableIds.size(); i++) {
            byTable.put(tableIds.get(i), responses.get(i).stream().map(SearchHit::getContent)
                    .map(ElasticsearchSemanticSearchEngine::fromIndexDocument).toList());
        }
        return byTable;
    }

    public Page<SemanticSearchDocument> findByTableFieldAndTypePaginated(
            String tableId, String field, SemanticEntityType type, String keyword, Pageable pageable) {
        if (keyword == null || keyword.isBlank()) {
            return semanticSearchDAO.findByTableFieldAndType(tableId, field, type.name(), pageable)
                    .map(ElasticsearchSemanticSearchEngine::fromIndexDocument);
        }
        return semanticSearchDAO.searchByTableFieldAndKeyword(
                tableId, field, keyword, type.name(), pageable).map(ElasticsearchSemanticSearchEngine::fromIndexDocument);
    }

    /**
     * Full-text search across all entity types, filtered by data source / subject scope.
     * @param maxResults max ES documents to return
     */
    public List<SemanticSearchDocument> searchMetadata(
            List<String> keywords,
            List<String> datasourceIds,
            List<String> subjectIds,
            List<String> tableIds,
            int maxResults) {

        if (keywords == null || keywords.isEmpty()) return List.of();

        String queryString = String.join(" ", keywords);
        if (datasourceIds.isEmpty() && subjectIds.isEmpty() && tableIds.isEmpty()) return List.of();

        return semanticSearchDAO.searchByKeyword(queryString, datasourceIds, subjectIds, tableIds,
                PageRequest.of(0, maxResults))
                .map(ElasticsearchSemanticSearchEngine::fromIndexDocument).getContent();
    }

    public List<List<SemanticSearchDocument>> searchRelationEndpoints(
            List<String> keywords, List<String> subjectIds, List<String> tableIds) {
        int tableLimit = Math.min(1000, Math.max(200, tableIds.size() * 20));
        String keyword = String.join(" ", keywords);
        var queries = subjectIds.isEmpty()
                ? List.of(scopedMetadataQuery(keyword, "entity.tableId", tableIds, tableLimit))
                : List.of(scopedMetadataQuery(keyword, "entity.subjectId", subjectIds, 100),
                        scopedMetadataQuery(keyword, "entity.tableId", tableIds, tableLimit));
        return elasticsearchOperations.multiSearch(queries, ElasticsearchDocument.class).stream()
                .map(hits -> hits.stream().map(SearchHit::getContent)
                        .map(ElasticsearchSemanticSearchEngine::fromIndexDocument).toList())
                .toList();
    }

    @Override
    public List<SemanticSearchDocument> search(String subjectId, String query, Set<SemanticEntityType> types, int topK) {
        if (subjectId == null || query == null || query.isBlank() || types.isEmpty() || topK <= 0) return List.of();
        var typeValues = types.stream().map(type -> FieldValue.of(type.name())).toList();
        var search = NativeQuery.builder().withQuery(q -> q.bool(b -> b
                .must(m -> m.multiMatch(match -> match.query(query).fields("keywords", "description")))
                .filter(nestedScope("entity.subjectId", List.of(subjectId)))
                .filter(filter -> filter.terms(t -> t.field("type").terms(values -> values.value(typeValues))))))
                .withPageable(PageRequest.of(0, topK)).build();
        return elasticsearchOperations.search(search, ElasticsearchDocument.class).stream()
                .map(SearchHit::getContent).map(ElasticsearchSemanticSearchEngine::fromIndexDocument).toList();
    }

    private static ElasticsearchDocument toIndexDocument(SemanticSearchDocument doc) {
        var reference = doc.getEntity();
        var indexedReference = reference == null ? null : new com.dati.semantic.repository.po.EntityReference(
                reference.getSubjectId(), reference.getDatasourceId(), reference.getTableId(), reference.getTableName(), reference.getField());
        return new ElasticsearchDocument(doc.getId(), doc.getKeywords(),
                doc.getDescription(), doc.getType(), indexedReference, doc.getCreatedTime(), doc.getUpdatedTime());
    }

    private static SemanticSearchDocument fromIndexDocument(ElasticsearchDocument doc) {
        var reference = doc.getEntity();
        var entity = reference == null ? null : new EntityReference(reference.getSubjectId(), reference.getDatasourceId(),
                reference.getTableId(), reference.getTableName(), reference.getField());
        return new SemanticSearchDocument(doc.getId(), doc.getKeywords(), doc.getDescription(), doc.getType(),
                entity, doc.getCreatedTime(), doc.getUpdatedTime());
    }

    private NativeQuery scopedMetadataQuery(String keyword, String field, List<String> ids, int limit) {
        return NativeQuery.builder()
                .withQuery(q -> q.bool(b -> b
                        .must(m -> m.multiMatch(match -> match.query(keyword).fields("keywords", "description")))
                        .mustNot(n -> n.term(t -> t.field("type").value(SemanticEntityType.METRIC.name())))
                        .filter(nestedScope(field, ids))))
                .withPageable(PageRequest.of(0, limit))
                .build();
    }

    private static Query nestedScope(String field, List<String> ids) {
        List<FieldValue> values = ids.stream().map(FieldValue::of).toList();
        return Query.of(q -> q.nested(n -> n.path("entity").query(nested ->
                nested.terms(t -> t.field(field).terms(terms -> terms.value(values))))));
    }

    /**
     * Runs an index update without letting an Elasticsearch failure escape into the caller's
     * business transaction. Other runtime errors still propagate so programming mistakes are
     * not hidden. The error is logged with enough context to identify the entity.
     */
    private void runIndexUpdate(String operation, Runnable action) {
        try {
            action.run();
        } catch (DataAccessException e) {
            log.error("Semantic index update failed: {}", operation, e);
        }
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
