package com.dati.semantic.search;

import com.dati.semantic.domain.SemanticEntityType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Map;
import java.util.Set;

public interface SemanticSearchEngine {
    default void save(SemanticSearchDocument doc) { saveBatch(List.of(doc)); }
    void saveBatch(List<SemanticSearchDocument> docs);
    void rebuildBatch(List<SemanticSearchDocument> docs);
    void reset();
    void deleteByEntityTableIds(List<String> tableIds);
    default void deleteByEntityTableId(String tableId) { deleteByEntityTableIds(List.of(tableId)); }
    void deleteByEntity_SubjectId(String subjectId);
    default void deleteById(String id) { deleteByIds(List.of(id)); }
    void deleteByIds(List<String> ids);
    void deleteByTableFieldAndType(String tableId, String field, SemanticEntityType type);
    void deleteByTableIdAndType(String tableId, SemanticEntityType type);
    List<SemanticSearchDocument> findByTableFieldAndType(String tableId, String field, SemanticEntityType type);
    List<SemanticSearchDocument> findByTableIdAndType(String tableId, SemanticEntityType type, int maxSize);
    Map<String, List<SemanticSearchDocument>> findByTableIdsAndType(List<String> tableIds, SemanticEntityType type, int maxSize);
    Page<SemanticSearchDocument> findByTableFieldAndTypePaginated(
            String tableId, String field, SemanticEntityType type, String keyword, Pageable pageable);
    List<SemanticSearchDocument> searchMetadata(List<String> keywords, List<String> datasourceIds,
            List<String> subjectIds, List<String> tableIds, int maxResults);
    List<SemanticSearchDocument> search(String subjectId, String query, Set<SemanticEntityType> types, int topK);
    List<List<SemanticSearchDocument>> searchRelationEndpoints(List<String> keywords, List<String> subjectIds, List<String> tableIds);
}
