package com.dati.semantic.domain.service;

import com.dati.semantic.search.SemanticSearchEngine;
import com.dati.datasource.domain.model.ColumnDef;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.domain.service.TableMetadataService;
import com.dati.datasource.domain.service.TableMetadataService.TableMeta;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.repository.dao.TermRelationDAO;
import com.dati.semantic.search.SemanticSearchDocument;
import com.dati.semantic.repository.po.TermRelationPO;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Full-text metadata search orchestration.
 * Handles ES document merging, term relation resolution, batch lookups, and
 * data-source grouping. Returns domain DTOs independent of MCP pojos.
 */
@Service
public class SemanticSearchService {

    private static final int MAX_RESULTS = 50;

    private final SemanticSearchEngine semanticIndexService;
    private final TermRelationDAO termRelationDAO;
    private final TableMetadataService tableMetadataService;
    private final DataSourceService dataSourceService;
    private final TermService termService;

    public SemanticSearchService(SemanticSearchEngine semanticIndexService,
                                  TermRelationDAO termRelationDAO,
                                  TableMetadataService tableMetadataService,
                                  DataSourceService dataSourceService,
                                  TermService termService) {
        this.semanticIndexService = semanticIndexService;
        this.termRelationDAO = termRelationDAO;
        this.tableMetadataService = tableMetadataService;
        this.dataSourceService = dataSourceService;
        this.termService = termService;
    }

    public record SearchResult(List<DataSourceGroup> dataSources,
                                List<TermService.TermInfo> terms) {}

    public record DataSourceGroup(String dataSourceId, String dataSourceName,
                                  String dbType, String defaultSchema,
                                  String description, List<TableMeta> tables) {}

    public SearchResult search(List<String> keywords,
                                List<String> datasourceIds,
                                List<String> subjectIds,
                                List<String> tableIds) {
        return search(keywords, datasourceIds, subjectIds, tableIds, MAX_RESULTS);
    }

    public SearchResult search(List<String> keywords,
                                List<String> datasourceIds,
                                List<String> subjectIds,
                                List<String> tableIds,
                                int maxResults) {
        List<SemanticSearchDocument> docs = semanticIndexService.searchMetadata(
                keywords, datasourceIds, subjectIds, tableIds, maxResults);

        var hits = documentHits(docs);
        var relations = termRelations(hits.termIds());
        Set<String> tableIdSet = relatedTableIds(hits, relations);
        Map<String, Set<String>> columns = matchedColumns(docs, hits, relations);

        // 批量查表 → 合并匹配值 → 只保留命中的列 → 按 ds 分组
        List<TableMeta> tableMetas = mergeWithMatches(
                tableMetadataService.getTableMetasByIds(tableIdSet), docs).stream()
                .map(meta -> withColumns(meta, columns.getOrDefault(meta.tableId(), Set.of())))
                .toList();
        Map<String, List<TableMeta>> grouped = tableMetas.stream()
                .collect(Collectors.groupingBy(TableMeta::dataSourceId));
        Map<String, DataSourceService.DsBrief> dsMap = dataSourceService.getDataSourceBriefs(grouped.keySet());

        List<DataSourceGroup> dataSources = grouped.entrySet().stream()
                .map(e -> {
                    DataSourceService.DsBrief b = dsMap.get(e.getKey());
                    return new DataSourceGroup(e.getKey(),
                            b != null ? b.name() : e.getKey(),
                            b != null ? b.dbType() != null ? b.dbType().name() : null : null,
                            b != null ? b.defaultSchema() : null,
                            b != null ? b.description() : null,
                            e.getValue());
                })
                .toList();

        // 批量查术语
        List<TermService.TermInfo> terms = termService.getTermsWithSubject(hits.termIds());

        return new SearchResult(dataSources, terms);
    }

    public List<TableMeta> searchRelationEndpoints(List<String> keywords, List<String> subjectIds, List<String> tableIds) {
        if (tableIds.isEmpty()) {
            return List.of();
        }
        var documents = semanticIndexService.searchRelationEndpoints(keywords, subjectIds, tableIds);
        var hitsByScope = documents.stream().map(this::documentHits).toList();
        var allTermIds = hitsByScope.stream().flatMap(hits -> hits.termIds().stream())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        var relations = termRelations(allTermIds);
        var endpointIds = Set.copyOf(tableIds);
        var tablesByScope = hitsByScope.stream().map(hits -> {
            var tables = relatedTableIds(hits, relations);
            tables.retainAll(endpointIds);
            return tables;
        }).toList();
        var allTableIds = tablesByScope.stream().flatMap(Set::stream)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (allTableIds.isEmpty()) {
            return List.of();
        }
        var metas = tableMetadataService.getTableMetasByIds(allTableIds);
        Map<String, TableMeta> matches = new LinkedHashMap<>();
        for (int i = 0; i < documents.size(); i++) {
            var ids = tablesByScope.get(i);
            var tables = metas.stream().filter(meta -> ids.contains(meta.tableId())).toList();
            mergeWithMatches(tables, documents.get(i)).forEach(meta -> matches.putIfAbsent(meta.tableId(), meta));
        }
        return List.copyOf(matches.values());
    }

