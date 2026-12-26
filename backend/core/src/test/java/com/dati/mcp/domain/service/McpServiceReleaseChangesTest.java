package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpChangeAction;
import com.dati.mcp.domain.model.McpChangeObjectType;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceReleaseSummary;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.service.McpServiceReleaseChanges.DetectedChange;
import com.dati.mcp.domain.service.McpServiceReleaseChanges.ScopeTableChange;
import com.dati.semantic.domain.model.ConceptRelation;
import com.dati.semantic.domain.model.FirstPassDedup;
import com.dati.semantic.domain.model.OntologyGraph;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("McpServiceReleaseChanges unit tests")
class McpServiceReleaseChangesTest {

    private static final String SERVICE = "svc-1";

    @Test
    @DisplayName("Basic info is reported as added, modified and deleted")
    void detectsBasicInfoAddModifyDelete() {
        McpServiceSnapshot.SnapshotContent withInfo = content();
        withInfo.setServiceInfo(info("Service A", "desc", "svc"));

        var added = McpServiceReleaseChanges.detect(null, withInfo);
        assertSingle(added, McpChangeObjectType.BASIC_INFO, McpChangeAction.ADDED);

        McpServiceSnapshot.SnapshotContent renamed = content();
        renamed.setServiceInfo(info("Service B", "desc", "svc"));
        assertSingle(McpServiceReleaseChanges.detect(withInfo, renamed),
            McpChangeObjectType.BASIC_INFO, McpChangeAction.MODIFIED);

        McpServiceSnapshot.SnapshotContent withoutInfo = content();
        assertSingle(McpServiceReleaseChanges.detect(withInfo, withoutInfo),
            McpChangeObjectType.BASIC_INFO, McpChangeAction.DELETED);
    }

    @Test
    @DisplayName("Blank and absent service descriptions compare equal")
    void blankDescriptionIsNoChange() {
        McpServiceSnapshot.SnapshotContent before = content();
        before.setServiceInfo(info("Service A", null, "svc"));
        McpServiceSnapshot.SnapshotContent after = content();
        after.setServiceInfo(info("Service A", "   ", "svc"));

        assertThat(McpServiceReleaseChanges.detect(before, after)).isEmpty();
    }

    @Test
    @DisplayName("Whole data scope add and remove are one change; changed access mode skips table rows")
    void detectsWholeScopeAndSkipsTablesWhenAccessModeChanges() {
        McpServiceSnapshot.SnapshotContent scope = content();
        scope.setDataScopes(List.of(scope(McpDataScopeType.DATA_SOURCE, "ds-1",
            McpDataScopeAccessMode.IMPORTED_TABLES, List.of(), List.of(table("ds-1", "public", "orders")))));

        var added = McpServiceReleaseChanges.detect(null, scope);
        assertSingle(added, McpChangeObjectType.DATA_SCOPE, McpChangeAction.ADDED);

        var removed = McpServiceReleaseChanges.detect(scope, content());
        assertSingle(removed, McpChangeObjectType.DATA_SCOPE, McpChangeAction.DELETED);

        McpServiceSnapshot.SnapshotContent schemaScope = content();
        schemaScope.setDataScopes(List.of(scope(McpDataScopeType.DATA_SOURCE, "ds-1",
            McpDataScopeAccessMode.SCHEMA_SCOPE, List.of("public"), List.of())));
        var modified = McpServiceReleaseChanges.detect(scope, schemaScope);
        assertSingle(modified, McpChangeObjectType.DATA_SCOPE, McpChangeAction.MODIFIED);
    }

