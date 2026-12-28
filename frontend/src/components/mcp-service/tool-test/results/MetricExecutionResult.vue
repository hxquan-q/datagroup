<script setup lang="ts">
import { Empty, EmptyHeader, EmptyDescription } from "~/components/ui/empty";
import { computed, ref } from "vue";
import { useI18n } from "vue-i18n";
import { CircleCheck, CircleX } from "@lucide/vue";
import type { MetricExecution, SelectResult } from "~/api/mcp-tool-test";
import SqlViewer from "~/components/common/editors/SqlViewer.vue";
import type { InfoListItem } from "~/components/common/InfoList.vue";

const props = defineProps<{ data: MetricExecution }>();
const { t } = useI18n();
const activeTab = ref("summary");

const selectResults = computed(() =>
  props.data.execution.results.filter(
    (result): result is SelectResult => result.success && result.type === "SELECT",
  ),
);
const firstResult = computed(() => selectResults.value[0]);
const failedResults = computed(() =>
  props.data.execution.results.filter((result) => !result.success),
);
const errorMessages = computed(() =>
  failedResults.value
    .map((result) => (result as { error_message?: string }).error_message)
    .filter((message): message is string => Boolean(message)),
);
const totalRows = computed(() =>
  selectResults.value.reduce((sum, result) => sum + result.returned_rows, 0),
);
const truncated = computed(() => selectResults.value.some((result) => result.truncated));
const tabs = computed(() => [
  { key: "summary", label: t("mcpService.toolTest.metricSummaryTab") },
  { key: "data", label: t("mcpService.toolTest.metricDataTab") },
  { key: "sql", label: t("mcpService.toolTest.metricSqlTab") },
  { key: "evidence", label: t("mcpService.toolTest.metricEvidenceTab") },
]);
const summaryFacts = computed<InfoListItem[]>(() => [
  { key: "rows", label: t("mcpService.toolTest.metricRowsLabel"), value: totalRows.value },
  {
    key: "owner",
    label: t("mcpService.toolTest.metricOwnerLabel"),
    value: props.data.metric.owner || "-",
    wrap: true,
  },
  {
    key: "grain",
    label: t("mcpService.toolTest.metricGrainLabel"),
    value: props.data.metric.grain || "-",
    wrap: true,
  },
]);
const evidenceFacts = computed<InfoListItem[]>(() => [
  {
    key: "metric_id",
    label: "metric_id",
    value: props.data.metric.metric_id,
    mono: true,
    copyable: true,
  },
  {
    key: "subject_id",
    label: "subject_id",
    value: props.data.metric.subject_id,
    mono: true,
    copyable: true,
  },
  {
    key: "time_field",
    label: t("mcpService.toolTest.metricTimeFieldLabel"),
    value: props.data.metric.time_field,
    mono: true,
  },
  {
    key: "time_zone",
    label: t("mcpService.toolTest.metricTimeZoneLabel"),
    value: props.data.metric.time_zone,
  },
  {
    key: "arguments",
    label: t("mcpService.toolTest.metricArgumentsLabel"),
    value: JSON.stringify(props.data.parameters),
    mono: true,
    wrap: true,
  },
  {
    key: "dimensions",
    label: t("mcpService.toolTest.metricDimensionsLabel"),
    value: props.data.dimensions.join(", "),
    wrap: true,
  },
  ...(errorMessages.value.length ? [{ key: "error", label: "error" }] : []),
]);
const statusText = computed(() => {
  if (failedResults.value.length) {
    return t("mcpService.toolTest.metricStatusFailed");
  }
  if (!selectResults.value.length) {
    return t("mcpService.toolTest.metricStatusEmpty");
  }
  return t("mcpService.toolTest.metricStatusSuccess", { count: totalRows.value });
});
</script>

