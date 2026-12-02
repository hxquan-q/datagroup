package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpServiceSnapshot;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("PublishedMetricResolver tests")
class PublishedMetricResolverTest {

    private static McpServiceSnapshot.MetricDraft metric(String id, String code, String name, String... aliases) {
        return new McpServiceSnapshot.MetricDraft(id, "subject-1", "ds-1", code, name, null, List.of(aliases),
            null, null, null, null, List.of(), "SELECT 1", List.of(), null, null, 1);
    }

    private final List<McpServiceSnapshot.MetricDraft> catalog = List.of(
        metric("m-1", "mo_plan_qty", "工单计划量", "计划数量", "排产量"),
        metric("m-2", "approved_report_qty", "已审核汇报产量", "报工产量"));

    @Test
    @DisplayName("resolves by code, name, and alias")
    void resolvesExactReferences() {
        assertThat(PublishedMetricResolver.resolve(catalog, "mo_plan_qty").metricId()).isEqualTo("m-1");
        assertThat(PublishedMetricResolver.resolve(catalog, "已审核汇报产量").metricId()).isEqualTo("m-2");
        assertThat(PublishedMetricResolver.resolve(catalog, "排产量").metricId()).isEqualTo("m-1");
    }

    @Test
    @DisplayName("a partial reference suggests the matching metrics instead of resolving them")
    void suggestsMetricsContainingTheReference() {
        assertThatThrownBy(() -> PublishedMetricResolver.resolve(catalog, "工单"))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("Metric not found: 工单")
            .hasMessageContaining("Did you mean: mo_plan_qty (工单计划量)")
            .hasMessageNotContaining("approved_report_qty")
            .hasMessageContaining("search_semantics")
            .hasMessageNotContaining("published");
    }

    @Test
    @DisplayName("a qualified code suggests the metric whose code it contains")
    void suggestsMetricWhoseCodeIsContainedInTheReference() {
        assertThatThrownBy(() -> PublishedMetricResolver.resolve(catalog, "prod.mo_plan_qty"))
            .hasMessageContaining("Did you mean: mo_plan_qty (工单计划量)");
    }

    @Test
    @DisplayName("an unrelated reference lists the available metrics")
    void listsAvailableMetricsWhenNothingIsSimilar() {
        assertThatThrownBy(() -> PublishedMetricResolver.resolve(catalog, "prod.mo_order_count"))
            .hasMessageContaining("Metric not found: prod.mo_order_count")
            .hasMessageContaining("Available metrics: mo_plan_qty (工单计划量), approved_report_qty (已审核汇报产量)");
    }

    @Test
    @DisplayName("the available-metric list is capped at ten entries")
    void capsTheAvailableMetricList() {
        var many = IntStream.rangeClosed(1, 12)
            .mapToObj(i -> metric("m-" + i, "metric_" + i, "指标" + i))
            .toList();
        assertThatThrownBy(() -> PublishedMetricResolver.resolve(many, "missing"))
            .hasMessageContaining("metric_10 (指标10)")
            .hasMessageNotContaining("metric_11 (")
            .hasMessageContaining("2 more");
    }

    @Test
    @DisplayName("an empty catalog says the service exposes no metrics")
    void reportsAnEmptyCatalog() {
        assertThatThrownBy(() -> PublishedMetricResolver.resolve(List.of(), "mo_plan_qty"))
            .hasMessageContaining("Metric not found: mo_plan_qty")
            .hasMessageContaining("This service has no metrics");
    }
}