    @Test
    @DisplayName("Table add and remove inside an existing scope are separate rows")
    void detectsTableRowsInsideExistingScope() {
        McpServiceSnapshot.SnapshotContent before = content();
        before.setDataScopes(List.of(scope(McpDataScopeType.SUBJECT, "sub-1",
            McpDataScopeAccessMode.IMPORTED_TABLES, List.of(),
            List.of(table("ds-1", "public", "orders"), table("ds-1", "public", "customers")))));
        McpServiceSnapshot.SnapshotContent after = content();
        after.setDataScopes(List.of(scope(McpDataScopeType.SUBJECT, "sub-1",
            McpDataScopeAccessMode.IMPORTED_TABLES, List.of(),
            List.of(table("ds-1", "public", "customers"), table("ds-1", "public", "shipments")))));

        var changes = McpServiceReleaseChanges.detect(before, after);

        assertThat(changes).hasSize(2);
        assertThat(changes).allMatch(change -> change.objectType() == McpChangeObjectType.DATA_SCOPE);
        DetectedChange added = changes.stream().filter(change -> change.action() == McpChangeAction.ADDED).findFirst().orElseThrow();
        assertThat(added.after()).isEqualTo(new ScopeTableChange(McpDataScopeType.SUBJECT, "sub-1",
            table("ds-1", "public", "shipments")));
        DetectedChange removed = changes.stream().filter(change -> change.action() == McpChangeAction.DELETED).findFirst().orElseThrow();
        assertThat(removed.before()).isEqualTo(new ScopeTableChange(McpDataScopeType.SUBJECT, "sub-1",
            table("ds-1", "public", "orders")));
    }

    @Test
    @DisplayName("Prebuilt and custom tools report add, modify and delete")
    void detectsToolChanges() {
        ToolConfig.SearchMetadataConfig defaultConfig = new ToolConfig.SearchMetadataConfig();
        ToolConfig.SearchMetadataConfig slowerConfig = new ToolConfig.SearchMetadataConfig();
        slowerConfig.setTimeout(60);
        McpServiceSnapshot.PrebuiltToolDraft search = new McpServiceSnapshot.PrebuiltToolDraft(
            SERVICE, McpToolType.SEARCH_METADATA, true, defaultConfig);
        McpServiceSnapshot.PrebuiltToolDraft slower = new McpServiceSnapshot.PrebuiltToolDraft(
            SERVICE, McpToolType.SEARCH_METADATA, true, slowerConfig);
        McpServiceSnapshot.PrebuiltToolDraft list = new McpServiceSnapshot.PrebuiltToolDraft(
            SERVICE, McpToolType.LIST_TABLES, true, null);
        McpServiceSnapshot.CustomToolDraft customBefore = new McpServiceSnapshot.CustomToolDraft(
            SERVICE, "custom_a", McpToolType.PARAMETERIZED_SQL, "Title", "Before", true, null);
        McpServiceSnapshot.CustomToolDraft customAfter = new McpServiceSnapshot.CustomToolDraft(
            SERVICE, "custom_a", McpToolType.PARAMETERIZED_SQL, "Title", "After", true, null);
        McpServiceSnapshot.CustomToolDraft customNew = new McpServiceSnapshot.CustomToolDraft(
            SERVICE, "custom_b", McpToolType.PARAMETERIZED_SQL, "New", "New", true, null);

        McpServiceSnapshot.SnapshotContent before = content();
        before.setPrebuiltTools(List.of(search));
        before.setCustomTools(List.of(customBefore));
        McpServiceSnapshot.SnapshotContent after = content();
        after.setPrebuiltTools(List.of(slower, list));
        after.setCustomTools(List.of(customAfter, customNew));

        var changes = McpServiceReleaseChanges.detect(before, after);

        assertThat(changes).extracting(DetectedChange::objectType).containsOnly(McpChangeObjectType.TOOL);
        assertThat(hasToolChange(changes, McpChangeAction.MODIFIED, search, slower)).isTrue();
        assertThat(hasToolChange(changes, McpChangeAction.ADDED, null, list)).isTrue();
        assertThat(hasToolChange(changes, McpChangeAction.MODIFIED, customBefore, customAfter)).isTrue();
        assertThat(hasToolChange(changes, McpChangeAction.ADDED, null, customNew)).isTrue();

        var removed = McpServiceReleaseChanges.detect(after, content());
        assertThat(hasToolChange(removed, McpChangeAction.DELETED, slower, null)).isTrue();
        assertThat(hasToolChange(removed, McpChangeAction.DELETED, customAfter, null)).isTrue();
    }

    private static boolean hasToolChange(List<DetectedChange> changes, McpChangeAction action, Object before, Object after) {
        return changes.stream().anyMatch(change -> change.objectType() == McpChangeObjectType.TOOL
            && change.action() == action && java.util.Objects.equals(change.before(), before)
            && java.util.Objects.equals(change.after(), after));
    }

