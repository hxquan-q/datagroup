package com.dati.mcp.domain.service;

import com.dati.datasource.domain.model.ColumnDef;
import com.dati.datasource.domain.service.TableMetadataService.TableMeta;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.param.SearchMetadataArgs;
import com.dati.mcp.domain.model.McpServiceSnapshot.TableRelationDraft;
import com.dati.mcp.server.pojo.SearchHit;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.semantic.domain.model.OntologyGraph;
import com.dati.semantic.domain.service.SemanticSearchService;
import com.dati.semantic.domain.service.SemanticSearchService.SearchResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SearchMetadataExecutor tests")
class SearchMetadataExecutorTest {

    @Mock
    private SemanticSearchService semanticSearchService;

    @Mock
    private TableInfoDAO tableInfoDAO;

    @Mock
    private RowPolicyService rowPolicyService;

    private SearchMetadataExecutor executor;

    @BeforeEach
    void setUp() {
        executor = new SearchMetadataExecutor(semanticSearchService, tableInfoDAO, rowPolicyService);
    }

    private ToolExecutionContext ctx(SearchMetadataArgs args, List<McpServiceDataScope> scopes) {
        return new ToolExecutionContext("svc-1", McpToolType.SEARCH_METADATA,
            new ToolConfig.SearchMetadataConfig(), args, scopes);
    }

    @Test
    @DisplayName("searches with bound keywords when scope is present")
    void searchesWithBoundKeywords() {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("ds-1");
        when(semanticSearchService.search(List.of("orders"), List.of(), List.of(), List.of()))
            .thenReturn(new SearchResult(List.of(), List.of()));

        SearchHit hit = (SearchHit) executor.execute(ctx(new SearchMetadataArgs(List.of("orders")), List.of(scope)));

        assertThat(hit.keywords()).containsExactly("orders");
        verify(semanticSearchService).search(eq(List.of("orders")), any(), eq(List.of()), any());
    }

    @Test
    @DisplayName("empty scope returns empty result without searching")
    void emptyScopeReturnsEmpty() {
        SearchHit hit = (SearchHit) executor.execute(ctx(new SearchMetadataArgs(List.of("orders")), List.of()));

        assertThat(hit.dataSources()).isEmpty();
        assertThat(hit.terms()).isEmpty();
        verifyNoInteractions(semanticSearchService);
    }

    @Test
    @DisplayName("filters live search hits outside frozen published tables")
    void filtersLiveSearchHitsOutsideFrozenScope() {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("ds-1");
        scope.setResolvedTables(List.of(new McpResolvedTable("ds-1", "public", "orders")));

        TableInfoPO ordersTable = new TableInfoPO();
        ordersTable.setId("t-1");
        ordersTable.setDataSourceId("ds-1");
        ordersTable.setSchema("public");
        ordersTable.setName("orders");
        TableInfoPO customersTable = new TableInfoPO();
        customersTable.setId("t-2");
        customersTable.setDataSourceId("ds-1");
        customersTable.setSchema("public");
        customersTable.setName("customers");
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of(ordersTable, customersTable));

        TableMeta orders = new TableMeta("t-1", "public", "orders", null, List.of(), "ds-1", List.of());
        TableMeta customers = new TableMeta("t-2", "public", "customers", null, List.of(), "ds-1", List.of());
        when(semanticSearchService.search(List.of("o"), List.of(), List.of(), List.of("t-1")))
            .thenReturn(new SearchResult(List.of(new SemanticSearchService.DataSourceGroup(
                "ds-1", "ds", "POSTGRESQL", "public", null, List.of(orders, customers))), List.of()));

        SearchHit hit = (SearchHit) executor.execute(ctx(new SearchMetadataArgs(List.of("o")), List.of(scope)));

