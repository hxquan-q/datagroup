<script setup lang="ts">
import { computed, onMounted, ref, toDisplayString, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { ElMessage, ElMessageBox } from "element-plus";
import { Plus, RefreshCw as Refresh } from "@lucide/vue";
import type { MetricVO } from "~/api/metric";
import { listMetrics } from "~/api/metric";
import type { ValidationCaseVO } from "~/api/validation-case";
import {
  deleteValidationCase,
  listValidationCases,
  runValidationCase,
} from "~/api/validation-case";
import { allPages, notifyError } from "~/api/http";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import { formatDateTime } from "~/composables/datetime";
import { useTableDensity } from "~/composables/responsiveTable";
import { useQueryState } from "~/composables/useWorkspaceRoute";

const props = defineProps<{ subjectId: string }>();
const emit = defineEmits<{ refresh: [] }>();
const { t } = useI18n();
const route = useRoute();
const router = useRouter();

const loading = ref(false);
const runningId = ref("");
const healthCases = ref<ValidationCaseVO[]>([]);
const metrics = ref<MetricVO[]>([]);
type StatusFilter = "ALL" | "PASS" | "ISSUES";
const caseQuery = useQueryState("case", { status: "ALL", page: 1, size: 20 });
const { page, size } = caseQuery;
const detailCase = ref<ValidationCaseVO | null>(null);
const detailVisible = ref(false);
const statusFilter = computed<StatusFilter>({
  get: () => {
    const status = caseQuery.status.value;
    return status === "PASS" || status === "ISSUES" ? status : "ALL";
  },
  set: (value) => {
    caseQuery.status.value = value;
  },
});
const batchRunning = ref(false);
const batchDone = ref(0);
const batchTotal = ref(0);

const { compactActions, compactColumns } = useTableDensity();
const enabledCases = computed(() => healthCases.value.filter((item) => item.enabled !== false));
const passCount = computed(
  () => enabledCases.value.filter((item) => item.last_status === "PASS").length,
);
const failCount = computed(
  () => enabledCases.value.filter((item) => item.last_status === "FAIL").length,
);
const errorCount = computed(
  () => enabledCases.value.filter((item) => item.last_status === "ERROR").length,
);
const healthScore = computed(() => {
  const completed = passCount.value + failCount.value + errorCount.value;
  return completed ? Math.round((passCount.value / completed) * 100) : null;
});
const filteredCases = computed(() =>
  healthCases.value.filter((item) => {
    if (statusFilter.value === "PASS") return item.last_status === "PASS";
    if (statusFilter.value === "ISSUES")
      return item.last_status === "FAIL" || item.last_status === "ERROR";
    return true;
  }),
);
const filteredTotal = computed(() => filteredCases.value.length);
const pagedCases = computed(() =>
  filteredCases.value.slice((page.value - 1) * size.value, page.value * size.value),
);
const batchProgress = computed(() =>
  batchTotal.value ? Math.round((batchDone.value / batchTotal.value) * 100) : 0,
);

async function loadCases() {
  loading.value = true;
  try {
    healthCases.value = await allPages((nextPage) =>
      listValidationCases(props.subjectId, nextPage, 100),
    );
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  } finally {
    loading.value = false;
  }
}

async function loadMetrics() {
  try {
    metrics.value = await allPages((nextPage) => listMetrics(props.subjectId, nextPage, 100));
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  }
}

function openEditor(caseId: string) {
  router.push({
    path: `/subjects/${encodeURIComponent(props.subjectId)}/validation/${encodeURIComponent(caseId)}`,
    query: route.query,
  });
}

async function runCase(item: ValidationCaseVO) {
  runningId.value = item.id;
  try {
    const result = await runValidationCase(item.id);
    const type =
      result.last_status === "PASS"
        ? "success"
        : result.last_status === "FAIL"
          ? "warning"
          : "error";
    ElMessage({
      type,
      message: result.last_message || result.last_status || t("validation.runFinished"),
    });
    emit("refresh");
    await loadCases();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    runningId.value = "";
  }
}

async function runAllEnabledCases() {
  const items = enabledCases.value;
  if (!items.length || batchRunning.value) return;
  batchRunning.value = true;
  batchDone.value = 0;
  batchTotal.value = items.length;
  try {
    for (const item of items) {
      try {
        await runValidationCase(item.id);
      } catch (error) {
        notifyError(error, item.name || t("validation.runFailed"));
      } finally {
        batchDone.value += 1;
      }
    }
    ElMessage.success(
      t("validation.batchFinished", { done: batchDone.value, total: batchTotal.value }),
    );
    emit("refresh");
    await loadCases();
  } finally {
    batchRunning.value = false;
  }
}

function setStatusFilter(value: StatusFilter) {
  statusFilter.value = value;
  page.value = 1;
}

function isMetricStale(item: ValidationCaseVO) {
  const metric = metrics.value.find((entry) => entry.id === item.metric_id);
  return Boolean(
    item.last_metric_revision && metric?.revision && item.last_metric_revision < metric.revision,
  );
}

function resultRestricted(item: ValidationCaseVO) {
  return item.last_evidence?.result_redacted === true;
}

function resultLabel(item: ValidationCaseVO) {
  return resultRestricted(item)
    ? t("validation.resultRestricted")
    : item.last_status || t("validation.notRun");
}

async function removeCase(item: ValidationCaseVO) {
  try {
    await ElMessageBox.confirm(
      t("validation.deleteConfirm", { name: item.name }),
      t("common.warning"),
      {
        type: "warning",
        confirmButtonText: t("common.confirm"),
        cancelButtonText: t("common.cancel"),
      },
    );
    await deleteValidationCase(item.id);
    ElMessage.success(t("validation.deleteSuccess"));
    emit("refresh");
    await loadCases();
  } catch (error) {
    if (error !== "cancel") notifyError(error, t("common.operationFailed"));
  }
}

function openDetail(item: ValidationCaseVO) {
  detailCase.value = item;
  detailVisible.value = true;
}

function statusTone(status?: string): StatusTone {
  if (status === "PASS") return "success";
  if (status === "FAIL") return "warning";
  if (status === "ERROR") return "danger";
  return "neutral";
}

function metricLabel(metricId?: string) {
  const metric = metrics.value.find((item) => item.id === metricId);
  return metric ? `${metric.name} (${metric.code})` : metricId || "-";
}

function evidenceText(value: unknown) {
  return value == null ? null : toDisplayString(value);
}

const detailFacts = computed<InfoListItem[]>(() => {
  const item = detailCase.value;
  if (!item) return [];
  const facts: InfoListItem[] = [
    { key: "status", label: t("validation.status") },
    {
      key: "last-run-at",
      label: t("validation.lastRunAt"),
      value: item.last_run_at ? formatDateTime(item.last_run_at) : null,
    },
    {
      key: "metric",
      label: t("validation.metric"),
      value: metricLabel(item.metric_id),
      wrap: true,
    },
    { key: "question", label: t("validation.question"), value: item.question },
  ];
  if (
    ["METRIC_VALUE", "METRIC_RECONCILIATION"].includes(item.assertion_type || "") &&
    !resultRestricted(item)
  ) {
    if (item.assertion_type === "METRIC_VALUE") {
      facts.push({
        key: "expected-value",
        label: t("validation.expectedValue"),
        value: item.expected_value,
      });
    } else {
      facts.push(
        {
          key: "baseline-metric",
          label: t("validation.baselineMetric"),
          value: metricLabel(item.baseline_metric_id),
          wrap: true,
        },
        {
          key: "metric-value",
          label: t("validation.metricValueAssertion"),
          value: evidenceText(item.last_evidence?.metric_value),
        },
        {
          key: "baseline-value",
          label: t("validation.baselineValue"),
          value: evidenceText(item.last_evidence?.baseline_value),
        },
      );
    }
    facts.push(
      {
        key: "absolute-tolerance",
        label: t("validation.absoluteTolerance"),
        value: item.absolute_tolerance || "0",
      },
      {
        key: "relative-tolerance",
        label: t("validation.relativeTolerance"),
        value: item.relative_tolerance || "0",
      },
    );
  }
  facts.push(
    { key: "last-message", label: t("validation.lastMessage"), value: item.last_message },
    {
      key: "last-metric-revision",
      label: t("validation.lastMetricRevision"),
      value: item.last_metric_revision ? `v${item.last_metric_revision}` : null,
    },
    {
      key: "duration",
      label: t("validation.duration"),
      value: item.last_duration_ms ? `${item.last_duration_ms}ms` : null,
    },
  );
  return facts;
});

function formatJson(value: unknown) {
  return JSON.stringify(value ?? {}, null, 2);
}

watch([filteredTotal, size], ([total, pageSize]) => {
  page.value = Math.min(page.value, Math.max(1, Math.ceil(total / pageSize)));
});

watch(
  () => props.subjectId,
  () => {
    page.value = 1;
    statusFilter.value = "ALL";
    loadMetrics();
    loadCases();
  },
);

onMounted(() => {
  loadMetrics();
  loadCases();
});
</script>

<template>
  <PageSection
    :title="t('validation.title')"
    :description="t('validation.subtitle')"
    class="validation-workbench"
  >
    <template #actions>
      <el-button :icon="Refresh" @click="loadCases">{{ t("common.refresh") }}</el-button>
      <el-button
        :loading="batchRunning"
        :disabled="!enabledCases.length"
        @click="runAllEnabledCases"
        >{{ t("validation.runAll") }}</el-button
      >
      <el-button :icon="Plus" @click="openEditor('new')">{{
        t("validation.createButton")
      }}</el-button>
    </template>

    <div class="flex flex-col gap-4">
      <div v-if="batchRunning" class="batch-progress" aria-live="polite">
        <span>{{ t("validation.batchProgress", { done: batchDone, total: batchTotal }) }}</span>
        <div class="batch-progress-track">
          <div class="batch-progress-bar" :style="{ width: `${batchProgress}%` }"></div>
        </div>
      </div>

      <div class="validation-summary">
        <button
          type="button"
          :aria-pressed="statusFilter === 'ALL'"
          @click="setStatusFilter('ALL')"
        >
          <div class="text-xs text-[var(--ep-text-color-secondary)]">
            {{ t("validation.healthScore") }}
          </div>
          <div
            class="text-lg font-semibold"
            :class="
              healthScore === 100
                ? 'text-[var(--ep-color-success)]'
                : healthScore === null
                  ? 'text-[var(--ep-text-color-secondary)]'
                  : 'text-[var(--ep-color-warning)]'
            "
          >
            {{ healthScore === null ? "-" : `${healthScore}%` }}
          </div>
        </button>
        <button
          type="button"
          :aria-pressed="statusFilter === 'ALL'"
          @click="setStatusFilter('ALL')"
        >
          <div class="text-xs text-[var(--ep-text-color-secondary)]">
            {{ t("validation.totalCases") }}
          </div>
          <div class="text-lg font-semibold">{{ enabledCases.length }}</div>
        </button>
        <button
          type="button"
          :aria-pressed="statusFilter === 'PASS'"
          @click="setStatusFilter('PASS')"
        >
          <div class="text-xs text-[var(--ep-text-color-secondary)]">
            {{ t("validation.passCount") }}
          </div>
          <div class="text-lg font-semibold text-[var(--ep-color-success)]">{{ passCount }}</div>
        </button>
        <button
          type="button"
          :aria-pressed="statusFilter === 'ISSUES'"
          @click="setStatusFilter('ISSUES')"
        >
          <div class="text-xs text-[var(--ep-text-color-secondary)]">
            {{ t("validation.issueCount") }}
          </div>
          <div class="text-lg font-semibold text-[var(--ep-color-danger)]">
            {{ failCount + errorCount }}
          </div>
        </button>
      </div>

      <DataTableShell
        compact
        :loading="loading"
        :total="filteredTotal"
        :page="page"
        :page-size="size"
        :page-sizes="[10, 20, 50]"
        @page-change="page = $event"
        @page-size-change="
          size = $event;
          page = 1;
        "
      >
        <el-table
          :data="pagedCases"
          stripe
          class="console-responsive-table console-list-table w-full"
        >
          <!-- @vue-generic {ValidationCaseVO} -->
          <el-table-column prop="name" :label="t('common.name')" min-width="110">
            <template #default="{ row }">
              <ListIdentityCell :label="row.name" @open="openDetail(row)" />
            </template>
          </el-table-column>
          <el-table-column prop="question" :label="t('validation.question')" min-width="120">
            <template #default="{ row }"><ListCellText :value="row.question" /></template>
          </el-table-column>
          <el-table-column :label="t('validation.metric')" min-width="130">
            <template #default="{ row }"
              ><ListCellText :value="metricLabel(row.metric_id)"
            /></template>
          </el-table-column>
          <!-- @vue-generic {ValidationCaseVO} -->
          <el-table-column :label="t('validation.status')" width="112" align="center">
            <template #default="{ row }">
              <div class="flex flex-wrap items-center justify-center gap-1.5">
                <StatusBadge :tone="statusTone(row.last_status)">{{
                  resultLabel(row)
                }}</StatusBadge>
                <StatusBadge
                  v-if="isMetricStale(row)"
                  tone="warning"
                  :title="t('validation.stale')"
                  >{{ t("validation.stale") }}</StatusBadge
                >
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('validation.lastRunAt')" width="150">
            <template #default="{ row }">{{
              row.last_run_at ? formatDateTime(row.last_run_at) : "-"
            }}</template>
          </el-table-column>
          <el-table-column
            v-if="!compactColumns"
            :label="t('validation.lastMessage')"
            min-width="100"
          >
            <template #default="{ row }"
              ><ListCellText :value="row.last_message || '-'"
            /></template>
          </el-table-column>
          <!-- @vue-generic {ValidationCaseVO} -->
          <el-table-column
            class-name="console-action-column"
            fixed="right"
            :label="t('common.actions')"
            :width="compactActions ? 76 : 148"
            align="right"
          >
            <template #default="{ row }">
              <ListRowActions
                :actions="[
                  {
                    label: t('validation.run'),
                    run: () => runCase(row),
                    disabled: resultRestricted(row),
                    loading: runningId === row.id,
                    inline: true,
                  },
                  { label: t('validation.detail'), run: () => openDetail(row), inline: true },
                  {
                    label: t('common.edit'),
                    run: () => openEditor(row.id),
                    disabled: resultRestricted(row),
                  },
                  { label: t('common.delete'), run: () => removeCase(row), danger: true },
                ]"
              />
            </template>
          </el-table-column>
          <template #empty>
            <el-empty :description="t('validation.emptyList')" :image-size="88" />
          </template>
        </el-table>
      </DataTableShell>

      <el-drawer v-model="detailVisible" :title="detailCase?.name" size="min(720px, 100vw)">
        <div v-if="detailCase">
          <PageSection>
            <InfoList :items="detailFacts">
              <template #status>
                <StatusBadge :tone="statusTone(detailCase.last_status)">{{
                  resultLabel(detailCase)
                }}</StatusBadge>
              </template>
              <template #question="{ item }">
                <span class="detail-text">{{ item.value }}</span>
              </template>
              <template #last-message="{ item }">
                <span class="detail-text">{{ item.value || "—" }}</span>
              </template>
            </InfoList>
          </PageSection>
          <PageSection
            v-if="!resultRestricted(detailCase)"
            :level="3"
            :title="t('validation.evidence')"
          >
            <pre
              class="max-h-80 overflow-auto rounded-control bg-[var(--ep-fill-color)] p-3 text-xs leading-5"
              >{{ formatJson(detailCase.last_evidence) }}</pre>
          </PageSection>
          <PageSection :level="3" :title="t('validation.argumentsJson')">
            <pre
              class="max-h-48 overflow-auto rounded-control bg-[var(--ep-fill-color)] p-3 text-xs leading-5"
              >{{ formatJson(detailCase.arguments) }}</pre>
          </PageSection>
        </div>
      </el-drawer>
    </div>
  </PageSection>
