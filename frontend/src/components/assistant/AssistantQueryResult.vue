<script setup lang="ts">
import { Button } from "~/components/ui/button";
import { computed, useTemplateRef } from "vue";
import type { EChartsOption } from "echarts";
import { Download, ImageDown } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import type { AssistantResult } from "~/api/assistantChat";
import { recommendQueryChart } from "~/components/chat/rich/queryResultChart";
import BaseChart from "~/components/common/BaseChart.vue";
import { downloadDataUrl, downloadQueryResultCsv } from "~/components/assistant/queryResultExport";

const { t } = useI18n();
const props = defineProps<{ result: AssistantResult; question?: string }>();
const chart = computed(() => recommendQueryChart(props.result, props.question));
const chartComponent = useTemplateRef<{ pngDataUrl?: () => string | undefined }>("chart");
function downloadChartPng() {
  const dataUrl = chartComponent.value?.pngDataUrl?.();
  if (!dataUrl) return;
  downloadDataUrl(
    dataUrl,
    `governed-query-chart-${new Date().toISOString().replaceAll(/[:.]/g, "-")}.png`,
  );
}
const variant = computed(() => {
  if (!chart.value) return "bar";
  return chart.value.type === "scatter" ? "scatter" : chart.value.type;
});
const caption = computed(() => {
  if (!chart.value) return "";
  const current = chart.value;
  const summary =
    current.type === "scatter"
      ? `${current.xMeasure} · ${current.yMeasure}`
      : current.type === "pie"
        ? `${current.measure} · ${current.dimension}`
        : current.type === "bar" && current.transposed
          ? t("assistantChat.metricComparison")
          : `${current.series.map((series) => series.measure).join(" / ")} · ${current.dimension}`;
  if (current.type === "bar" && current.transposed) return summary;
  const count =
    current.type === "scatter"
      ? current.points.length
      : current.type === "pie"
        ? current.labels.length
        : current.categories.length;
  return t("assistantChat.chartRows", {
    summary,
    count,
    total: props.result.rows.length,
  });
});
const axisNameLayout = {
  nameTruncate: { maxWidth: 96 },
  nameMoveOverlap: true,
} as const;
const height = computed(() => {
  if (chart.value?.type !== "bar") return "280px";
  return `${Math.min(430, chart.value.categories.length * 30 + 70)}px`;
});
const option = computed<EChartsOption>(() => {
  const current = chart.value;
  if (!current) return {};
  if (current.type === "scatter") {
    return {
      animation: false,
      grid: { top: 20, right: 24, bottom: 34, left: 48 },
      tooltip: { trigger: "item", confine: true },
      xAxis: { type: "value", name: current.xMeasure, scale: true, ...axisNameLayout },
      yAxis: { type: "value", name: current.yMeasure, scale: true, ...axisNameLayout },
      series: [{ type: "scatter", data: current.points, symbolSize: 9 }],
    };
  }
  if (current.type === "pie") {
    return {
      animation: false,
      tooltip: { trigger: "item", confine: true },
      legend: { bottom: 0, type: "scroll" },
      series: [
        {
          type: "pie",
          name: current.measure,
          radius: ["38%", "66%"],
          center: ["50%", "46%"],
          data: current.labels.map((name, index) => ({ name, value: current.values[index] })),
        },
      ],
    };
  }
  if (current.type === "line") {
    return {
      animation: false,
      grid: { top: 20, right: 24, bottom: 34, left: 48 },
      tooltip: { trigger: "axis", confine: true },
      legend: current.series.length > 1 ? { bottom: 0, type: "scroll" } : undefined,
      xAxis: { type: "category", data: current.categories, boundaryGap: false },
      yAxis: {
        type: "value",
        name: current.series.length === 1 ? current.series[0].measure : undefined,
        ...axisNameLayout,
      },
      series: current.series.map((series) => ({
        type: "line",
        name: series.measure,
        data: series.values,
        showSymbol: current.categories.length <= 24,
        symbolSize: 5,
      })),
    };
  }
  return {
    animation: false,
    grid: { top: 12, right: 24, bottom: 8, left: 8, outerBoundsMode: "same" },
    tooltip: { trigger: "axis", axisPointer: { type: "shadow" }, confine: true },
    legend: current.series.length > 1 ? { bottom: 0, type: "scroll" } : undefined,
    xAxis: {
      type: "value",
      name: current.series.length === 1 ? current.series[0].measure : undefined,
      ...axisNameLayout,
    },
    yAxis: {
      type: "category",
      data: current.categories,
      inverse: true,
      axisLabel: { width: 96, overflow: "truncate" },
    },
    series: current.series.map((series) => ({
      type: "bar",
      name: series.measure,
      data: series.values,
      barMaxWidth: 20,
    })),
  };
});
</script>