<template>
  <WorkSurface density="compact" class="metric-result-card">
    <div>
      <div class="flex flex-wrap items-center gap-2">
        <CircleX
          v-if="failedResults.length"
          class="text-[var(--ep-color-danger)]"
          :size="16"
          aria-hidden="true"
        />
        <CircleCheck v-else class="text-[var(--ep-color-success)]" :size="16" aria-hidden="true" />
        <span class="text-sm font-semibold text-[var(--ep-text-color-primary)]">{{
          data.metric.name
        }}</span>
        <code class="rounded bg-[var(--ep-fill-color)] px-1.5 py-0.5 text-xs">{{
          data.metric.code
        }}</code>
        <StatusBadge variant="tag">{{
          t("mcpService.toolTest.metricRevision", { revision: data.metric.revision || 1 })
        }}</StatusBadge>
        <StatusBadge v-if="truncated" tone="warning">{{
          t("mcpService.toolTest.truncatedTag")
        }}</StatusBadge>
      </div>
      <div class="mt-1 text-xs text-[var(--ep-text-color-secondary)]">
        {{ statusText }}
        <span v-if="data.dimensions.length">
          · {{ t("mcpService.toolTest.metricDimensionsLabel") }}:
          {{ data.dimensions.join(", ") }}</span
        >
      </div>
    </div>

    <SegmentedTabs v-model="activeTab" :tabs="tabs" :aria-label="data.metric.name" />
    <div class="min-w-0">
      <div
        v-show="activeTab === 'summary'"
        role="tabpanel"
        tabindex="0"
        :aria-label="t('mcpService.toolTest.metricSummaryTab')"
      >
        <InfoList :items="summaryFacts" layout="inline" />
        <div class="mt-3 text-sm leading-6 text-[var(--ep-text-color-regular)]">
          {{ t("mcpService.toolTest.metricSummaryHint") }}
        </div>
      </div>

      <div
        v-show="activeTab === 'data'"
        role="tabpanel"
        tabindex="0"
        :aria-label="t('mcpService.toolTest.metricDataTab')"
      >
        <div class="pb-4 pt-1">
          <template v-if="firstResult">
            <el-table
              :data="firstResult.rows"
              class="console-responsive-table console-list-table"
              max-height="360"
            >
              <el-table-column
                v-for="(col, ci) in firstResult.columns"
                :key="ci"
                :prop="String(ci)"
                :label="col"
              >
                <template #default="{ row }">
                  <ListCellText
                    :value="
                      row[ci] === null &&
                      data.dimensions.some((name) => name.toLowerCase() === col.toLowerCase())
                        ? t('metric.unclassified')
                        : row[ci]
                    "
                  />
                </template>
              </el-table-column>
            </el-table>
            <div class="mt-2 text-xs text-[var(--ep-text-color-secondary)]">
              {{ t("mcpService.toolTest.returnedRows", { total: firstResult.returned_rows }) }}
            </div>
          </template>
          <div
            v-if="errorMessages.length"
            class="mt-3 rounded-lg border border-[var(--ep-color-danger-light-7)] bg-[var(--ep-color-danger-light-9)] p-3 text-xs leading-5 text-[var(--ep-color-danger)]"
          >
            <div v-for="message in errorMessages" :key="message" class="font-mono">
              {{ message }}
            </div>
          </div>
          <Empty v-if="!firstResult"
            ><EmptyHeader
              ><EmptyDescription>{{
                t("mcpService.toolTest.emptyResult")
              }}</EmptyDescription></EmptyHeader
            ></Empty
          >
        </div>
      </div>

      <div
        v-show="activeTab === 'sql'"
        role="tabpanel"
        tabindex="0"
        :aria-label="t('mcpService.toolTest.metricSqlTab')"
      >
        <div class="pb-4 pt-1">
          <SqlViewer
            :value="data.execution.executed_sql"
            :label="t('mcpService.toolTest.metricSqlTab')"
          />
          <div
            v-if="data.execution.bindings?.length"
            class="mt-3 flex flex-wrap gap-x-5 gap-y-1 text-xs"
          >
            <span
              v-for="(val, i) in data.execution.bindings"
              :key="i"
              class="text-[var(--ep-text-color-secondary)]"
            >
              ?{{ i + 1 }} = <code class="text-[var(--brand-link)]">{{ val }}</code>
            </span>
          </div>
        </div>
      </div>

      <div
        v-show="activeTab === 'evidence'"
        role="tabpanel"
        tabindex="0"
        :aria-label="t('mcpService.toolTest.metricEvidenceTab')"
      >
        <InfoList :items="evidenceFacts" class="pb-4 pt-1">
          <template #error>
            <div class="flex min-w-0 flex-col">
              <span
                v-for="message in errorMessages"
                :key="message"
                class="font-mono text-xs text-[var(--ep-color-danger)] [overflow-wrap:anywhere]"
              >
                {{ message }}
              </span>
            </div>
          </template>
        </InfoList>
      </div>
    </div>
  </WorkSurface>
</template>