</template>

<style scoped>
.validation-workbench {
  width: 100%;
  min-width: 0;
}

.validation-workbench :deep(.el-table) {
  max-width: 100%;
}

@media (max-width: 640px) {
  .validation-workbench :deep(.ep-pagination) {
    flex-wrap: wrap;
    justify-content: flex-end;
    row-gap: 8px;
    max-width: 100%;
  }
}
.validation-summary {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 1px;
  border-block: 1px solid var(--stroke-default);
  background: var(--stroke-default);
}

.validation-summary button {
  padding: 6px 10px;
  background: var(--surface-canvas);
  text-align: start;
  cursor: pointer;
}

.validation-summary button:hover,
.validation-summary button[aria-pressed="true"] {
  background: var(--ep-color-primary-light-9);
}

@media (width < 768px) {
  .validation-summary {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.batch-progress {
  display: flex;
  align-items: center;
  gap: 12px;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
}

.batch-progress-track {
  flex: 1;
  height: 6px;
  overflow: hidden;
  border-radius: 999px;
  background: var(--ep-fill-color);
}

.batch-progress-bar {
  height: 100%;
  border-radius: inherit;
  background: var(--ep-color-primary);
  transition: width 0.2s;
}

.detail-text {
  min-width: 0;
  padding-block: 2px;
  line-height: 18px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
</style>
