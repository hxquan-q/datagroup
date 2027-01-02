<script setup lang="ts">
import { Button } from "~/components/ui/button";
import { computed, defineAsyncComponent, ref, useTemplateRef, watch } from "vue";
import type { EChartsOption } from "echarts";
import { ChevronDown, ImageDown } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import type { AssistantResult } from "~/api/assistantChat";
import { recommendQueryChart } from "~/components/chat/rich/queryResultChart";
import BaseChart from "~/components/common/BaseChart.vue";
import { useChartSeriesColors } from "~/components/chart/xiaoaiEchartsTheme";
import CopyButton from "~/components/common/CopyButton.vue";
import InfoList from "~/components/common/InfoList.vue";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "~/components/ui/collapsible";
import { downloadQueryResultChart } from "~/components/assistant/queryResultExport";
import { formatDateTime } from "~/composables/datetime";
import AssistantResultTable from "./AssistantResultTable.vue";
import { resultColumnLabels } from "./queryResultTable";

const SqlViewer = defineAsyncComponent(() => import("~/components/common/editors/SqlViewer.vue"));

const { t } = useI18n();
const props = defineProps<{ result: AssistantResult; question?: string }>();
const metricName = computed(() => props.result.evidence?.name?.trim());
const sqlEvidence = computed(() =>
  props.result.kind === "sql" ? props.result.sql_evidence : undefined,
);
const sqlFacts = computed(() => {
  const sql = sqlEvidence.value;
  if (!sql) return [];
  return [
    {
      key: "source",
      label: t("assistantChat.sqlDataSource"),
      value: sql.data_source_name,
      wrap: true,
    },
    ...(sql.tables.length
      ? [
          {
            key: "tables",
            label: t("assistantChat.sqlTables"),
            value: sql.tables.join(", "),
            mono: true,
            wrap: true,
          },
        ]
      : []),
    { key: "executed", label: t("assistantChat.sqlExecutedAt"), value: sql.executed_at },
  ];
});
const sqlOpen = ref(false);
watch(
  () => props.result,
  () => (sqlOpen.value = false),
);
const trend = computed(() => {
  const evidence = props.result.evidence;
  const grain = evidence?.time_grain;
  if (!grain) return;
  const { start_time: start, end_time: end } = evidence.filters;
  return {
    column: t(`assistantChat.periodStart.${grain}`),
    grouping: t(`assistantChat.grouping.${grain}`),
    interval:
      typeof start === "string" && start.trim() && typeof end === "string" && end.trim()
        ? t("assistantChat.timeInterval", { start, end })
        : undefined,
  };
});
const filters = computed(() =>
  Object.entries(props.result.evidence?.filters ?? {}).filter(
    ([key]) => !trend.value?.interval || (key !== "start_time" && key !== "end_time"),
  ),
);
const labels = computed(() => resultColumnLabels(props.result, trend.value?.column));
const chart = computed(() => recommendQueryChart(props.result, props.question, labels.value));
const chartColors = useChartSeriesColors();
const chartComponent = useTemplateRef<{ pngDataUrl?: () => string | undefined }>("chart");
function downloadChartPng() {
  const dataUrl = chartComponent.value?.pngDataUrl?.();
  if (dataUrl) downloadQueryResultChart(props.result, dataUrl);
}
const variant = computed(() => {
  if (!chart.value) return "bar";
  return chart.value.type === "scatter" ? "scatter" : chart.value.type;
});
const caption = computed(() => {
  if (!chart.value) return "";
  const current = chart.value;
  if (current.type === "bar" && current.transposed)
    return t(
      sqlEvidence.value ? "assistantChat.valueComparison" : "assistantChat.metricComparison",
    );
  if (current.type === "line" && current.grouped)
    return t("assistantChat.groupedMetricTrend", current.grouped);
  const summary =
    current.type === "scatter"
      ? t("assistantChat.chartCorrelation", { x: current.xMeasure, y: current.yMeasure })
      : t(
          current.type === "line" && current.dimension === trend.value?.column
            ? "assistantChat.metricTrend"
            : "assistantChat.chartBy",
          {
            measures:
              current.type === "pie"
                ? current.measure
                : current.series.map((series) => series.measure).join(t("common.listSeparator")),
            dimension: current.dimension,
          },
        );
  const count =
    current.type === "scatter"
      ? current.points.length
      : current.type === "pie"
        ? current.labels.length
        : current.categories.length;
  return count < props.result.rows.length
    ? t("assistantChat.chartRows", { summary, count }, count)
    : summary;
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
          label: { formatter: "{d}%  {b}", color: chartColors.value.label },
          radius: ["38%", "66%"],
          center: ["50%", "46%"],
          data: current.labels.map((name, index) => ({ name, value: current.values[index] })),
        },
      ],
      media: [
        {
          query: { maxWidth: 400 },
          option: {
            series: [
              {
                type: "pie",
                label: { formatter: "{d}%", bleedMargin: 4 },
                labelLine: { length: 8, length2: 6 },
                radius: ["30%", "54%"],
              },
            ],
          },
        },
      ],
    };
  }
  if (current.type === "line") {
    return {
      animation: false,
      grid: { top: 20, right: 24, bottom: 34, left: 48 },
      tooltip: { trigger: "axis", confine: true },
      legend:
        current.grouped || current.series.length > 1 ? { bottom: 0, type: "scroll" } : undefined,
      xAxis: { type: "category", data: current.categories, boundaryGap: false },
      yAxis: {
        type: "value",
        name:
          current.grouped?.metric ??
          (current.series.length === 1 ? current.series[0].measure : undefined),
        ...axisNameLayout,
      },
      series: current.series.map((series) => ({
        type: "line",
        name: series.measure,
        data: series.values,
        showSymbol: current.categories.length <= 24 || series.values.includes(null),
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
    <h3>
      {{ t(result.kind === "sql" ? "assistantChat.adHocQuery" : "assistantChat.governedMetric") }}
    </h3>
    <div
      v-if="result.evidence"
      class="flex flex-wrap gap-x-3 gap-y-1 break-all text-xs text-[var(--ink-secondary)]"
    >
      <span v-if="metricName || result.evidence.code"
        >{{ metricName || result.evidence.code
        }}<template
          v-if="metricName && result.evidence.code && metricName !== result.evidence.code"
        >
          ({{ result.evidence.code }})</template
        ></span
      >
      <span v-if="result.evidence.revision != null">{{
        t("assistantChat.resultMetricRevision", { revision: result.evidence.revision })
      }}</span>
      <span v-if="result.evidence.service_version != null">{{
        t("assistantChat.resultServiceVersion", { version: result.evidence.service_version })
      }}</span>
      <span v-if="result.evidence.dimensions.length" class="inline-flex min-w-0 flex-wrap gap-x-2">
        <span>{{ t("mcpService.toolTest.metricDimensionsLabel") }}</span>
        <span class="font-mono">{{ result.evidence.dimensions.join(", ") }}</span>
      </span>
      <span v-if="trend">{{ trend.grouping }}</span>
      <span v-if="trend?.interval" class="break-normal wrap-anywhere">{{ trend.interval }}</span>
      <span v-for="[key, value] in filters" :key="key"
        >{{ key }} = {{ Array.isArray(value) ? value.join(", ") : value }}</span
      >
      <span v-if="result.evidence.time_zone">{{ result.evidence.time_zone }}</span>
    </div>
    <template v-if="sqlEvidence">
      <p>{{ t("assistantChat.adHocNotice") }}</p>
      <p v-if="sqlEvidence.join_check === 'unverified'" class="join-note">
        {{ t("assistantChat.joinUnverified") }}
      </p>
      <InfoList layout="inline" :items="sqlFacts" class="text-xs">
        <template #executed>
          <time :datetime="sqlEvidence.executed_at">{{
            formatDateTime(sqlEvidence.executed_at)
          }}</time>
        </template>
      </InfoList>
      <Collapsible v-model:open="sqlOpen" class="min-w-0">
        <div class="flex items-center gap-2">
          <CollapsibleTrigger as-child>
            <Button type="button" variant="link" size="sm">
              {{ t("assistantChat.viewSql") }}
              <ChevronDown
                :size="16"
                :stroke-width="1.75"
                class="motion-safe:transition-transform"
                :class="{ 'rotate-180': sqlOpen }"
                aria-hidden="true"
              />
            </Button>
          </CollapsibleTrigger>
          <CopyButton v-if="sqlOpen" :text="sqlEvidence.sql" :label="t('assistantChat.copySql')" />
        </div>
        <CollapsibleContent>
          <SqlViewer :value="sqlEvidence.sql" label="SQL" class="mt-1" />
        </CollapsibleContent>
      </Collapsible>
    </template>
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
        <figcaption class="flex flex-wrap items-center justify-between gap-x-2">
          <span class="min-w-0 wrap-anywhere">{{ caption }}</span>
          <Button type="button" variant="link" size="sm" @click="downloadChartPng">
            <ImageDown :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("assistantChat.exportChart") }}
          </Button>
        </figcaption>
        <BaseChart
          ref="chart"
          :variant="variant"
          :option="option"
          :height="height"
          aria-hidden="true"
        />
      </figure>
    </template>
    <AssistantResultTable :result="result" :labels="labels" />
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
.query-result .join-note {
  color: var(--status-warning);
}
</style>