    private record DocumentHits(Set<String> tableIds, Set<String> termIds) {}

    private DocumentHits documentHits(List<SemanticSearchDocument> docs) {
        Set<String> tables = new LinkedHashSet<>();
        Set<String> terms = new LinkedHashSet<>();
        for (var doc : docs) {
            var entity = doc.getEntity();
            if (entity == null) continue;
            switch (doc.getType()) {
                case TABLE, FIELD, FIELD_VALUE -> {
                    if (entity.getTableId() != null) tables.add(entity.getTableId());
                }
                case TERM -> {
                    String id = doc.getId();
                    if (id != null && id.startsWith("term:")) terms.add(id.substring(5));
                }
                case SUBJECT, METRIC -> {}
            }
        }
        return new DocumentHits(tables, terms);
    }

    private Map<String, List<TermRelationPO>> termRelations(Set<String> termIds) {
        if (termIds.isEmpty()) {
            return Map.of();
        }
        return termRelationDAO.findByTermIdIn(termIds).stream()
                .collect(Collectors.groupingBy(TermRelationPO::getTermId));
    }

    /**
     * Column names per table that matched a keyword: column and column-value hits, plus columns linked to a
     * matched term. Tables matched only by name, description, or a table-level term list no columns.
     */
    private static Map<String, Set<String>> matchedColumns(List<SemanticSearchDocument> docs, DocumentHits hits,
                                                           Map<String, List<TermRelationPO>> relations) {
        Map<String, Set<String>> columns = new LinkedHashMap<>();
        for (var doc : docs) {
            var entity = doc.getEntity();
            if ((doc.getType() == SemanticEntityType.FIELD || doc.getType() == SemanticEntityType.FIELD_VALUE)
                    && entity != null && entity.getTableId() != null && entity.getField() != null) {
                columns.computeIfAbsent(entity.getTableId(), k -> new LinkedHashSet<>()).add(entity.getField());
            }
        }
        for (String termId : hits.termIds()) {
            for (TermRelationPO relation : relations.getOrDefault(termId, List.of())) {
                if (relation.getTableId() != null && relation.getFieldName() != null) {
                    columns.computeIfAbsent(relation.getTableId(), k -> new LinkedHashSet<>()).add(relation.getFieldName());
                }
            }
        }
        return columns;
    }

    private static TableMeta withColumns(TableMeta meta, Set<String> names) {
        return new TableMeta(meta.tableId(), meta.schema(), meta.tableName(), meta.description(), meta.aliases(),
                meta.dataSourceId(), meta.columns().stream().filter(column -> names.contains(column.name())).toList());
    }

    private Set<String> relatedTableIds(DocumentHits hits, Map<String, List<TermRelationPO>> relations) {
        Set<String> tables = new LinkedHashSet<>(hits.tableIds());
        for (String id : hits.termIds()) {
            relations.getOrDefault(id, List.of()).stream().map(TermRelationPO::getTableId)
                    .filter(Objects::nonNull).forEach(tables::add);
        }
        return tables;
    }

    /**
     * Merges FIELD_VALUE hit values from ES into column sampleValues.
     * Matched values come first; if fewer than 5, random existing values fill up.
     * If matched values already reach or exceed 5, random values are discarded.
     */
    List<TableMeta> mergeWithMatches(List<TableMeta> metas,
                                      List<SemanticSearchDocument> docs) {
        Map<String, Map<String, List<String>>> matched = new LinkedHashMap<>();
        for (SemanticSearchDocument doc : docs) {
            if (doc.getType() != SemanticEntityType.FIELD_VALUE) continue;
            var entity = doc.getEntity();
            if (entity == null || entity.getTableId() == null
                    || entity.getField() == null) continue;
            if (doc.getKeywords() == null || doc.getKeywords().isEmpty()) continue;
            matched.computeIfAbsent(entity.getTableId(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(entity.getField(), k -> new ArrayList<>())
                    .addAll(doc.getKeywords());
        }
        if (matched.isEmpty()) return metas;

        return metas.stream().map(meta -> {
            Map<String, List<String>> perTable = matched.get(meta.tableId());
            if (perTable == null) return meta;
            List<ColumnDef> merged = meta.columns().stream()
                    .map(col -> mergeColumn(col, perTable.get(col.name())))
                    .toList();
            return new TableMeta(meta.tableId(), meta.schema(), meta.tableName(),
                    meta.description(), meta.aliases(), meta.dataSourceId(), merged);
        }).toList();
    }

    private static ColumnDef mergeColumn(ColumnDef col, List<String> matched) {
        if (matched == null || matched.isEmpty()) return col;
        List<String> all = new ArrayList<>(matched);
        for (String v : col.sampleValues()) {
            if (all.size() >= 5) break;
            if (!all.contains(v)) all.add(v);
        }
        return new ColumnDef(col.name(), col.type(), col.comment(),
                col.aliases(), all);
    }
}
