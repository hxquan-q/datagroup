package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.param.SearchSemanticsArgs;
import com.dati.mcp.server.pojo.SemanticCatalog;
import com.dati.semantic.domain.model.MetricParameter;
import com.dati.semantic.domain.model.OntologyGraph;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.ArrayList;

import com.dati.mcp.domain.model.McpServiceSnapshot.TableRelationDraft;
import com.dati.datasource.domain.service.TableMetadataService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.semantic.domain.service.SemanticSearchService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SearchSemanticsExecutor tests")
class SearchSemanticsExecutorTest {

    @Mock
    private SemanticSearchService semanticSearchService;

    @Mock
    private TableInfoDAO tableInfoDAO;

    @Mock
    private ColumnInfoDAO columnInfoDAO;

    private SearchSemanticsExecutor executor;

    @BeforeEach
    void setUp() {
        executor = new SearchSemanticsExecutor(semanticSearchService, tableInfoDAO, columnInfoDAO);
        lenient().when(semanticSearchService.searchRelationEndpoints(anyList(), anyList(), anyList()))
            .thenReturn(List.of());
    }

    private McpServiceSnapshot.MetricDraft metric() {
        return new McpServiceSnapshot.MetricDraft(
            "metric-1", "subject-1", "ds-1", "quality_daily_fpy", "质量日报 FPY",
            "Quality daily first pass yield", List.of("FPY", "质量合格率"), "owner",
            "day", "FDate", "Asia/Shanghai", List.of("workshop"),
            "SELECT 1", List.of(new com.dati.semantic.domain.model.MetricParameter("start", "String", true, null, null)), 30, 1000, 1);
    }

    @Test
    void findsAnExactConceptSynonymAcrossSubjectsBeforeTheGraphLimit() {
        var nodes = new ArrayList<OntologyGraph.Node>();
        for (int i = 0; i < OntologyGraph.TOOL_LIMIT; i++) {
            nodes.add(new OntologyGraph.Node("subject-1", "id-" + i, "c" + i, "FPY report " + i, null,
                List.of(), "t", "id", null));
        }
        var target = new OntologyGraph.Node("subject-2", "yield", "first_pass_yield", "First pass yield", null,
            List.of("FPY"), "t2", "id", null);
        nodes.add(target);
        var ctx = new ToolExecutionContext("svc", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of(" fPy ")), List.of(), List.of(metric()), List.of(), null,
            new OntologyGraph(nodes, List.of(), List.of()));