<template>
  <section class="query-result">
    <header class="flex items-center justify-between gap-2">
      <h3>{{ t("assistantChat.queryResult") }}</h3>
      <div class="inline-flex items-center gap-2.5">
        <Button v-if="chart" type="button" variant="link" size="sm" @click="downloadChartPng">
          <span class="inline-flex items-center gap-1">
            <ImageDown :size="15" :stroke-width="1.75" aria-hidden="true" />
            <span>{{ t("assistantChat.exportChart") }}</span>
          </span>
        </Button>
        <Button type="button" variant="link" size="sm" @click="downloadQueryResultCsv(result)">
          <span class="inline-flex items-center gap-1">
            <Download :size="15" :stroke-width="1.75" aria-hidden="true" />
            <span>{{ t("assistantChat.exportCsv") }}</span>
          </span>
        </Button>
      </div>
    </header>
    <div
      v-if="result.evidence"
      class="flex flex-wrap gap-x-3 gap-y-1 break-all text-xs text-[var(--ink-secondary)]"
    >
      <span>{{ result.evidence.name }} ({{ result.evidence.code }})</span>
      <span v-if="result.evidence.revision != null">{{
        t("assistantChat.resultMetricRevision", { revision: result.evidence.revision })
      }}</span>
      <span v-if="result.evidence.service_version != null">{{
        t("assistantChat.resultServiceVersion", { version: result.evidence.service_version })
      }}</span>
      <span v-if="result.evidence.dimensions.length"
        >{{ t("mcpService.toolTest.metricDimensionsLabel") }} ·
        {{ result.evidence.dimensions.join(", ") }}</span
      >
      <span v-for="(value, key) in result.evidence.filters" :key="key"
        >{{ key }} = {{ Array.isArray(value) ? value.join(", ") : value }}</span
      >
      <span v-if="result.evidence.time_zone">{{ result.evidence.time_zone }}</span>
    </div>
    <p v-if="!result.rows.length">
      {{
        t(
          result.row_filtered
            ? "assistantChat.emptyResultRowFiltered"
            : "assistantChat.emptyResult",
        )
      }}
    </p>
    <template v-else>
      <p v-if="result.row_filtered">{{ t("assistantChat.rowFiltered") }}</p>
      <figure v-if="chart">
        <figcaption>{{ caption }}</figcaption>
        <BaseChart
          ref="chart"
          :variant="variant"
          :option="option"
          :height="height"
          aria-hidden="true"
        />
      </figure>
      <div
        class="result-table"
        tabindex="0"
        role="region"
        :aria-label="t('assistantChat.queryResult')"
      >
        <table>
          <thead>
            <tr>
              <th v-for="(column, i) in result.columns" :key="i" scope="col">{{ column }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(row, i) in result.rows" :key="i">
              <td v-for="(_, j) in result.columns" :key="j">{{ row[j] ?? "—" }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-if="result.truncated">{{ t("assistantChat.truncated") }}</p>
    </template>
  </section>
</template>

<style scoped>
.query-result {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 8px;
  min-width: 0;
  padding: 12px;
  border: 1px solid var(--ep-border-color-light);
  border-radius: var(--radius-control);
}
.query-result h3 {
  font-size: var(--font-size-body);
  font-weight: 600;
}
.query-result p,
figcaption {
  font-size: var(--font-size-support);
  color: var(--ep-text-color-secondary);
}
.result-table {
  overflow: auto;
  max-height: 192px;
}
.result-table:focus-visible {
  outline: 2px solid var(--ep-color-primary);
}
table {
  width: 100%;
  text-align: left;
  font-size: var(--font-size-support);
}
th,
td {
  padding: 4px 8px;
  border-bottom: 1px solid var(--ep-border-color-lighter);
  min-width: 72px;
  max-width: 192px;
  overflow-wrap: anywhere;
}
thead {
  position: sticky;
  top: 0;
  background: var(--ep-fill-color-light);
}
</style>
