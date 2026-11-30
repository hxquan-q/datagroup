<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import type { AssistantResult } from "~/api/assistantChat";

const { t } = useI18n();
const props = defineProps<{ result: AssistantResult }>();
const chart = computed(() => {
  const { columns, rows } = props.result;
  const numeric = columns.findIndex((_, i) =>
    rows.some((row) => typeof row[i] === "number" && Number.isFinite(row[i])),
  );
  if (numeric < 0) return;
  const label = columns.findIndex(
    (_, i) => i !== numeric && rows.some((row) => typeof row[i] === "string"),
  );
  const points = rows.slice(0, 12).flatMap((row, i) => {
    const value = row[numeric];
    return typeof value === "number" && Number.isFinite(value)
      ? [{ name: String(row[label] ?? i + 1), value }]
      : [];
  });
  const min = Math.min(0, ...points.map((point) => point.value));
  const max = Math.max(0, ...points.map((point) => point.value));
  const range = max - min || 1;
  return {
    label: columns[numeric],
    points: points.map((point) => ({
      ...point,
      left: (100 * (Math.min(0, point.value) - min)) / range,
      width: (100 * Math.abs(point.value)) / range,
    })),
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
      <figure v-if="chart?.points.length">
        <figcaption>{{ t("assistantChat.chart", { measure: chart.label }) }}</figcaption>
        <div v-for="(point, i) in chart.points" :key="i" class="result-bar">
          <span :title="point.name">{{ point.name }}</span>
          <span class="bar-track" aria-hidden="true"
            ><span :style="{ left: point.left + '%', width: point.width + '%' }"></span
          ></span>
          <span>{{ point.value }}</span>
        </div>
      </figure>
    </template>
  </section>
</template>

<style scoped>
.query-result {
  display: grid;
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
.result-bar {
  display: grid;
  grid-template-columns: minmax(0, 28%) minmax(0, 1fr) auto;
  gap: 8px;
  align-items: center;
  font-size: 12px;
}
.result-bar > span:first-child {
  text-overflow: ellipsis;
  overflow: hidden;
  white-space: nowrap;
}
.bar-track {
  position: relative;
  height: 8px;
  background: var(--ep-fill-color-light);
  border-radius: 4px;
}
.bar-track > span {
  position: absolute;
  height: 100%;
  background: var(--ep-color-primary);
  border-radius: 4px;
}
</style>
