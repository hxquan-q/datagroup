package com.dati.mcp.domain.service;

import com.dati.datasource.domain.model.DataSourceDef;
import com.dati.mcp.domain.model.McpServiceSnapshot;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

final class TableRelationSearch {

    private TableRelationSearch() {
    }

    record Selection(List<McpServiceSnapshot.TableRelationDraft> relations, int totalMatches) {
    }

    static Selection selectRelevant(List<McpServiceSnapshot.TableRelationDraft> relations, List<String> rawKeywords,
                                    List<DataSourceDef> dataSources, int limit) {
        if (relations == null || relations.isEmpty()) {
            return new Selection(List.of(), 0);
        }
        int cap = Math.max(limit, 0);
        List<String> keywords = normalize(rawKeywords);
        if (keywords.isEmpty()) {
            return new Selection(relations.stream().limit(cap).toList(), relations.size());
        }
        Set<Endpoint> endpoints = extractEndpoints(dataSources);
        record Scored(McpServiceSnapshot.TableRelationDraft relation, int priority) {}
        List<Scored> matched = relations.stream()
            .map(relation -> new Scored(relation, priority(relation, keywords, endpoints)))
            .filter(scored -> scored.priority() >= 0)
            .sorted(Comparator.comparingInt(Scored::priority))
            .toList();
        return new Selection(matched.stream().limit(cap).map(Scored::relation).toList(), matched.size());
    }

    private static List<String> normalize(List<String> rawKeywords) {
        return rawKeywords == null ? List.of() : rawKeywords.stream()
            .map(keyword -> keyword == null ? "" : keyword.toLowerCase(Locale.ROOT).trim())
            .filter(keyword -> !keyword.isEmpty())
            .toList();
    }

    private static Set<Endpoint> extractEndpoints(List<DataSourceDef> dataSources) {
        if (dataSources == null || dataSources.isEmpty()) {
            return Set.of();
        }
        return dataSources.stream()
            .flatMap(group -> group.tables().stream().map(table -> new Endpoint(group.id(), table.schema(), table.table())))
            .collect(Collectors.toSet());
    }

    private static int priority(McpServiceSnapshot.TableRelationDraft relation, List<String> keywords,
                                Set<Endpoint> endpoints) {
        if (keywords.stream().anyMatch(keyword -> matches(relation, keyword))) {
            return 0;
        }
        boolean factMatched = endpoints.contains(new Endpoint(
            relation.factDataSourceId(), relation.factSchema(), relation.factTableName()));
        boolean dimMatched = endpoints.contains(new Endpoint(
            relation.dimensionDataSourceId(), relation.dimensionSchema(), relation.dimensionTableName()));
        if (factMatched && dimMatched) {
            return 1;
        }
        if (factMatched) {
            return 2;
        }
        if (dimMatched) {
            return 3;
        }
        return -1;
    }

    private static boolean matches(McpServiceSnapshot.TableRelationDraft relation, String keyword) {
        return contains(relation.factTableName(), keyword) || contains(relation.factColumn(), keyword)
            || contains(relation.dimensionTableName(), keyword) || contains(relation.dimensionColumn(), keyword);
    }

    private static boolean contains(String value, String keyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(keyword);
    }

    private record Endpoint(String dataSourceId, String schema, String tableName) {
    }
}
