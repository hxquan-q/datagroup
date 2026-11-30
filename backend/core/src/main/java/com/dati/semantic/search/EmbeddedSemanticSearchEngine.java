package com.dati.semantic.search;

import com.dati.semantic.domain.SemanticEntityType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

@Service
@ConditionalOnProperty(name = "xiaoai.search.engine", havingValue = "embedded", matchIfMissing = true)
public class EmbeddedSemanticSearchEngine implements SemanticSearchEngine {
    private final Map<String, Entry> index = new ConcurrentHashMap<>();

    @Override
    public void reset() {
        index.clear();
    }

    @Override
    public void rebuildBatch(List<SemanticSearchDocument> docs) {
        write(docs, false);
    }

    @Override
    public void saveBatch(List<SemanticSearchDocument> docs) {
        write(docs, true);
    }

    private void write(List<SemanticSearchDocument> docs, boolean preserveCreatedTime) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        for (var doc : docs) {
            index.compute(doc.getId(), (id, existing) -> {
                var copy = copy(doc);
                copy.setUpdatedTime(now);
                if (copy.getCreatedTime() == null) {
                    copy.setCreatedTime(preserveCreatedTime && existing != null ? existing.doc.getCreatedTime() : now);
                }
                return new Entry(copy, copy.getKeywords().stream().map(EmbeddedSemanticSearchEngine::normalize).toList(),
                        normalize(copy.getDescription()));
            });
        }
    }

    @Override
    public void deleteByEntityTableIds(List<String> tableIds) {
        Set<String> tables = new HashSet<>(tableIds);
        delete(doc -> tables.contains(doc.getEntity().getTableId()));
    }

    @Override
    public void deleteByEntity_SubjectId(String subjectId) {
        delete(doc -> Objects.equals(subjectId, doc.getEntity().getSubjectId()));
    }

    @Override
    public void deleteByIds(List<String> ids) {
        ids.forEach(index::remove);
    }

    @Override
    public void deleteByTableFieldAndType(String tableId, String field, SemanticEntityType type) {
        delete(doc -> matchesTable(doc, tableId, type) && Objects.equals(field, doc.getEntity().getField()));
    }

    @Override
    public void deleteByTableIdAndType(String tableId, SemanticEntityType type) {
        delete(doc -> matchesTable(doc, tableId, type));
    }

    private void delete(Predicate<SemanticSearchDocument> filter) {
        index.values().removeIf(entry -> entry.doc.getEntity() != null && filter.test(entry.doc));
    }

    @Override
    public List<SemanticSearchDocument> findByTableFieldAndType(String tableId, String field, SemanticEntityType type) {
        return findByTableFieldAndTypePaginated(tableId, field, type, null, Pageable.unpaged()).getContent();
    }

    @Override
    public List<SemanticSearchDocument> findByTableIdAndType(String tableId, SemanticEntityType type, int maxSize) {
        return index.values().stream().filter(e -> matchesTable(e.doc, tableId, type))
                .sorted(Comparator.comparing(e -> e.doc.getId())).limit(maxSize).map(e -> copy(e.doc)).toList();
    }

    @Override
    public Map<String, List<SemanticSearchDocument>> findByTableIdsAndType(List<String> tableIds, SemanticEntityType type, int maxSize) {
        Map<String, List<SemanticSearchDocument>> matches = new HashMap<>();
        Set<String> ids = new HashSet<>(tableIds);
        index.values().stream()
                .filter(e -> e.doc.getType() == type && e.doc.getEntity() != null && ids.contains(e.doc.getEntity().getTableId()))
                .sorted(Comparator.comparing(e -> e.doc.getId())).forEach(e -> {
                    var values = matches.computeIfAbsent(e.doc.getEntity().getTableId(), ignored -> new java.util.ArrayList<>());
                    if (values.size() < maxSize) values.add(copy(e.doc));
                });
        tableIds.forEach(id -> matches.putIfAbsent(id, List.of()));
        return matches;
    }

    @Override
    public Page<SemanticSearchDocument> findByTableFieldAndTypePaginated(
            String tableId, String field, SemanticEntityType type, String keyword, Pageable pageable) {
        var tokens = tokens(keyword);
        var matches = index.values().stream()
                .filter(e -> matchesTable(e.doc, tableId, type) && Objects.equals(field, e.doc.getEntity().getField()))
                .filter(e -> tokens.isEmpty() || score(e, tokens, false) > 0)
                .sorted(Comparator.comparing(e -> e.doc.getId())).toList();
        var page = matches.stream();
        if (pageable.isPaged()) page = page.skip(pageable.getOffset()).limit(pageable.getPageSize());
        return new PageImpl<>(page.map(e -> copy(e.doc)).toList(), pageable, matches.size());
    }

    @Override
    public List<SemanticSearchDocument> searchMetadata(List<String> keywords, List<String> datasourceIds,
            List<String> subjectIds, List<String> tableIds, int maxResults) {
        Set<String> sources = new HashSet<>(datasourceIds);
        Set<String> subjects = new HashSet<>(subjectIds);
        Set<String> tables = new HashSet<>(tableIds);
        return search(keywords, ref -> sources.contains(ref.getDatasourceId()) || subjects.contains(ref.getSubjectId())
                || tables.contains(ref.getTableId()), type -> type != SemanticEntityType.METRIC, maxResults);
    }

    @Override
    public List<SemanticSearchDocument> search(String subjectId, String query, Set<SemanticEntityType> types, int topK) {
        if (subjectId == null || query == null || topK <= 0 || types.isEmpty()) return List.of();
        return search(List.of(query), ref -> subjectId.equals(ref.getSubjectId()), types::contains, topK);
    }

    @Override
    public List<List<SemanticSearchDocument>> searchRelationEndpoints(List<String> keywords, List<String> subjectIds,
            List<String> tableIds) {
        var tableMatches = searchMetadata(keywords, List.of(), List.of(), tableIds,
                Math.min(1000, Math.max(200, tableIds.size() * 20)));
        if (subjectIds.isEmpty()) return List.of(tableMatches);
        return List.of(searchMetadata(keywords, List.of(), subjectIds, List.of(), 100), tableMatches);
    }

    private List<SemanticSearchDocument> search(List<String> keywords, Predicate<EntityReference> scope,
            Predicate<SemanticEntityType> types, int maxResults) {
        if (keywords == null || keywords.isEmpty()) return List.of();
        var tokens = tokens(String.join(" ", keywords));
        if (tokens.isEmpty()) return List.of();
        return index.values().stream().filter(e -> e.doc.getEntity() != null && scope.test(e.doc.getEntity()) && types.test(e.doc.getType()))
                .map(e -> new Match(e.doc, score(e, tokens, true))).filter(m -> m.score > 0)
                .sorted(Comparator.comparingInt(Match::score).reversed().thenComparing(m -> m.doc.getId()))
                .limit(maxResults).map(m -> copy(m.doc)).toList();
    }

    private static int score(Entry entry, List<String> tokens, boolean includeDescription) {
        int score = 0;
        for (String token : tokens) {
            if (entry.keywords.contains(token)) score += 5;
            else if (entry.keywords.stream().anyMatch(k -> k.contains(token))) score += 3;
            else if (includeDescription && entry.description.contains(token)) score++;
        }
        return score;
    }

    private static List<String> tokens(String text) {
        return Arrays.stream(normalize(text).split("\\s+")).filter(s -> !s.isBlank()).distinct().toList();
    }

    private static String normalize(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT).strip();
    }

    private static boolean matchesTable(SemanticSearchDocument doc, String tableId, SemanticEntityType type) {
        return doc.getType() == type && doc.getEntity() != null && Objects.equals(tableId, doc.getEntity().getTableId());
    }

    private static SemanticSearchDocument copy(SemanticSearchDocument doc) {
        var ref = doc.getEntity();
        var entity = ref == null ? null : new EntityReference(ref.getSubjectId(), ref.getDatasourceId(),
                ref.getTableId(), ref.getTableName(), ref.getField());
        var keywords = doc.getKeywords() == null ? List.<String>of() : doc.getKeywords().stream().filter(Objects::nonNull).toList();
        return new SemanticSearchDocument(doc.getId(), keywords, doc.getDescription(), doc.getType(),
                entity, doc.getCreatedTime(), doc.getUpdatedTime());
    }

    private record Entry(SemanticSearchDocument doc, List<String> keywords, String description) {}
    private record Match(SemanticSearchDocument doc, int score) {}
}