    @Test
    @DisplayName("Prompts report add, modify and delete")
    void detectsPromptChanges() {
        McpServiceSnapshot.PromptDraft p1 = new McpServiceSnapshot.PromptDraft(SERVICE, "p1", "d", true, "hello", List.of());
        McpServiceSnapshot.PromptDraft p1Changed = new McpServiceSnapshot.PromptDraft(SERVICE, "p1", "d", true, "hello world", List.of());
        McpServiceSnapshot.PromptDraft p2 = new McpServiceSnapshot.PromptDraft(SERVICE, "p2", "d", true, "bye", List.of());
        McpServiceSnapshot.SnapshotContent before = content();
        before.setPrompts(List.of(p1));
        McpServiceSnapshot.SnapshotContent after = content();
        after.setPrompts(List.of(p1Changed, p2));

        var changes = McpServiceReleaseChanges.detect(before, after);

        assertThat(changes).extracting(DetectedChange::objectType).containsOnly(McpChangeObjectType.PROMPT);
        assertThat(changes).anyMatch(c -> c.action() == McpChangeAction.MODIFIED && c.before().equals(p1) && c.after().equals(p1Changed));
        assertThat(changes).anyMatch(c -> c.action() == McpChangeAction.ADDED && c.after().equals(p2));
        var removed = McpServiceReleaseChanges.detect(after, content());
        assertThat(removed).filteredOn(c -> c.action() == McpChangeAction.DELETED).hasSize(2);
    }

    @Test
    @DisplayName("A metric numerator expression change is detected; add and delete are separate rows")
    void detectsMetricChangesIncludingNumeratorOnly() {
        McpServiceSnapshot.MetricDraft base = metric("m1", "fpy", "SUM(pass)", "SUM(total)", "plant");
        McpServiceSnapshot.MetricDraft numeratorChanged = metric("m1", "fpy", "SUM(pass_excluding_rework)", "SUM(total)", "plant");
        McpServiceSnapshot.MetricDraft extra = metric("m2", "scrap", "SUM(scrap)", "SUM(total)", null);
        McpServiceSnapshot.MetricDraft removed = metric("m3", "downtime", null, null, null);
        McpServiceSnapshot.SnapshotContent before = content();
        before.setMetrics(List.of(base, removed));
        McpServiceSnapshot.SnapshotContent after = content();
        after.setMetrics(List.of(numeratorChanged, extra));

        var changes = McpServiceReleaseChanges.detect(before, after);

        assertThat(changes).extracting(DetectedChange::objectType).containsOnly(McpChangeObjectType.METRIC);
        assertThat(changes).anyMatch(c -> c.action() == McpChangeAction.MODIFIED && c.before().equals(base)
            && c.after().equals(numeratorChanged));
        assertThat(changes).anyMatch(c -> c.action() == McpChangeAction.ADDED && c.after().equals(extra));
        assertThat(changes).anyMatch(c -> c.action() == McpChangeAction.DELETED && c.before().equals(removed));
        assertThat(McpServiceReleaseChanges.detect(content(), after))
            .filteredOn(c -> c.action() == McpChangeAction.ADDED).hasSize(2);
    }

    @Test
    @DisplayName("A metric denominator expression change is detected alone")
    void detectsMetricDenominatorOnlyChange() {
        McpServiceSnapshot.MetricDraft base = metric("m1", "fpy", "SUM(pass)", "SUM(total)", "plant");
        McpServiceSnapshot.MetricDraft denominatorChanged =
            metric("m1", "fpy", "SUM(pass)", "SUM(total_excluding_rework)", "plant");
        McpServiceSnapshot.SnapshotContent before = content();
        before.setMetrics(List.of(base));
        McpServiceSnapshot.SnapshotContent after = content();
        after.setMetrics(List.of(denominatorChanged));

        var changes = McpServiceReleaseChanges.detect(before, after);

        assertSingle(changes, McpChangeObjectType.METRIC, McpChangeAction.MODIFIED);
        assertThat(changes.getFirst().before()).isEqualTo(base);
        assertThat(changes.getFirst().after()).isEqualTo(denominatorChanged);
    }

