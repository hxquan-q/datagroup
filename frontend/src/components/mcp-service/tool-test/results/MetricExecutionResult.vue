<script setup lang="ts">
import { computed, ref } from "vue";
import { useI18n } from "vue-i18n";
import { CircleCheck as CircleCheckFilled, CircleX as CircleCloseFilled } from "@lucide/vue";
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
  <div
    class="metric-result-card overflow-hidden rounded-panel border border-[var(--ep-border-color-lighter)] bg-[var(--ep-bg-color)]"
  >
    <div
      class="border-b border-[var(--ep-border-color-lighter)] bg-[var(--ep-fill-color-light)] px-4 py-3"
    >
      <div class="flex flex-wrap items-center gap-2">
        <el-icon v-if="failedResults.length" class="text-[var(--ep-color-danger)]"
          ><CircleCloseFilled
        /></el-icon>
        <el-icon v-else class="text-[var(--ep-color-success)]"><CircleCheckFilled /></el-icon>
        <span class="text-sm font-semibold text-[var(--ep-text-color-primary)]">{{
          data.metric.name
        }}</span>
        <code class="rounded bg-[var(--ep-fill-color)] px-1.5 py-0.5 text-xs">{{
          data.metric.code
        }}</code>
        <StatusBadge>{{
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

    <el-tabs v-model="activeTab" class="metric-result-tabs px-4">
      <el-tab-pane :label="t('mcpService.toolTest.metricSummaryTab')" name="summary">
        <div class="grid gap-3 pb-4 pt-1 md:grid-cols-3">
          <div class="rounded-lg bg-[var(--ep-fill-color-light)] p-3">
            <div class="text-xs text-[var(--ep-text-color-secondary)]">
              {{ t("mcpService.toolTest.metricRowsLabel") }}
            </div>
            <div class="mt-1 text-2xl font-bold text-[var(--ep-text-color-primary)]">
              {{ totalRows }}
            </div>
          </div>
          <div class="rounded-lg bg-[var(--ep-fill-color-light)] p-3">
            <div class="text-xs text-[var(--ep-text-color-secondary)]">
              {{ t("mcpService.toolTest.metricOwnerLabel") }}
            </div>
            <div class="mt-1 text-sm font-semibold text-[var(--ep-text-color-primary)]">
              {{ data.metric.owner || "-" }}
            </div>
          </div>
          <div class="rounded-lg bg-[var(--ep-fill-color-light)] p-3">
            <div class="text-xs text-[var(--ep-text-color-secondary)]">
              {{ t("mcpService.toolTest.metricGrainLabel") }}
            </div>
            <div class="mt-1 text-sm font-semibold text-[var(--ep-text-color-primary)]">
              {{ data.metric.grain || "-" }}
            </div>
          </div>
        </div>
        <div class="pb-4 text-sm leading-6 text-[var(--ep-text-color-regular)]">
          {{ t("mcpService.toolTest.metricSummaryHint") }}
        </div>
      </el-tab-pane>

      <el-tab-pane :label="t('mcpService.toolTest.metricDataTab')" name="data">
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
          <el-empty
            v-if="!firstResult"
            :description="t('mcpService.toolTest.emptyResult')"
            :image-size="72"
          />
        </div>
      </el-tab-pane>

      <el-tab-pane :label="t('mcpService.toolTest.metricSqlTab')" name="sql">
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
              ?{{ i + 1 }} = <code class="text-[var(--ep-color-primary)]">{{ val }}</code>
            </span>
          </div>
        </div>
      </el-tab-pane>

      <el-tab-pane :label="t('mcpService.toolTest.metricEvidenceTab')" name="evidence">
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
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped>
.metric-result-tabs :deep(.ep-tabs__header) {
  margin-bottom: 8px;
}
</style>