        var result = (SemanticCatalog) executor.execute(ctx);
        assertThat(result.metrics()).hasSize(1);
        assertThat(result.ontology().concepts()).hasSize(OntologyGraph.TOOL_LIMIT);
        assertThat(result.ontology().concepts().getFirst()).isEqualTo(target);
    }

    @Test
    @DisplayName("finds metrics by alias without exposing SQL text")
    void findsMetricByAlias() {
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of("合格率")), List.of(), List.of(metric()));

        SemanticCatalog result = (SemanticCatalog) executor.execute(ctx);

        assertThat(result.metrics()).hasSize(1);
        assertThat(result.metrics().getFirst().code()).isEqualTo("quality_daily_fpy");
        assertThat(result.metrics().getFirst().allowedDimensions()).containsExactly("workshop");
        assertThat(result.metrics().getFirst().callExample().metric()).isEqualTo("metric-1");
        assertThat(result.metrics().getFirst().callExample().arguments()).containsEntry("start", "2026-01-01");
    }

    @Test
    void fillsOnlyTheUnspecifiedStartWhenTheEndSuggestionPrecedesTheSampleWindow() {
        var published = structuredWindow(null, "2025-06-01");
        var matched = SemanticMetricSearch.search(List.of(published), List.of("review"), 20).getFirst();
        assertThat(matched.callExample().arguments())
            .containsEntry("start_time", "2025-05-31")
            .containsEntry("end_time", "2025-06-01");
    }

    @Test
    void keepsMetricDiscoverableWithoutAnExampleWhenBothSuggestionsAreInvalidTogether() {
        var published = structuredWindow("2026-06-01", "2026-05-07");
        var matched = SemanticMetricSearch.search(List.of(published), List.of("review"), 20).getFirst();
        assertThat(matched.metricId()).isEqualTo(published.metricId());
        assertThat(matched.parameters()).containsExactlyElementsOf(published.parameters());
        assertThat(matched.callExample()).isNull();
    }

    @Test
    void optionalEndDefaultCanAnchorAnEarlierStartWithoutBecomingAnExplicitArgument() {
        var published = structuredWindow(List.of(new MetricParameter("start_time", "DateTime", true, null, null),
            new MetricParameter("end_time", "DateTime", false, "2025-06-01", null)));
        var matched = SemanticMetricSearch.search(List.of(published), List.of("review"), 20).getFirst();
        assertThat(matched.callExample().arguments())
            .containsEntry("start_time", "2025-05-31").doesNotContainKey("end_time");
    }

    @Test
    void conflictingPublishedWindowDefaultsDoNotBecomeAnUnusableExample() {
        var published = structuredWindow(List.of(new MetricParameter("start_time", "DateTime", false, "2026-06-01", null),
            new MetricParameter("end_time", "DateTime", false, "2026-05-07", null)));
        var matched = SemanticMetricSearch.search(List.of(published), List.of("review"), 20).getFirst();
        assertThat(matched.metricId()).isEqualTo(published.metricId());
        assertThat(matched.callExample()).isNull();
    }

    private static McpServiceSnapshot.MetricDraft structuredWindow(String start, String end) {
        return structuredWindow(List.of(new MetricParameter("start_time", "DateTime", true, start, null),
            new MetricParameter("end_time", "DateTime", true, end, null)));
    }

    private static McpServiceSnapshot.MetricDraft structuredWindow(List<MetricParameter> parameters) {
        return new McpServiceSnapshot.MetricDraft("metric-2", "subject-1", "ds-1", "completed_review",
            "Completed review", null, List.of(), "owner", "day", "completed_on", "UTC", List.of(), List.of(),
            "COUNT(*)", "public", "reviews", null, parameters, 30, 1000, 1);
    }

    @Test
    void exactPublishedNameRanksAboveDescriptionOnlyMatchesBeforeApplyingTheLimit() {
        var partial = searchMetric("a_summary", "Summary report", "Review total");
        var exact = searchMetric("z_review", "Review total", null);

        assertThat(SemanticMetricSearch.search(List.of(partial, exact), List.of(" REVIEW TOTAL "), 1))
            .extracting(SemanticCatalog.SemanticMetric::code).containsExactly("z_review");
        assertThat(SemanticMetricSearch.search(List.of(exact, partial), List.of("review"), 2))
            .extracting(SemanticCatalog.SemanticMetric::code).containsExactly("a_summary", "z_review");
        assertThat(SemanticMetricSearch.search(List.of(exact, partial), List.of(), 1))
            .extracting(SemanticCatalog.SemanticMetric::code).containsExactly("a_summary");
    }

    private static McpServiceSnapshot.MetricDraft searchMetric(String code, String name, String description) {
        return new McpServiceSnapshot.MetricDraft("id-" + code, "subject-1", "ds-1",
            code, name, description, List.of(), "owner", null, null, null, List.of(), null, List.of(), 30, 1000, 1);
    }

    @Test
    @DisplayName("empty keywords list the published metric catalog")
    void emptyKeywordsListCatalog() {
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of()), List.of(), List.of(metric()));

        SemanticCatalog result = (SemanticCatalog) executor.execute(ctx);

        assertThat(result.metrics()).hasSize(1);
    }

    @Test
    @DisplayName("exposes published table relations for agent join discovery")
    void exposesPublishedRelations() {
        TableRelationDraft relation = new TableRelationDraft(
            "subject-1", "fact-id", "ds-1", "public", "orders", "customer_id",
            "dim-id", "ds-1", "public", "customers", "id", "MANY_TO_ONE", "owner", 2);
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of()), List.of(), List.of(metric()), List.of(relation));

        SemanticCatalog result = (SemanticCatalog) executor.execute(ctx);

        assertThat(result.relations()).containsExactly(relation);
    }
    @Test
    @DisplayName("table aliases can discover their confirmed joins")
    void aliasesDiscoverRelations() {
        TableRelationDraft relation = new TableRelationDraft(
            "subject-1", "fact-id", "ds-1", "public", "orders", "customer_id",
            "dim-id", "ds-1", "public", "customers", "id", "MANY_TO_ONE", "owner", 2);
        TableInfoPO customers = new TableInfoPO();
        customers.setId("dim-id");
        customers.setDataSourceId("ds-1");
        customers.setSchema("public");
        customers.setName("customers");
        customers.setAliases(List.of("client"));
        when(tableInfoDAO.findAllById(anyCollection())).thenReturn(List.of(customers));
        ColumnInfoPO idColumn = new ColumnInfoPO();
        idColumn.setTableId("dim-id");
        idColumn.setName("id");
        when(columnInfoDAO.findByTableIdIn(anyCollection())).thenReturn(List.of(idColumn));
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of("client")), List.of(), List.of(metric()), List.of(relation));

        SemanticCatalog result = (SemanticCatalog) executor.execute(ctx);

        assertThat(result.relations()).containsExactly(relation);
    }

    @Test
    @DisplayName("business term metadata hits can discover their confirmed joins")
    void semanticHitsDiscoverRelations() {
        TableRelationDraft relation = new TableRelationDraft(
            "subject-1", "fact-id", "ds-1", "public", "orders", "customer_id",
            "dim-id", "ds-1", "public", "customers", "id", "MANY_TO_ONE", "owner", 2);
        TableMetadataService.TableMeta customers = new TableMetadataService.TableMeta(
            "dim-id", "public", "customers", null, List.of(), "ds-1", List.of());
        when(semanticSearchService.searchRelationEndpoints(anyList(), anyList(), anyList()))
            .thenReturn(List.of(customers));
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of("buyer")), List.of(), List.of(metric()), List.of(relation));

        SemanticCatalog result = (SemanticCatalog) executor.execute(ctx);

        assertThat(result.relations()).containsExactly(relation);
        org.mockito.Mockito.verify(semanticSearchService).searchRelationEndpoints(
            eq(List.of("buyer")), eq(List.of("subject-1")),
            eq(List.of("fact-id", "dim-id")));
        org.mockito.Mockito.verifyNoMoreInteractions(semanticSearchService);
    }

}