    @Test
    @DisplayName("A metric permission dimension change is detected alone")
    void detectsMetricPermissionDimensionChange() {
        McpServiceSnapshot.MetricDraft base = metric("m1", "fpy", "SUM(pass)", "SUM(total)", "plant");
        McpServiceSnapshot.MetricDraft permissionChanged = metric("m1", "fpy", "SUM(pass)", "SUM(total)", "line");
        McpServiceSnapshot.SnapshotContent before = content();
        before.setMetrics(List.of(base));
        McpServiceSnapshot.SnapshotContent after = content();
        after.setMetrics(List.of(permissionChanged));

        var changes = McpServiceReleaseChanges.detect(before, after);

        assertSingle(changes, McpChangeObjectType.METRIC, McpChangeAction.MODIFIED);
        assertThat(changes.getFirst().before()).isEqualTo(base);
        assertThat(changes.getFirst().after()).isEqualTo(permissionChanged);
    }

    @Test
    @DisplayName("A metric first-pass dedup change is detected alone")
    void detectsMetricFirstPassDedupChange() {
        McpServiceSnapshot.MetricDraft base = metricWithDedup("m1", "fpy", null);
        McpServiceSnapshot.MetricDraft deduped = metricWithDedup("m1", "fpy",
            new FirstPassDedup(List.of("work_order"), List.of("recorded_at", "id"), List.of()));
        McpServiceSnapshot.SnapshotContent before = content();
        before.setMetrics(List.of(base));
        McpServiceSnapshot.SnapshotContent after = content();
        after.setMetrics(List.of(deduped));

        var changes = McpServiceReleaseChanges.detect(before, after);

        assertSingle(changes, McpChangeObjectType.METRIC, McpChangeAction.MODIFIED);
        assertThat(changes.getFirst().before()).isEqualTo(base);
        assertThat(changes.getFirst().after()).isEqualTo(deduped);
    }

    @Test
    @DisplayName("Table relations report add, modify and delete")
    void detectsTableRelationChanges() {
        McpServiceSnapshot.TableRelationDraft r1 = relation("r1", "MANY_TO_ONE", "v1");
        McpServiceSnapshot.TableRelationDraft r1Changed = relation("r1", "ONE_TO_MANY", "v1");
        McpServiceSnapshot.TableRelationDraft r2 = relation("r2", "MANY_TO_ONE", "v1");
        McpServiceSnapshot.SnapshotContent before = content();
        before.setRelations(List.of(r1));
        McpServiceSnapshot.SnapshotContent after = content();
        after.setRelations(List.of(r1Changed, r2));

        var changes = McpServiceReleaseChanges.detect(before, after);

        assertThat(changes).extracting(DetectedChange::objectType).containsOnly(McpChangeObjectType.TABLE_RELATION);
        assertThat(changes).anyMatch(c -> c.action() == McpChangeAction.MODIFIED && c.after().equals(r1Changed));
        assertThat(changes).anyMatch(c -> c.action() == McpChangeAction.ADDED && c.after().equals(r2));
        var removed = McpServiceReleaseChanges.detect(after, content());
        assertThat(removed).filteredOn(c -> c.action() == McpChangeAction.DELETED).hasSize(2);
    }

    @Test
    @DisplayName("A concept added to the ontology is reported")
    void detectsConceptAdded() {
        OntologyGraph.Node c1 = node("c1", "station", "Station");
        OntologyGraph.Node c2 = node("c2", "line", "Line");
        McpServiceSnapshot.SnapshotContent before = content();
        before.setOntology(new OntologyGraph(List.of(c1), List.of(), List.of()));
        McpServiceSnapshot.SnapshotContent after = content();
        after.setOntology(new OntologyGraph(List.of(c1, c2), List.of(), List.of()));

        var changes = McpServiceReleaseChanges.detect(before, after);

        assertSingle(changes, McpChangeObjectType.CONCEPT, McpChangeAction.ADDED);
        assertThat(((McpServiceReleaseChanges.ConceptState) changes.getFirst().after()).node()).isEqualTo(c2);
    }

