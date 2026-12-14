package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.TableRelationDraft;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.param.InspectMetricArgs;
import com.dati.mcp.domain.model.param.QueryMetricArgs;
import com.dati.mcp.server.pojo.MetricInspection;
import com.dati.semantic.domain.model.ConceptRelation.Cardinality;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.OntologyGraph;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class MetricJoinPlannerTest {
    static final List<String> TABLES = List.of("sales", "dimproduct", "subcategory", "category");
    static final List<TableRelationDraft> RELATIONS = List.of(
        link("r1", "sales", "dimproduct", "product_id", "MANY_TO_ONE", true),
        link("r2", "dimproduct", "subcategory", "sub_id", "MANY_TO_ONE", true),
        link("r3", "subcategory", "category", "category_id", "MANY_TO_ONE", true));

    static TableRelationDraft link(String id, String from, String to, String column, String cardinality, boolean unique) {
        return new TableRelationDraft("s", from, "ds-1", "public", from, column, to, "ds-1", "public", to,
            "id", cardinality, null, 1, id, false, unique);
    }

    static MetricDraft sales(String permission) {
        return new MetricDraft("sales_amount", "s", "ds-1", "sales_amount", "Sales", null, List.of(), null,
            null, null, null, List.of("product", "sub", "category"), List.of(
                new MetricDimension("product", "public", "dimproduct", "label", null),
                new MetricDimension("sub", "public", "subcategory", "label", null),
                new MetricDimension("category", "public", "category", "label", null)),
            "SUM(f.amount)", null, null, permission, "public", "sales", null, List.of(), 30, 1000, 1);
    }

    static List<McpServiceDataScope> scopes() {
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId("s");
        scope.setResolvedTables(TABLES.stream().map(t -> new McpResolvedTable("ds-1", "public", t)).toList());
        return List.of(scope);
    }

    static OntologyGraph graph(List<TableRelationDraft> relations) {
        var nodes = relations.stream().flatMap(r -> Stream.of(r.factTableId(), r.dimensionTableId())).distinct()
            .map(t -> new OntologyGraph.Node("s", "c-" + t, t, t, null, List.of(), t, "id", null)).toList();
        var edges = relations.stream().map(r -> new OntologyGraph.Edge("s", "e-" + r.tableRelationId(),
            "c-" + r.factTableId(), "c-" + r.dimensionTableId(), "via " + r.tableRelationId(),
            Cardinality.MANY_TO_ONE, null, r.tableRelationId())).toList();
        return new OntologyGraph(nodes, edges, List.of(new OntologyGraph.MetricTag("s", "sales_amount", "c-sales")));
    }

    static ToolExecutionContext query(String permission, List<String> groups, Map<String, Object> filters,
                                      List<TableRelationDraft> relations) {
        return new ToolExecutionContext("svc", McpToolType.QUERY_METRIC, null,
            new QueryMetricArgs("sales_amount", filters, groups), scopes(), List.of(sales(permission)),
            relations, null, graph(relations));
    }

    private MetricInspection inspect(List<TableRelationDraft> relations, OntologyGraph graph) {
        return (MetricInspection) new InspectMetricExecutor(mock(MetricTrendTime.class)).execute(
            new ToolExecutionContext("svc", McpToolType.INSPECT_METRIC, null, new InspectMetricArgs("sales_amount"),
                scopes(), List.of(sales(null)), relations, null, graph));
    }

    @Test
    void inspectOffersOneTwoAndThreeHopDimensions() {
        var result = inspect(RELATIONS, graph(RELATIONS));
        assertThat(result.groupableDimensions()).containsExactly("product", "sub", "category");
        assertThat(result.joinPaths()).hasSize(3);
        assertThat(result.joinPaths()).extracting(p -> p.steps().size()).containsExactly(1, 2, 3);
        assertThat(result.joinPaths().getFirst().steps().getFirst().relationName()).isEqualTo("via r1");
        assertThat(result.joinPaths().getLast().steps()).extracting(MetricInspection.JoinStep::relationName)
            .containsExactly("via r1", "via r2", "via r3");
        assertThat(result.joinRejections()).isEmpty();
    }

    @Test
    void missingMandatoryMappingNeverOffersAnExecutableExampleOrSendsSql() {
        var invalid = sales("unmapped");
        var inspection = (MetricInspection) new InspectMetricExecutor(mock(MetricTrendTime.class)).execute(
            new ToolExecutionContext("svc", McpToolType.INSPECT_METRIC, null, new InspectMetricArgs("sales_amount"),
                scopes(), List.of(invalid), RELATIONS, null, graph(RELATIONS)));
        assertThat(inspection.example()).isNull();
        var sql = mock(ParameterizedSqlExecutor.class);
        var query = new QueryMetricExecutor(sql, null, null, null);
        assertThatThrownBy(() -> query.execute(query("unmapped", List.of(), Map.of(), RELATIONS)))
            .isInstanceOf(ToolExecuteException.class);
        verifyNoInteractions(sql);
    }

    @Test
    void handlesReverseEdgesDeduplicatesPhysicalPathsAndRejectsConflicts() {
        var rows = new ArrayList<>(RELATIONS);
        rows.set(1, new TableRelationDraft("s", "subcategory", "ds-1", "public", "subcategory", "id",
            "dimproduct", "ds-1", "public", "dimproduct", "sub_id", "ONE_TO_MANY", null, 1, "r2", true, false));
        var graph = graph(RELATIONS);
        assertThat(inspect(rows, graph).joinRejections()).isEmpty();
        var edges = new ArrayList<>(graph.relations());
        edges.add(new OntologyGraph.Edge("s", "e-duplicate", "c-subcategory", "c-dimproduct",
            "reverse", Cardinality.ONE_TO_MANY, null, "r2"));
        assertThat(inspect(rows, new OntologyGraph(graph.concepts(), edges, graph.metricTags())).joinPaths()).hasSize(3);
        assertThat(inspect(rows, graph(rows)).joinRejections()).extracting(r -> r.code().name())
            .containsOnly("CARDINALITY_CONFLICT");
    }

    @Test
    void scopeSourceAndSubjectAreRequiredAtEveryHop() {
        var scope = scopes();
        scope.getFirst().setResolvedTables(scope.getFirst().getResolvedTables().stream()
            .filter(t -> !t.tableName().equals("subcategory")).toList());
        var planner = new MetricJoinPlanner(sales("category"), RELATIONS, graph(RELATIONS),
            MetricJoinPlanner.scope(sales("category"), scope));
        assertThat(planner.permissionBinding()).isEmpty();
        assertThat(planner.inspect().joinRejections()).allSatisfy(r -> {
            assertThat(r.code().name()).isEqualTo("OUT_OF_SCOPE");
            assertThat(r.candidates()).isEmpty();
            assertThat(r.message()).doesNotContain("sub_id", "subcategory");
        });
        var rows = new ArrayList<>(RELATIONS);
        for (String changed : List.of("subject", "source", "schema", "binding")) {
            rows.set(1, new TableRelationDraft(changed.equals("subject") ? "other" : "s", "dimproduct",
                changed.equals("source") ? "other" : "ds-1", changed.equals("schema") ? "other" : "public",
                "dimproduct", "sub_id", "subcategory", "ds-1", "public", "subcategory", "id",
                "MANY_TO_ONE", null, 1, changed.equals("binding") ? "other" : "r2", false, true));
            assertThat(inspect(rows, graph(RELATIONS)).groupableDimensions()).containsExactly("product");
        }
    }

    @Test
    void refusesUnsafeDirectJoinInsteadOfBypassingIt() {
        var rows = new ArrayList<>(RELATIONS);
        rows.add(link("direct", "sales", "category", "alternate", "ONE_TO_MANY", true));
        assertThat(inspect(rows, graph(rows)).joinRejections()).singleElement()
            .satisfies(r -> assertThat(r.code().name()).isEqualTo("FAN_OUT"));
    }

    @Test
    void boundedSearchRejectsFourHopsAndExhaustedBudgets() {
        var rows = new ArrayList<>(RELATIONS);
        rows.removeLast();
        rows.add(link("r3", "subcategory", "extra", "extra_id", "MANY_TO_ONE", true));
        rows.add(link("r4", "extra", "category", "category_id", "MANY_TO_ONE", true));
        rows.add(link("cycle", "subcategory", "subcategory", "parent_id", "MANY_TO_ONE", true));
        var scope = new java.util.HashSet<>(scopes().getFirst().getResolvedTables());
        scope.add(new McpResolvedTable("ds-1", "public", "extra"));
        var mapping = sales(null).dimensionMappings().getLast();
        assertThat(new MetricJoinPlanner(sales(null), rows, graph(rows), scope).resolve(mapping)
            .rejection().code().name()).isEqualTo("MISSING_PATH");
        var graph = graph(RELATIONS);
        var edges = new ArrayList<>(graph.relations());
        for (int i = 0; i < 1000; i++) {
            edges.add(new OntologyGraph.Edge("s", "z" + i, "c-subcategory", "c-category",
                "alias", Cardinality.MANY_TO_ONE, null, "r3"));
        }
        var crowded = new OntologyGraph(graph.concepts(), edges, graph.metricTags());
        assertThat(new MetricJoinPlanner(sales(null), RELATIONS, crowded, scope).resolve(mapping)
            .rejection().code().name()).isEqualTo("SEARCH_LIMIT");
    }

    @Test
    void identicalCoordinatesWithDifferentPhysicalIdsCannotDisambiguateAConcept() {
        var rows = new ArrayList<>(RELATIONS);
        rows.add(new TableRelationDraft("s", "other-id", "ds-1", "public", "dimproduct", "sub_id",
            "subcategory", "ds-1", "public", "subcategory", "id", "MANY_TO_ONE", null, 1, "r5", false, true));
        assertThat(inspect(rows, graph(rows)).groupableDimensions()).doesNotContain("category");
    }

    @Test
    void competingShorterPathIsNotPreferredAndNeverExecutes() {
        var competing = new ArrayList<>(RELATIONS);
        competing.add(link("r4", "dimproduct", "category", "alternate", "MANY_TO_ONE", true));
        var result = inspect(competing, graph(competing));
        assertThat(result.joinRejections()).singleElement().satisfies(rejection -> {
            assertThat(rejection.code().name()).isEqualTo("AMBIGUOUS_PATH");
            assertThat(rejection.candidates()).hasSize(2);
        });
        assertThat(result.groupableDimensions()).doesNotContain("category");
        assertThat(result.filterableFields()).doesNotContain("category");
        assertThat(result.example().arguments().toString()).doesNotContain("category");
        var sql = mock(ParameterizedSqlExecutor.class);
        var executor = new QueryMetricExecutor(sql, null, null, null);
        assertThatThrownBy(() -> executor.execute(query(null, List.of("category"), Map.of(), competing)))
            .isInstanceOf(ToolExecuteException.class);
        verifyNoInteractions(sql);
    }

    @Test
    void unsafeOrMissingKeyEvidenceIsRejected() {
        for (String reason : List.of("FAN_OUT", "UNPROVEN_UNIQUENESS", "UNKNOWN_CARDINALITY", "INVALID_JOIN_COLUMN")) {
            var rows = new ArrayList<>(RELATIONS);
            rows.set(2, link("r3", "subcategory", "category", reason.equals("INVALID_JOIN_COLUMN") ? "bad key" : "category_id",
                switch (reason) {
                    case "FAN_OUT" -> "ONE_TO_MANY";
                    case "UNKNOWN_CARDINALITY" -> null;
                    default -> "MANY_TO_ONE";
                }, !reason.equals("UNPROVEN_UNIQUENESS")));
            assertThat(inspect(rows, graph(rows)).joinRejections()).singleElement().satisfies(rejection -> {
                assertThat(rejection.code().name()).isEqualTo(reason);
                assertThat(rejection.failedStep()).isEqualTo(3);
            });
        }
    }
}
