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
import static org.assertj.core.api.Assertions.tuple;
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
        assertThat(result.ontology().concepts()).hasSize(SearchSemanticsExecutor.MAX_ONTOLOGY_CONCEPTS);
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
            .extracting(SemanticCatalog.SemanticMetric::code).containsExactly("z_review", "a_summary");
        assertThat(SemanticMetricSearch.search(List.of(exact, partial), List.of(), 1))
            .extracting(SemanticCatalog.SemanticMetric::code).containsExactly("a_summary");
    }

    @Test
    void fullQuestionsMatchAliasesAndRespectIdentifierBoundaries() {
        var question = List.of("Show FPY for the previous month");
        var hits = SemanticMetricSearch.search(List.of(metric()), question, 20);
        assertThat(hits).hasSize(1);
        assertThat(com.dati.common.JsonUtils.toJson(hits)).contains("match_reasons", "ALIAS_PHRASE");
        var line = searchMetric("L10", "Line L10", null);
        assertThat(SemanticMetricSearch.search(List.of(line), List.of("L1"), 20)).isEmpty();
        assertThat(SemanticMetricSearch.search(List.of(metric()), List.of("率"), 20)).isEmpty();
        assertThat(SemanticMetricSearch.search(List.of(metric()), List.of("Quality report FPY2"), 20)).isEmpty();
    }

    @Test
    void conceptTagsUseTheFullGraphAndNeverUseContextOrJoinAcrossSubjects() {
        var nodes = new ArrayList<OntologyGraph.Node>();
        for (int i = 0; i < 55; i++) {
            nodes.add(new OntologyGraph.Node("subject-1", "id-" + i, "c" + i, "Report " + i, null, List.of(), null, null, null));
        }
        nodes.add(new OntologyGraph.Node("subject-1", "target", "first_check", "Initial inspection", null,
            List.of("first attempt"), null, null, null));
        var graph = new OntologyGraph(nodes, List.of(), List.of(
            new OntologyGraph.MetricTag("subject-1", "metric-1", "target"),
            new OntologyGraph.MetricTag("subject-1", "id-other", "id-0"),
            new OntologyGraph.MetricTag("subject-2", "id-other", "target")));
        var ctx = new ToolExecutionContext("svc", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of("show the first attempt by station")), List.of(),
            List.of(metric(), searchMetric("other", "Other", null)), List.of(), null, graph, false);
        var result = (SemanticCatalog) executor.execute(ctx);
        assertThat(result.metrics()).extracting(SemanticCatalog.SemanticMetric::metricId).containsExactly("metric-1");
        assertThat(result.metrics().getFirst().callExample()).isNull();
        assertThat(com.dati.common.JsonUtils.toJson(result.metrics())).contains("CONCEPT_SYNONYM");
        assertThat(result.ontology().concepts().getFirst().id()).isEqualTo("target");
    }

    @Test
    void repeatsDoNotBoostAndAnExactCodeWinsEvenOutsideTheBranchWindow() {
        var metrics = new ArrayList<McpServiceSnapshot.MetricDraft>();
        for (int i = 0; i < 60; i++) metrics.add(searchMetric("c" + i, "Target", null));
        metrics.add(searchMetric("target", "Other", null));
        var all = SemanticMetricSearch.search(metrics, List.of("target"), 80);
        assertThat(all).hasSize(61);
        assertThat(all.getFirst().code()).isEqualTo("target");
        assertThat(SemanticMetricSearch.search(metrics.reversed(), List.of("target", " TARGET "), 20))
            .containsExactlyElementsOf(all.subList(0, 20));
        assertThat(SemanticMetricSearch.search(metrics, List.of(), 80)).hasSize(61);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> PublishedMetricResolver.resolve(metrics, "Target"))
            .isInstanceOf(ToolExecuteException.class).hasMessageContaining("ambiguous");
    }

    @Test
    void fusionKeepsDistinctSubjectsAndRewardsIndependentBranches() {
        var first = searchMetric("a", "Workshop report", null);
        var second = searchMetric("b", "Workshop count", null);
        var other = new McpServiceSnapshot.MetricDraft("id-b", "subject-2", "ds-2", "b", "Workshop count",
            null, List.of(), null, null, null, null, List.of(), null, List.of(), 1, 5, 1);
        var graph = new OntologyGraph(List.of(new OntologyGraph.Node("subject-1", "c", "site", "Workshop",
            null, List.of("workshop"), null, null, null)), List.of(),
            List.of(new OntologyGraph.MetricTag("subject-1", "id-b", "c")));
        var ctx = new ToolExecutionContext("svc", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of("workshop")), List.of(), List.of(first, second, other, second), List.of(), null, graph);
        var result = (SemanticCatalog) executor.execute(ctx);
        assertThat(result.metrics()).extracting(item -> item.subjectId() + "/" + item.code())
            .containsExactly("subject-1/b", "subject-1/a", "subject-2/b");
    }

    @Test
    void equalFusedScoresPreferTheStrongerMatchBeforeTheCode() {
        var embedded = searchMetric("a", "商品订单量", null);
        var tagged = searchMetric("s", "Sales", null);
        var exact = new OntologyGraph(List.of(new OntologyGraph.Node("subject-1", "c", "product", "产品",
            null, List.of("商品"), null, null, null)), List.of(),
            List.of(new OntologyGraph.MetricTag("subject-1", "id-s", "c")));
        assertThat(SemanticMetricSearch.search(List.of(embedded, tagged), exact, List.of("商品"), 10, true))
            .extracting(SemanticCatalog.SemanticMetric::code, SemanticCatalog.SemanticMetric::matchReasons)
            .containsExactly(tuple("s", List.of("CONCEPT_SYNONYM")), tuple("a", List.of("NAME_PARTIAL")));
        var partial = new OntologyGraph(List.of(new OntologyGraph.Node("subject-1", "c", "product", "产品",
            null, List.of("商品名称"), null, null, null)), List.of(),
            List.of(new OntologyGraph.MetricTag("subject-1", "id-s", "c")));
        assertThat(SemanticMetricSearch.search(List.of(tagged, embedded), partial, List.of("商品"), 10, true))
            .extracting(SemanticCatalog.SemanticMetric::code).containsExactly("a", "s");
    }

    @Test
    void longerBusinessPhrasesOutrankEmbeddedNamesAndDescriptionFragmentsRemainSearchable() {
        var shortName = searchMetric("a", "合格率", null);
        var hits = SemanticMetricSearch.search(List.of(shortName, metric()), List.of("本月质量合格率如何"), 2);
        assertThat(hits.getFirst().metricId()).isEqualTo("metric-1");
        var subject = searchMetric("b", "Monthly total", "每月新签订单的总金额");
        assertThat(SemanticMetricSearch.search(List.of(subject), List.of("新签订单有多少"), 2)).hasSize(1);
        assertThat(SemanticMetricSearch.search(List.of(subject), List.of("总数"), 2)).isEmpty();
    }

    @Test
    void chineseCompoundFragmentsCanMatchVisibleSynonymsWithoutIsolatedCharacterMatches() {
        var graph = new OntologyGraph(List.of(new OntologyGraph.Node("subject-1", "c", "shipping", "发货", null,
            List.of("海外仓发运"), null, null, null)), List.of(),
            List.of(new OntologyGraph.MetricTag("subject-1", "metric-1", "c")));
        var ctx = new ToolExecutionContext("svc", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of("查看海外仓的情况")), List.of(), List.of(metric()), List.of(), null, graph);
        assertThat(((SemanticCatalog) executor.execute(ctx)).metrics()).hasSize(1);
        assertThat(graph.search(List.of("仓"), id -> false, 10).concepts()).isEmpty();
    }

    @Test
    void shortCompoundsNeedThreeOrderedCharactersAndCanOmitOneInternalCharacter() {
        var metric = searchMetric("x", "设备运行时长", null);
        assertThat(SemanticMetricSearch.search(List.of(metric), List.of("查看设备故障"), 10))
            .isEmpty();
        assertThat(SemanticMetricSearch.search(List.of(searchMetric("x", "库存周转率", null)), List.of("库存转率"), 10))
            .hasSize(1);
        assertThat(SemanticMetricSearch.search(List.of(searchMetric("x", "线上订单", null)), List.of("线下订单"), 10))
            .isEmpty();
    }

    @Test
    void delimitedCodePrefixesMatchWithoutSplittingIdentifiers() {
        var metrics = List.of(searchMetric("plant_L10_total", "Ten", null), searchMetric("plant_L1_total", "One", null));
        assertThat(SemanticMetricSearch.search(metrics, List.of("plant_"), 10)).hasSize(2);
        assertThat(SemanticMetricSearch.search(metrics, List.of("plant_l1_"), 10))
            .extracting(SemanticCatalog.SemanticMetric::code).containsExactly("plant_L1_total");
        assertThat(SemanticMetricSearch.search(metrics, List.of("plant_l1"), 10)).isEmpty();
    }

    @Test
    void onlyCompetingReferencesForTheSameWordGiveTheCodePriority() {
        var alias = new McpServiceSnapshot.MetricDraft("a", "subject-1", "ds", "a", "Summary", null,
            List.of("processed", "approved"), null, null, null, null, List.of(), null, List.of(), 10, 20, 1);
        var metrics = List.of(searchMetric("processed", "Processed quantity", null), alias);
        for (var terms : List.of(List.of("approved", "processed"), List.of("PROCESSED", "APPROVED"))) {
            assertThat(SemanticMetricSearch.search(metrics, terms, 10))
                .extracting(SemanticCatalog.SemanticMetric::code).containsExactly("a", "processed");
        }
        assertThat(SemanticMetricSearch.search(metrics, List.of("processed"), 10))
            .extracting(SemanticCatalog.SemanticMetric::code).containsExactly("processed", "a");
    }

    @Test
    void definitionsRequireMatchingPolarityAndCompleteExcludedItems() {
        var excluded = new OntologyGraph.Node("subject-1", "shipping", "shipping", "配送成本",
            "按出库单汇总，不包含包装费或保价费。", List.of(), null, null, null);
        var included = new OntologyGraph.Node("subject-1", "total", "total", "综合成本",
            "包含包装费和保价费。", List.of(), null, null, null);
        for (String input : List.of("不含保价费", "今年无需保价费的占比", "不用包装费就能发货吗")) {
            assertThat(OntologyGraph.match(excluded, List.of(input)).reason()).isEqualTo("CONCEPT_DEFINITION");
            assertThat(OntologyGraph.match(included, List.of(input)).level()).isEqualTo(OntologyGraph.Match.CONTEXT);
        }
        for (String input : List.of("包含保价费", "保价费", "不用保价费率", "不含包装", "不能不含包装费", "费")) {
            assertThat(OntologyGraph.match(excluded, List.of(input)).level()).isEqualTo(OntologyGraph.Match.CONTEXT);
        }
        assertThat(OntologyGraph.match(included, List.of("保价费")).reason()).isEqualTo("CONCEPT_DEFINITION");
    }

    @Test
    void definitionEvidenceIsWeakDeduplicatedAndScopedToVisibleTags() {
        var concept = new OntologyGraph.Node("subject-1", "active", "active", "在岗人员",
            "统计在岗人员的实际出勤人数，不包括实习生、外派人员。", List.of("职工"), null, null, null);
        var tag = new OntologyGraph.MetricTag("subject-1", "id-a", "active");
        var graph = new OntologyGraph(List.of(concept), List.of(), List.of(tag, tag,
            new OntologyGraph.MetricTag("subject-2", "id-b", "active")));
        var metrics = List.of(searchMetric("a", "Headcount", null), searchMetric("b", "Count", null),
            searchMetric("z", "不含实习生", null), searchMetric("y", "每月不含实习生人数", null));
        var hits = SemanticMetricSearch.search(metrics, graph, List.of("不含实习生", "不含实习生"), 20, false);
        assertThat(hits).extracting(SemanticCatalog.SemanticMetric::code).containsExactly("z", "y", "a");
        assertThat(hits.getLast().matchReasons()).containsExactly("CONCEPT_DEFINITION");
        assertThat(SemanticMetricSearch.search(metrics, graph, List.of("不含外派人员", "职工"), 20, false))
            .singleElement().satisfies(hit -> assertThat(hit.matchReasons()).containsExactly("CONCEPT_SYNONYM"));
        assertThat(SemanticMetricSearch.search(metrics, graph.select(id -> false, 50), List.of("不含外派人员"), 20, false))
            .isEmpty();
        assertThat(SemanticMetricSearch.search(metrics, graph, List.of("在岗人员"), 20, false))
            .singleElement().satisfies(hit -> assertThat(hit.matchReasons()).containsExactly("CONCEPT_NAME"));
        assertThat(SemanticMetricSearch.search(metrics, graph, List.of("出勤人数"), 20, false))
            .singleElement().satisfies(hit -> assertThat(hit.matchReasons()).containsExactly("CONCEPT_DEFINITION"));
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

    @Test
    @DisplayName("paginates metrics with default limit 10 and reports pagination totals")
    void paginatesMetricsAndReportsMetadata() {
        var metrics = java.util.stream.IntStream.range(0, 15)
            .mapToObj(i -> searchMetric("m%02d".formatted(i), "Daily output %02d".formatted(i), null))
            .toList();

        var firstPageCtx = new ToolExecutionContext(
            "svc-1", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(), List.of(), metrics);
        var firstPage = (SemanticCatalog) executor.execute(firstPageCtx);
        assertThat(firstPage.metrics()).extracting(SemanticCatalog.SemanticMetric::code)
            .containsExactly("m00", "m01", "m02", "m03", "m04", "m05", "m06", "m07", "m08", "m09");
        assertThat(firstPage.totalMetrics()).isEqualTo(15);
        assertThat(firstPage.offset()).isEqualTo(0);
        assertThat(firstPage.hasMore()).isTrue();
        assertThat(firstPage.totalRelations()).isEqualTo(0);

        String json = com.dati.common.JsonUtils.toJson(firstPage);
        assertThat(json).contains("\"total_metrics\":15", "\"offset\":0", "\"has_more\":true", "\"total_relations\":0");
        assertThat(com.dati.common.JsonUtils.toJson(new SemanticCatalog(List.of())))
            .doesNotContain("total_metrics", "offset", "has_more", "total_relations");

        var secondPageCtx = new ToolExecutionContext(
            "svc-1", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of(), 10, 10), List.of(), metrics);
        var secondPage = (SemanticCatalog) executor.execute(secondPageCtx);
        assertThat(secondPage.metrics()).extracting(SemanticCatalog.SemanticMetric::code)
            .containsExactly("m10", "m11", "m12", "m13", "m14");
        assertThat(secondPage.totalMetrics()).isEqualTo(15);
        assertThat(secondPage.offset()).isEqualTo(10);
        assertThat(secondPage.hasMore()).isFalse();

        var pastEndCtx = new ToolExecutionContext(
            "svc-1", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of(), 10, 25), List.of(), metrics);
        var pastEnd = (SemanticCatalog) executor.execute(pastEndCtx);
        assertThat(pastEnd.metrics()).isEmpty();
        assertThat(pastEnd.totalMetrics()).isEqualTo(15);
        assertThat(pastEnd.offset()).isEqualTo(25);
        assertThat(pastEnd.hasMore()).isFalse();

        var keywordPageCtx = new ToolExecutionContext(
            "svc-1", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of("output"), 4, 4), List.of(), metrics);
        var keywordPage = (SemanticCatalog) executor.execute(keywordPageCtx);
        assertThat(keywordPage.metrics()).extracting(SemanticCatalog.SemanticMetric::code)
            .containsExactly("m04", "m05", "m06", "m07");
        assertThat(keywordPage.totalMetrics()).isEqualTo(15);
        assertThat(keywordPage.offset()).isEqualTo(4);
        assertThat(keywordPage.hasMore()).isTrue();
    }

    @Test
    @DisplayName("ranks relations by keyword match, both endpoints, fact-only, then dim-only and caps at 15")
    void ranksAndCapsRelations() {
        var unrelated = relation("audit_log", "actor_id", "users", "id");
        var dimOnly = relation("shipments", "org_id", "orgs", "id");
        var factOnly = relation("work_orders", "station_id", "stations", "id");
        var bothEndpoints = relation("work_orders", "org_id", "orgs", "id");
        var keywordMatch = relation("quality_logs", "line_id", "lines", "id");

        var allRelations = new ArrayList<TableRelationDraft>();
        allRelations.add(unrelated);
        allRelations.add(dimOnly);
        allRelations.add(factOnly);
        allRelations.add(bothEndpoints);
        allRelations.add(keywordMatch);
        for (int i = 0; i < 16; i++) {
            allRelations.add(relation("extra_" + i, "org_id", "orgs", "id"));
        }

        TableInfoPO workOrders = new TableInfoPO();
        workOrders.setId("t-work_orders");
        workOrders.setDataSourceId("ds-1");
        workOrders.setSchema("public");
        workOrders.setName("work_orders");
        workOrders.setAliases(List.of("quality"));

        TableInfoPO orgs = new TableInfoPO();
        orgs.setId("t-orgs");
        orgs.setDataSourceId("ds-1");
        orgs.setSchema("public");
        orgs.setName("orgs");
        orgs.setDescription("quality hub dimension");

        when(tableInfoDAO.findAllById(anyCollection())).thenReturn(List.of(workOrders, orgs));
        when(columnInfoDAO.findByTableIdIn(anyCollection())).thenReturn(List.of());

        var ctx = new ToolExecutionContext(
            "svc-1", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of("quality")), List.of(), List.of(metric()), allRelations);
        var result = (SemanticCatalog) executor.execute(ctx);

        assertThat(result.totalRelations()).isEqualTo(20);
        assertThat(result.relations()).hasSize(SearchSemanticsExecutor.MAX_RELATIONS);
        assertThat(result.relations().subList(0, 4))
            .containsExactly(keywordMatch, bothEndpoints, factOnly, dimOnly);
        assertThat(result.relations().get(4).factTableName()).isEqualTo("extra_0");
        assertThat(result.relations().get(14).factTableName()).isEqualTo("extra_10");

        var emptyCtx = new ToolExecutionContext(
            "svc-1", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(), List.of(), List.of(metric()), allRelations);
        var emptyResult = (SemanticCatalog) executor.execute(emptyCtx);
        assertThat(emptyResult.totalRelations()).isEqualTo(21);
        assertThat(emptyResult.relations()).hasSize(SearchSemanticsExecutor.MAX_RELATIONS);
        assertThat(emptyResult.relations().getFirst()).isEqualTo(unrelated);
    }

    @Test
    @DisplayName("filters ontology tags to returned metrics, omits unrelated context concepts, and ranks tagged concepts")
    void filtersOntologyToVisibleMetricsAndExcludesUnrelatedContext() {
        var m1 = searchMetric("m1", "Yield alpha", null);
        var m2 = searchMetric("m2", "Yield beta", null);
        var m3 = searchMetric("m3", "Other gamma", null);

        var exact = new OntologyGraph.Node("subject-1", "c-exact", "yield", "Yield", null, List.of(), null, null, null);
        var taggedVisible = new OntologyGraph.Node("subject-1", "c-vis", "line", "Production Line", null, List.of(), null, null, null);
        var taggedHidden = new OntologyGraph.Node("subject-1", "c-hid", "shift", "Shift Calendar", null, List.of(), null, null, null);
        var unrelated = new OntologyGraph.Node("subject-1", "c-unrel", "bin", "Warehouse Bin", null, List.of(), null, null, null);
        var foreignSameMetricId = new OntologyGraph.Node("subject-2", "c-foreign", "plant", "Foreign Plant", null, List.of(), null, null, null);

        var edgeKept = new OntologyGraph.Edge("subject-1", "e1", "c-exact", "c-vis", "measured_on", null, null, null);
        var edgeDropped = new OntologyGraph.Edge("subject-1", "e2", "c-exact", "c-unrel", "stored_in", null, null, null);

        var graph = new OntologyGraph(
            List.of(unrelated, taggedHidden, taggedVisible, exact, foreignSameMetricId),
            List.of(edgeKept, edgeDropped),
            List.of(
                new OntologyGraph.MetricTag("subject-1", "id-m1", "c-vis"),
                new OntologyGraph.MetricTag("subject-2", "id-m1", "c-foreign"),
                new OntologyGraph.MetricTag("subject-1", "id-m2", "c-hid"),
                new OntologyGraph.MetricTag("subject-1", "id-m3", "c-unrel")));

        var pagedCtx = new ToolExecutionContext(
            "svc-1", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of("yield"), 1, 0), List.of(), List.of(m1, m2, m3), List.of(), null, graph);
        var pagedResult = (SemanticCatalog) executor.execute(pagedCtx);

        assertThat(pagedResult.metrics()).extracting(SemanticCatalog.SemanticMetric::code).containsExactly("m1");
        assertThat(pagedResult.ontology().concepts()).extracting(OntologyGraph.Node::id)
            .containsExactly("c-exact", "c-vis");
        assertThat(pagedResult.ontology().metricTags())
            .containsExactly(new OntologyGraph.MetricTag("subject-1", "id-m1", "c-vis"));
        assertThat(pagedResult.ontology().relations()).containsExactly(edgeKept);

        var manyNodes = new ArrayList<OntologyGraph.Node>();
        for (int i = 0; i < 18; i++) {
            manyNodes.add(new OntologyGraph.Node("subject-1", "n-" + i, "code_" + i, "Concept " + i, null, List.of(), null, null, null));
        }
        manyNodes.add(taggedVisible);
        manyNodes.add(exact);
        manyNodes.add(foreignSameMetricId);
        var emptyGraph = new OntologyGraph(manyNodes, List.of(),
            List.of(
                new OntologyGraph.MetricTag("subject-1", "id-m1", "c-vis"),
                new OntologyGraph.MetricTag("subject-2", "id-m1", "c-foreign")));
        var emptyCtx = new ToolExecutionContext(
            "svc-1", McpToolType.SEARCH_SEMANTICS, new ToolConfig.SearchSemanticsConfig(),
            new SearchSemanticsArgs(List.of(), 1, 0), List.of(), List.of(m1, m2), List.of(), null, emptyGraph);
        var emptyResult = (SemanticCatalog) executor.execute(emptyCtx);

        assertThat(emptyResult.ontology().concepts()).hasSize(SearchSemanticsExecutor.MAX_ONTOLOGY_CONCEPTS);
        assertThat(emptyResult.ontology().concepts().getFirst().id()).isEqualTo("c-vis");
        assertThat(emptyResult.ontology().concepts()).extracting(OntologyGraph.Node::id).doesNotContain("c-foreign");
        assertThat(emptyResult.ontology().metricTags())
            .containsExactly(new OntologyGraph.MetricTag("subject-1", "id-m1", "c-vis"));
    }

    private static TableRelationDraft relation(String factTable, String factCol, String dimTable, String dimCol) {
        return new TableRelationDraft(
            "subject-1", "t-" + factTable, "ds-1", "public", factTable, factCol,
            "t-" + dimTable, "ds-1", "public", dimTable, dimCol, "MANY_TO_ONE", "owner", 1);
    }

}