    @Test
    @DisplayName("A concept relation removed from the ontology is reported")
    void detectsConceptRelationDeleted() {
        OntologyGraph.Node c1 = node("c1", "station", "Station");
        OntologyGraph.Node c2 = node("c2", "line", "Line");
        OntologyGraph.Edge e1 = edge("e1", "c1", "c2", "belongs to");
        OntologyGraph.Edge e2 = edge("e2", "c2", "c1", "contains");
        McpServiceSnapshot.SnapshotContent before = content();
        before.setOntology(new OntologyGraph(List.of(c1, c2), List.of(e1, e2), List.of()));
        McpServiceSnapshot.SnapshotContent after = content();
        after.setOntology(new OntologyGraph(List.of(c1, c2), List.of(e1), List.of()));

        var changes = McpServiceReleaseChanges.detect(before, after);

        assertSingle(changes, McpChangeObjectType.CONCEPT_RELATION, McpChangeAction.DELETED);
        assertThat(changes.getFirst().before()).isEqualTo(e2);
    }

    @Test
    @DisplayName("Concepts and concept relations report object-level changes, including metric tag changes")
    void detectsConceptsAndConceptRelations() {
        OntologyGraph.Node c1 = node("c1", "station", "Station");
        OntologyGraph.Node c1Renamed = node("c1", "station", "Work station");
        OntologyGraph.Node c2 = node("c2", "line", "Line");
        OntologyGraph.Edge e1 = edge("e1", "c1", "c2", "belongs to");
        OntologyGraph.Edge e1Changed = edge("e1", "c1", "c2", "runs on");
        OntologyGraph.Edge e2 = edge("e2", "c2", "c1", "contains");
        McpServiceSnapshot.SnapshotContent before = content();
        before.setOntology(new OntologyGraph(List.of(c1, c2), List.of(e1),
            List.of(new OntologyGraph.MetricTag("sub-1", "m1", "c1"))));
        McpServiceSnapshot.SnapshotContent after = content();
        after.setOntology(new OntologyGraph(List.of(c1Renamed), List.of(e1Changed, e2),
            List.of(new OntologyGraph.MetricTag("sub-1", "m1", "c1"))));

        var changes = McpServiceReleaseChanges.detect(before, after);

        assertThat(changes).anyMatch(c -> c.objectType() == McpChangeObjectType.CONCEPT
            && c.action() == McpChangeAction.MODIFIED && ((McpServiceReleaseChanges.ConceptState) c.after()).node().equals(c1Renamed));
        assertThat(changes).anyMatch(c -> c.objectType() == McpChangeObjectType.CONCEPT
            && c.action() == McpChangeAction.DELETED && ((McpServiceReleaseChanges.ConceptState) c.before()).node().equals(c2));
        assertThat(changes).anyMatch(c -> c.objectType() == McpChangeObjectType.CONCEPT_RELATION
            && c.action() == McpChangeAction.MODIFIED && c.after().equals(e1Changed));
        assertThat(changes).anyMatch(c -> c.objectType() == McpChangeObjectType.CONCEPT_RELATION
            && c.action() == McpChangeAction.ADDED && c.after().equals(e2));

        McpServiceSnapshot.SnapshotContent tagged = content();
        tagged.setOntology(new OntologyGraph(List.of(c1), List.of(e1),
            List.of(new OntologyGraph.MetricTag("sub-1", "m1", "c1"), new OntologyGraph.MetricTag("sub-1", "m2", "c1"))));
        McpServiceSnapshot.SnapshotContent untagged = content();
        untagged.setOntology(new OntologyGraph(List.of(c1), List.of(e1),
            List.of(new OntologyGraph.MetricTag("sub-1", "m1", "c1"))));
        assertSingle(McpServiceReleaseChanges.detect(untagged, tagged),
            McpChangeObjectType.CONCEPT, McpChangeAction.MODIFIED);
    }

