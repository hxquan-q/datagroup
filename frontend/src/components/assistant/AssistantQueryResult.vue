<script setup lang="ts">
import { computed } from "vue";
import type { EChartsOption } from "echarts";
import { useI18n } from "vue-i18n";
import type { AssistantResult } from "~/api/assistantChat";
import { selectQueryBar } from "~/components/chat/rich/queryResultChart";
import BaseChart from "~/components/common/BaseChart.vue";
import { useChartColors } from "~/composables/useChartColors";

const { t } = useI18n();
const props = defineProps<{ result: AssistantResult }>();
const colors = useChartColors();
const chart = computed(() => selectQueryBar(props.result));
const option = computed<EChartsOption>(() => {
  if (!chart.value) return {};
  const { labels, measure, values } = chart.value;
  const { primary, textPrimary, textSecondary, border, background } = colors.value;
  return {
    animation: false,
    grid: { top: 12, right: 18, bottom: 6, left: 8, outerBoundsMode: "same" },
    tooltip: {
      trigger: "axis",
      axisPointer: { type: "shadow" },
      renderMode: "richText",
      confine: true,
      backgroundColor: background,
      borderColor: border,
      textStyle: { color: textPrimary },
    },
    xAxis: {
      type: "value",
      axisLabel: { color: textSecondary },
      splitLine: { lineStyle: { color: border } },
    },
    yAxis: {
      type: "category",
      data: labels,
      inverse: true,
      axisLabel: { color: textSecondary, width: 96, overflow: "truncate" },
      axisLine: { lineStyle: { color: border } },
      axisTick: { show: false },
    },
    series: [
      {
        type: "bar",
        name: measure,
        data: values,
        barMaxWidth: 20,
        itemStyle: { color: primary },
      },
    ],
  };
});
</script>

<template>
  <section class="query-result">
    <h3>{{ t("assistantChat.queryResult") }}</h3>
    <p v-if="!result.rows.length">{{ t("assistantChat.emptyResult") }}</p>
    <template v-else>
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
      <figure v-if="chart">
        <figcaption>{{ chart.measure }} · {{ chart.category }}</figcaption>
        <BaseChart
          variant="bar"
          :option="option"
          :height="`${chart.labels.length * 30 + 60}px`"
          aria-hidden="true"
        />
      </figure>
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
  border-radius: 8px;
}
.query-result h3 {
  font-size: 14px;
  font-weight: 600;
}
.query-result p,
figcaption {
  font-size: 12px;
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
  font-size: 12px;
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
