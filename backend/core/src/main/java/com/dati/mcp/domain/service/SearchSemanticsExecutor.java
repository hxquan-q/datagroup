package com.dati.mcp.domain.service;

import com.dati.datasource.domain.model.DataSourceDef;
import com.dati.datasource.domain.model.TableDef;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.param.SearchSemanticsArgs;
import com.dati.mcp.server.pojo.SemanticCatalog;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.semantic.domain.model.OntologyGraph;
import com.dati.semantic.domain.service.SemanticSearchService;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class SearchSemanticsExecutor implements ToolExecutor {

    public static final int DEFAULT_LIMIT = 10;
    public static final int MAX_RELATIONS = 15;
    public static final int MAX_ONTOLOGY_CONCEPTS = 15;

    private final SemanticSearchService semanticSearchService;
    private final TableInfoDAO tableInfoDAO;
    private final ColumnInfoDAO columnInfoDAO;

    public SearchSemanticsExecutor(SemanticSearchService semanticSearchService,
                                   TableInfoDAO tableInfoDAO, ColumnInfoDAO columnInfoDAO) {
        this.semanticSearchService = semanticSearchService;
        this.tableInfoDAO = tableInfoDAO;
        this.columnInfoDAO = columnInfoDAO;
    }

    @Override
    public McpToolType getToolType() {
        return McpToolType.SEARCH_SEMANTICS;
    }

    @Override
    public ToolTestData execute(ToolExecutionContext ctx) {
        SearchSemanticsArgs args = ctx.args(SearchSemanticsArgs.class);
        int limit = args.effectiveLimit(DEFAULT_LIMIT);
        int offset = args.effectiveOffset();
        var page = SemanticMetricSearch.searchPage(
            ctx.metrics(), ctx.ontology(), args.keywords(), offset, limit, ctx.metricQueryAvailable());
        List<String> keywords = args.keywords().stream().map(word -> word.toLowerCase(Locale.ROOT).trim())
            .filter(word -> !word.isEmpty()).toList();
        List<DataSourceDef> matchedTables = searchMatchedTables(ctx, args.keywords(), keywords);
        var relationSelection = TableRelationSearch.selectRelevant(
            ctx.relations(), args.keywords(), matchedTables, MAX_RELATIONS);
        Set<OntologyGraph.MetricKey> visibleMetrics = page.metrics().stream()
            .map(metric -> new OntologyGraph.MetricKey(metric.subjectId(), metric.metricId()))
            .collect(Collectors.toSet());
        var matchedSubjects = page.metrics().stream()
            .map(SemanticCatalog.SemanticMetric::subjectId).collect(Collectors.toSet());
        var ontology = ctx.ontology().searchForMetrics(
            keywords, visibleMetrics, id -> matchedSubjects.isEmpty() || matchedSubjects.contains(id), MAX_ONTOLOGY_CONCEPTS);
        return new SemanticCatalog(
            page.metrics(), relationSelection.relations(), ontology,
            page.total(), offset, page.hasMore(), relationSelection.totalMatches());
    }

    private List<DataSourceDef> searchMatchedTables(ToolExecutionContext ctx, List<String> rawKeywords, List<String> keywords) {
        if (keywords.isEmpty() || ctx.relations().isEmpty()) {
            return List.of();
        }
        Set<String> endpointTableIds = ctx.relations().stream()
            .flatMap(relation -> java.util.stream.Stream.of(relation.factTableId(), relation.dimensionTableId()))
            .filter(Objects::nonNull)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        List<TableInfoPO> tables = tableInfoDAO.findAllById(endpointTableIds);
        Map<String, List<ColumnInfoPO>> columnsByTable = columnInfoDAO.findByTableIdIn(endpointTableIds).stream()
            .collect(Collectors.groupingBy(ColumnInfoPO::getTableId));

        Map<String, Map<String, TableDef>> tablesByDataSource = new LinkedHashMap<>();
        for (TableInfoPO table : tables) {
            if (matchesAny(table, columnsByTable.getOrDefault(table.getId(), List.of()), keywords)) {
                addTable(tablesByDataSource, table.getDataSourceId(), new TableDef(table.getName(), table.getSchema(),
                    table.getDescription(), table.getAliases(), List.of()));
            }
        }

        List<String> subjectIds = ctx.relations().stream()
            .map(McpServiceSnapshot.TableRelationDraft::subjectId)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
        for (var table : semanticSearchService.searchRelationEndpoints(rawKeywords, subjectIds, List.copyOf(endpointTableIds))) {
            addTable(tablesByDataSource, table.dataSourceId(), new TableDef(table.tableName(), table.schema(),
                table.description(), table.aliases(), table.columns()));
        }
        return tablesByDataSource.entrySet().stream()
            .map(entry -> new DataSourceDef(entry.getKey(), entry.getKey(), null, null, null,
                List.copyOf(entry.getValue().values())))
            .toList();
    }

    private void addTable(Map<String, Map<String, TableDef>> tablesByDataSource, String dataSourceId, TableDef table) {
        tablesByDataSource.computeIfAbsent(dataSourceId, key -> new LinkedHashMap<>())
            .putIfAbsent((table.schema() == null ? "" : table.schema()) + "|" + table.table(), table);
    }

    private boolean matchesAny(TableInfoPO table, List<ColumnInfoPO> columns, List<String> keywords) {
        return keywords.stream().anyMatch(keyword ->
            contains(table.getName(), keyword) || contains(table.getDescription(), keyword)
                || containsAny(table.getAliases(), keyword)
                || columns.stream().anyMatch(column -> contains(column.getName(), keyword)
                    || contains(column.getDescription(), keyword) || containsAny(column.getAliases(), keyword)));
    }

    private boolean containsAny(List<String> values, String keyword) {
        return values != null && values.stream().anyMatch(value -> contains(value, keyword));
    }

    private boolean contains(String value, String keyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(keyword);
    }
}