        assertThat(hit.dataSources()).hasSize(1);
        assertThat(hit.dataSources().getFirst().tables())
            .extracting(com.dati.datasource.domain.model.TableDef::table)
            .containsExactly("orders");
    }
    @Test
    @DisplayName("hides sample values of row-protected tables")
    void hidesSampleValuesForProtectedTable() {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("ds-1");
        scope.setResolvedTables(List.of(new McpResolvedTable("ds-1", "public", "orders")));
        TableInfoPO ordersTable = new TableInfoPO();
        ordersTable.setId("t-1");
        ordersTable.setDataSourceId("ds-1");
        ordersTable.setSchema("public");
        ordersTable.setName("orders");
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of(ordersTable));
        TableMeta orders = new TableMeta("t-1", "public", "orders", null, List.of(), "ds-1",
            List.of(new ColumnDef("id", "integer", "pk", List.of(), List.of("1"))));
        when(semanticSearchService.search(List.of("orders"), List.of(), List.of(), List.of("t-1")))
            .thenReturn(new SearchResult(List.of(new SemanticSearchService.DataSourceGroup(
                "ds-1", "ds", "POSTGRESQL", "public", null, List.of(orders))), List.of()));
        when(rowPolicyService.hasEnabledPolicy("ds-1", "public", "orders")).thenReturn(true);

        SearchHit hit = (SearchHit) executor.execute(ctx(new SearchMetadataArgs(List.of("orders")), List.of(scope)));

        assertThat(hit.dataSources().getFirst().tables().getFirst().columns().getFirst().sampleValues()).isEmpty();
    }

    @Test
    @DisplayName("returns published relations whose endpoints are inside scope")
    void returnsScopedPublishedRelations() {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("ds-1");
        scope.setResolvedTables(List.of(
            new McpResolvedTable("ds-1", "public", "orders"),
            new McpResolvedTable("ds-1", "public", "customers")));
        when(semanticSearchService.search(List.of("orders"), List.of(), List.of(), List.of()))
            .thenReturn(new SearchResult(List.of(), List.of()));
        TableRelationDraft visible = new TableRelationDraft(
            "sub-1", "fact-id", "ds-1", "public", "orders", "customer_id",
            "dim-id", "ds-1", "public", "customers", "id", "MANY_TO_ONE", "owner", 1);
        TableRelationDraft hidden = new TableRelationDraft(
            "sub-1", "fact-id", "ds-1", "public", "orders", "secret_id",
            "dim-id", "ds-1", "public", "secrets", "id", "MANY_TO_ONE", "owner", 1);

        ToolExecutionContext context = new ToolExecutionContext("svc-1", McpToolType.SEARCH_METADATA,
            new ToolConfig.SearchMetadataConfig(), new SearchMetadataArgs(List.of("orders")), List.of(scope), List.of(), List.of(visible, hidden));
        SearchHit hit = (SearchHit) executor.execute(context);

        assertThat(hit.relations()).containsExactly(visible);
    }
    @Test
    @DisplayName("unified search returns matching metrics with call examples")
    void returnsMatchingMetricsWithExamples() {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("ds-1");
        when(semanticSearchService.search(List.of("close rate"), List.of(), List.of(), List.of()))
            .thenReturn(new SearchResult(List.of(), List.of()));
        com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft metric = new com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft(
            "metric-1", "sub-1", "ds-1", "mo_close_rate", "工单关闭率", null,
            List.of("close rate"), "owner", "day", "FCreateTime", "Asia/Shanghai", List.of(),
            "SELECT 1", List.of(new com.dati.semantic.domain.model.MetricParameter("start", "String", true, null, null)),
            30, 1000, 1);
        ToolExecutionContext context = new ToolExecutionContext("svc-1", McpToolType.SEARCH_METADATA,
            new ToolConfig.SearchMetadataConfig(), new SearchMetadataArgs(List.of("close rate")), List.of(scope), List.of(metric));

        SearchHit hit = (SearchHit) executor.execute(context);

        assertThat(hit.metrics()).hasSize(1);
        assertThat(hit.metrics().getFirst().code()).isEqualTo("mo_close_rate");
        assertThat(hit.metrics().getFirst().callExample().arguments()).containsKey("start");
    }
    @Test
    void bothSearchToolsShareTheFirstTenTaggedMetrics() {
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId("sub");
        var words = List.of("workshop");
        when(semanticSearchService.search(words, List.of(), List.of("sub"), List.of()))
            .thenReturn(new SearchResult(List.of(), List.of()));
        var metrics = java.util.stream.IntStream.range(0, 25).mapToObj(i ->
            new com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft("m" + i, "sub", "ds", "c" + i, "Metric " + i,
                null, List.of(), null, null, null, null, List.of(), null, List.of(), 10, 20, 1)).toList();
        var graph = new OntologyGraph(List.of(new OntologyGraph.Node("sub", "c", "area", "Workshop", null,
            List.of(), null, null, null)), List.of(),
            metrics.stream().map(m -> new OntologyGraph.MetricTag("sub", m.metricId(), "c")).toList());
        var metadata = new ToolExecutionContext("svc", McpToolType.SEARCH_METADATA, new ToolConfig.SearchMetadataConfig(),
            new SearchMetadataArgs(words), List.of(scope), metrics, List.of(), null, graph);
        var semanticsDefault = new ToolExecutionContext("svc", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new com.dati.mcp.domain.model.param.SearchSemanticsArgs(words), List.of(scope), metrics, List.of(), null, graph);
        var semanticsTwenty = new ToolExecutionContext("svc", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new com.dati.mcp.domain.model.param.SearchSemanticsArgs(words, 20, null), List.of(scope), metrics, List.of(), null, graph);
        var ten = ((SearchHit) executor.execute(metadata)).metrics();
        var defaultTen = ((com.dati.mcp.server.pojo.SemanticCatalog)
            new SearchSemanticsExecutor(semanticSearchService, tableInfoDAO, null).execute(semanticsDefault)).metrics();
        var twenty = ((com.dati.mcp.server.pojo.SemanticCatalog)
            new SearchSemanticsExecutor(semanticSearchService, tableInfoDAO, null).execute(semanticsTwenty)).metrics();
        assertThat(defaultTen).containsExactlyElementsOf(ten);
        assertThat(twenty).hasSize(20);
        assertThat(ten).containsExactlyElementsOf(twenty.subList(0, 10));
    }

    @Test
    @DisplayName("ranks relevant relations and caps them at the shared relation limit")
    void ranksAndCapsRelevantRelations() {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("ds-1");
        var resolved = new ArrayList<McpResolvedTable>();
        for (String table : List.of("shipments", "orgs", "work_orders", "stations", "quality_checks", "lines")) {
            resolved.add(new McpResolvedTable("ds-1", "public", table));
        }
        for (int i = 0; i < 15; i++) {
            resolved.add(new McpResolvedTable("ds-1", "public", "extra_" + i));
        }
        scope.setResolvedTables(resolved);

        TableMeta workOrders = new TableMeta("t-1", "public", "work_orders", null, List.of(), "ds-1", List.of());
        TableMeta orgs = new TableMeta("t-2", "public", "orgs", null, List.of(), "ds-1", List.of());
        when(semanticSearchService.search(List.of("quality"), List.of(), List.of(), List.of()))
            .thenReturn(new SearchResult(List.of(new SemanticSearchService.DataSourceGroup(
                "ds-1", "ds", "POSTGRESQL", "public", null, List.of(workOrders, orgs))), List.of()));

        TableRelationDraft hidden = new TableRelationDraft(
            "sub-1", "f-sec", "ds-1", "public", "quality_secrets", "org_id",
            "d-org", "ds-1", "public", "orgs", "id", "MANY_TO_ONE", "owner", 1);
        TableRelationDraft dimOnly = new TableRelationDraft(
            "sub-1", "f-ship", "ds-1", "public", "shipments", "org_id",
            "d-org", "ds-1", "public", "orgs", "id", "MANY_TO_ONE", "owner", 1);
        TableRelationDraft factOnly = new TableRelationDraft(
            "sub-1", "f-wo", "ds-1", "public", "work_orders", "station_id",
            "d-st", "ds-1", "public", "stations", "id", "MANY_TO_ONE", "owner", 1);
        TableRelationDraft both = new TableRelationDraft(
            "sub-1", "f-wo", "ds-1", "public", "work_orders", "org_id",
            "d-org", "ds-1", "public", "orgs", "id", "MANY_TO_ONE", "owner", 1);
        TableRelationDraft keywordHit = new TableRelationDraft(
            "sub-1", "f-q", "ds-1", "public", "quality_checks", "line_id",
            "d-l", "ds-1", "public", "lines", "id", "MANY_TO_ONE", "owner", 1);

        var relations = new ArrayList<TableRelationDraft>();
        relations.add(hidden);
        relations.add(dimOnly);
        relations.add(factOnly);
        relations.add(both);
        relations.add(keywordHit);
        for (int i = 0; i < 15; i++) {
            relations.add(new TableRelationDraft(
                "sub-1", "f-e-" + i, "ds-1", "public", "extra_" + i, "org_id",
                "d-org", "ds-1", "public", "orgs", "id", "MANY_TO_ONE", "owner", 1));
        }

        ToolExecutionContext context = new ToolExecutionContext("svc-1", McpToolType.SEARCH_METADATA,
            new ToolConfig.SearchMetadataConfig(), new SearchMetadataArgs(List.of("quality")),
            List.of(scope), List.of(), relations);

        SearchHit hit = (SearchHit) executor.execute(context);

        assertThat(hit.relations()).hasSize(SearchSemanticsExecutor.MAX_RELATIONS);
        assertThat(hit.relations()).doesNotContain(hidden);
        assertThat(hit.relations().subList(0, 4)).containsExactly(keywordHit, both, factOnly, dimOnly);
        assertThat(hit.relations().get(4).factTableName()).isEqualTo("extra_0");
    }

    @Test
    @DisplayName("keyword search omits unrelated relations")
    void keywordSearchOmitsUnrelatedRelations() {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("ds-1");
        scope.setResolvedTables(List.of(
            new McpResolvedTable("ds-1", "public", "orders"),
            new McpResolvedTable("ds-1", "public", "customers"),
            new McpResolvedTable("ds-1", "public", "payments")));
        when(semanticSearchService.search(List.of("orders"), List.of(), List.of(), List.of()))
            .thenReturn(new SearchResult(List.of(), List.of()));
        TableRelationDraft unrelated = new TableRelationDraft(
            "sub-1", "fact-id", "ds-1", "public", "payments", "customer_id",
            "dim-id", "ds-1", "public", "customers", "id", "MANY_TO_ONE", "owner", 1);
        ToolExecutionContext context = new ToolExecutionContext("svc-1", McpToolType.SEARCH_METADATA,
            new ToolConfig.SearchMetadataConfig(), new SearchMetadataArgs(List.of("orders")), List.of(scope), List.of(), List.of(unrelated));

        SearchHit hit = (SearchHit) executor.execute(context);

        assertThat(hit.relations()).isEmpty();
    }
}