    @Test
    @DisplayName("Summary groups counts by object type and action in enum order")
    void summarizesCountsByTypeAndAction() {
        List<DetectedChange> changes = new ArrayList<>(List.of(
            new DetectedChange(McpChangeObjectType.TOOL, McpChangeAction.ADDED, null, null),
            new DetectedChange(McpChangeObjectType.METRIC, McpChangeAction.MODIFIED, null, null),
            new DetectedChange(McpChangeObjectType.TOOL, McpChangeAction.ADDED, null, null),
            new DetectedChange(McpChangeObjectType.BASIC_INFO, McpChangeAction.ADDED, null, null),
            new DetectedChange(McpChangeObjectType.TOOL, McpChangeAction.DELETED, null, null)));

        McpServiceReleaseSummary summary = McpServiceReleaseChanges.summarize(changes);

        assertThat(summary.firstRelease()).isFalse();
        assertThat(summary.items()).containsExactly(
            new McpServiceReleaseSummary.Item(McpChangeObjectType.BASIC_INFO, McpChangeAction.ADDED, 1),
            new McpServiceReleaseSummary.Item(McpChangeObjectType.TOOL, McpChangeAction.ADDED, 2),
            new McpServiceReleaseSummary.Item(McpChangeObjectType.TOOL, McpChangeAction.DELETED, 1),
            new McpServiceReleaseSummary.Item(McpChangeObjectType.METRIC, McpChangeAction.MODIFIED, 1));
    }

    private static void assertSingle(List<DetectedChange> changes, McpChangeObjectType type, McpChangeAction action) {
        assertThat(changes).singleElement().satisfies(change -> {
            assertThat(change.objectType()).isEqualTo(type);
            assertThat(change.action()).isEqualTo(action);
        });
    }

    private static McpServiceSnapshot.SnapshotContent content() {
        McpServiceSnapshot.SnapshotContent content = new McpServiceSnapshot.SnapshotContent();
        content.setDataScopes(List.of());
        content.setPrebuiltTools(List.of());
        content.setCustomTools(List.of());
        content.setPrompts(List.of());
        content.setMetrics(List.of());
        content.setRelations(List.of());
        content.setOntology(OntologyGraph.EMPTY);
        return content;
    }

    private static McpServiceSnapshot.ServiceInfo info(String name, String description, String code) {
        McpServiceSnapshot.ServiceInfo info = new McpServiceSnapshot.ServiceInfo();
        info.setName(name);
        info.setDescription(description);
        info.setCode(code);
        return info;
    }

    private static McpServiceSnapshot.DataScopeDraft scope(McpDataScopeType type, String referenceId,
                                                           McpDataScopeAccessMode mode, List<String> schemas,
                                                           List<McpResolvedTable> tables) {
        return new McpServiceSnapshot.DataScopeDraft(SERVICE, type, referenceId, mode, schemas, tables);
    }

    private static McpResolvedTable table(String dataSourceId, String schema, String name) {
        return new McpResolvedTable(dataSourceId, schema, name);
    }

    private static McpServiceSnapshot.MetricDraft metric(String id, String code, String numerator,
                                                         String denominator, String permissionDimension) {
        return new McpServiceSnapshot.MetricDraft(id, "sub-1", "ds-1", code, code + " name", "", List.of(),
            null, null, null, null, List.of(), null, "SUM(one)", numerator, denominator, permissionDimension,
            null, null, "SELECT 1", List.of(), 30, 100, 1, null);
    }

    private static McpServiceSnapshot.MetricDraft metricWithDedup(String id, String code, FirstPassDedup dedup) {
        return new McpServiceSnapshot.MetricDraft(id, "sub-1", "ds-1", code, code + " name", "", List.of(),
            null, null, null, null, List.of(), null, "SUM(one)", "SUM(pass)", "SUM(total)", "plant",
            null, null, "SELECT 1", List.of(), 30, 100, 1, dedup);
    }

    private static McpServiceSnapshot.TableRelationDraft relation(String id, String cardinality, String owner) {
        return new McpServiceSnapshot.TableRelationDraft("sub-1", "fact-1", "ds-1", "public", "orders", "customer_id",
            "dim-1", "ds-1", "public", "customers", "id", cardinality, owner, 1, id, true, null);
    }

    private static OntologyGraph.Node node(String id, String code, String name) {
        return new OntologyGraph.Node("sub-1", id, code, name, null, List.of(), null, "id", null);
    }

    private static OntologyGraph.Edge edge(String id, String from, String to, String name) {
        return new OntologyGraph.Edge("sub-1", id, from, to, name, ConceptRelation.Cardinality.MANY_TO_ONE, null, null);
    }
}
