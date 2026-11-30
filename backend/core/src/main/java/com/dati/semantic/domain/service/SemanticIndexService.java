package com.dati.semantic.domain.service;

import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.repository.dao.SemanticSearchDAO;
import com.dati.semantic.repository.po.SemanticSearchDocument;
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
public class SemanticIndexService {

    private final SemanticSearchDAO semanticSearchDAO;
    private final ElasticsearchOperations elasticsearchOperations;

    public SemanticIndexService(SemanticSearchDAO semanticSearchDAO, ElasticsearchOperations elasticsearchOperations) {
        this.semanticSearchDAO = semanticSearchDAO;
        this.elasticsearchOperations = elasticsearchOperations;
    }

    public void save(SemanticSearchDocument doc) {
        runIndexUpdate("save " + doc.getId(), () -> {
            LocalDateTime now = utcNow();
            doc.setUpdatedTime(now);
            if (doc.getCreatedTime() == null) {
                doc.setCreatedTime(existingCreatedTime(doc.getId()).orElse(now));
            }
            semanticSearchDAO.save(doc);
        });
    }

    public void saveBatch(List<SemanticSearchDocument> docs) {
        runIndexUpdate("save batch of " + docs.size(), () -> writeBatch(docs, true));
    }

    void rebuildBatch(List<SemanticSearchDocument> docs) {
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
        semanticSearchDAO.saveAll(docs);
    }

    private Optional<LocalDateTime> existingCreatedTime(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return semanticSearchDAO.findById(id)
                .map(SemanticSearchDocument::getCreatedTime)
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
        return semanticSearchDAO.findByEntity_TableIdAndEntity_FieldAndType(tableId, field, type);
    }

    /** 查询某表下指定类型的文档，不区分字段，限制返回数量。 */
    public List<SemanticSearchDocument> findByTableIdAndType(String tableId, SemanticEntityType type, int maxSize) {
        return semanticSearchDAO.findByEntity_TableIdAndType(tableId, type.name(),
                PageRequest.of(0, maxSize)).getContent();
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
        var responses = elasticsearchOperations.multiSearch(queries, SemanticSearchDocument.class);
        Map<String, List<SemanticSearchDocument>> byTable = new HashMap<>();
        for (int i = 0; i < tableIds.size(); i++) {
            byTable.put(tableIds.get(i), responses.get(i).stream().map(SearchHit::getContent).toList());
        }
        return byTable;
    }

    public Page<SemanticSearchDocument> findByTableFieldAndTypePaginated(
            String tableId, String field, SemanticEntityType type, String keyword, Pageable pageable) {
        if (keyword == null || keyword.isBlank()) {
            return semanticSearchDAO.findByTableFieldAndType(tableId, field, type.name(), pageable);
        }
        return semanticSearchDAO.searchByTableFieldAndKeyword(
                tableId, field, keyword, type.name(), pageable);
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
                .getContent();
    }

    public List<List<SemanticSearchDocument>> searchRelationEndpoints(
            List<String> keywords, List<String> subjectIds, List<String> tableIds) {
        int tableLimit = Math.min(1000, Math.max(200, tableIds.size() * 20));
        String keyword = String.join(" ", keywords);
        var queries = subjectIds.isEmpty()
                ? List.of(scopedMetadataQuery(keyword, "entity.tableId", tableIds, tableLimit))
                : List.of(scopedMetadataQuery(keyword, "entity.subjectId", subjectIds, 100),
                        scopedMetadataQuery(keyword, "entity.tableId", tableIds, tableLimit));
        return elasticsearchOperations.multiSearch(queries, SemanticSearchDocument.class).stream()
                .map(hits -> hits.stream().map(SearchHit::getContent).toList())
                .toList();
    }

    private NativeQuery scopedMetadataQuery(String keyword, String field, List<String> ids, int limit) {
        List<FieldValue> values = ids.stream().map(FieldValue::of).toList();
        Query scope = Query.of(q -> q.nested(n -> n.path("entity").query(nested ->
                nested.terms(t -> t.field(field).terms(terms -> terms.value(values))))));
        return NativeQuery.builder()
                .withQuery(q -> q.bool(b -> b
                        .must(m -> m.multiMatch(match -> match.query(keyword).fields("keywords", "description")))
                        .filter(scope)))
                .withPageable(PageRequest.of(0, limit))
                .build();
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
