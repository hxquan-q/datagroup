<script setup lang="ts">
import { computed, onMounted, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { ElMessage, ElMessageBox } from "element-plus";
import type { FormInstance, FormRules } from "element-plus";
import { Plus, RefreshCw as Refresh } from "@lucide/vue";
import type { MetricVO } from "~/api/metric";
import { listMetrics } from "~/api/metric";
import type { ValidationCasePayload, ValidationCaseVO } from "~/api/validation-case";
import {
  createValidationCase,
  deleteValidationCase,
  listValidationCases,
  runValidationCase,
  updateValidationCase,
} from "~/api/validation-case";
import { notifyError } from "~/api/http";
import { formatDateTime } from "~/composables/datetime";
import { useTableDensity } from "~/composables/responsiveTable";
import ParameterInput from "~/components/mcp-service/ParameterInput.vue";

const props = defineProps<{ subjectId: string }>();
const emit = defineEmits<{ refresh: [] }>();
const { t } = useI18n();

const loading = ref(false);
const runningId = ref("");
const healthCases = ref<ValidationCaseVO[]>([]);
const metrics = ref<MetricVO[]>([]);
const page = ref(1);
const size = ref(20);
const dialogVisible = ref(false);
const saving = ref(false);
const editingCase = ref<ValidationCaseVO | null>(null);
const detailCase = ref<ValidationCaseVO | null>(null);
const detailVisible = ref(false);
const statusFilter = ref<"ALL" | "PASS" | "ISSUES">("ALL");
const batchRunning = ref(false);
const batchDone = ref(0);
const batchTotal = ref(0);
const advancedArguments = ref(false);
const structuredArguments = ref<Record<string, any>>({});

const emptyForm = (): ValidationCasePayload & {
  argumentsJson: string;
  dimensionsText: string;
  dimensions: string[];
} => ({
  name: "",
  description: "",
  metric_id: "",
  baseline_metric_id: "",
  question: "",
  argumentsJson: "{}",
  dimensionsText: "",
  dimensions: [],
  assertion_type: "EXECUTION_SUCCESS",
  expected_value: "",
  absolute_tolerance: "",
  relative_tolerance: "",
  owner: "",
  enabled: true,
});

const form = ref(emptyForm());
const validationForm = ref<FormInstance>();
const reconciliationRules: FormRules<{ baseline_metric_id?: string }> = {
  baseline_metric_id: [
    { required: true, message: t("validation.baselineMetricRequired"), trigger: "change" },
  ],
};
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
const metricOptions = computed(() =>
  metrics.value.map((metric) => ({ label: `${metric.name} (${metric.code})`, value: metric.id })),
);
const selectedMetric = computed(
  () => metrics.value.find((metric) => metric.id === form.value.metric_id) || null,
);
const metricParameters = computed(() => {
  const baseline =
    form.value.assertion_type === "METRIC_RECONCILIATION"
      ? metrics.value.find((metric) => metric.id === form.value.baseline_metric_id)
      : undefined;
  const parameters = [...(selectedMetric.value?.parameters || []), ...(baseline?.parameters || [])];
  return parameters.filter(
    (parameter, index) => parameters.findIndex((item) => item.name === parameter.name) === index,
  );
});
const dimensionOptions = computed(() => selectedMetric.value?.allowed_dimensions || []);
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

async function fetchAllPages<T>(
  fetchPage: (page: number, size: number) => Promise<{ data: T[]; total: number }>,
) {
  const pageSize = 100;
  const first = await fetchPage(1, pageSize);
  const items = [...first.data];
  const remainingPages = Math.ceil(first.total / pageSize) - 1;
  if (remainingPages > 0) {
    const responses = await Promise.all(
      Array.from({ length: remainingPages }, (_, index) => fetchPage(index + 2, pageSize)),
    );
    responses.forEach((response) => items.push(...response.data));
  }
  return items;
}

async function loadCases() {
  loading.value = true;
  try {
    healthCases.value = await fetchAllPages((nextPage, nextSize) =>
      listValidationCases(props.subjectId, nextPage, nextSize),
    );
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  } finally {
    loading.value = false;
  }
}

async function loadMetrics() {
  try {
    metrics.value = await fetchAllPages((nextPage, nextSize) =>
      listMetrics(props.subjectId, nextPage, nextSize),
    );
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  }
}

function syncArgumentsJson() {
  form.value.argumentsJson = JSON.stringify(structuredArguments.value || {}, null, 2);
}

function initializeArguments(existing?: Record<string, unknown>) {
  const source = { ...(existing || {}) } as Record<string, any>;
  structuredArguments.value = source;
  syncArgumentsJson();
}

function onMetricChanged() {
  if (form.value.baseline_metric_id === form.value.metric_id) {
    form.value.baseline_metric_id = "";
  }
  const current = { ...structuredArguments.value };
  const allowed = new Set(metricParameters.value.map((parameter) => parameter.name));
  for (const key of Object.keys(current)) {
    if (!allowed.has(key) && key !== "start_time" && key !== "end_time") delete current[key];
  }
  initializeArguments(current);
}

function toggleAdvancedArguments() {
  if (advancedArguments.value) {
    const parsed = parseJsonObject(form.value.argumentsJson || "{}");
    if (!parsed) return;
    structuredArguments.value = { ...parsed };
    advancedArguments.value = false;
  } else {
    syncArgumentsJson();
    advancedArguments.value = true;
  }
}

function openCreate() {
  editingCase.value = null;
  form.value = emptyForm();
  structuredArguments.value = {};
  advancedArguments.value = false;
  dialogVisible.value = true;
}

function openEdit(item: ValidationCaseVO) {
  editingCase.value = item;
  form.value = {
    ...emptyForm(),
    name: item.name || "",
    description: item.description || "",
    metric_id: item.metric_id,
    baseline_metric_id: item.baseline_metric_id || "",
    question: item.question || "",
    argumentsJson: JSON.stringify(item.arguments || {}, null, 2),
    dimensionsText: (item.dimensions || []).join(", "),
    dimensions: [...(item.dimensions || [])],
    assertion_type: item.assertion_type || "EXECUTION_SUCCESS",
    expected_value: item.expected_value || "",
    absolute_tolerance: item.absolute_tolerance || "",
    relative_tolerance: item.relative_tolerance || "",
    owner: item.owner || "",
    enabled: item.enabled !== false,
  };
  advancedArguments.value = false;
  initializeArguments(item.arguments || {});
  dialogVisible.value = true;
}

function parseJsonObject(raw: string): Record<string, unknown> | null {
  try {
    const parsed = JSON.parse(raw || "{}");
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) throw new Error("invalid");
    return parsed;
  } catch {
    ElMessage.error(t("validation.argumentsInvalid"));
    return null;
  }
}

async function saveCase() {
  const args = advancedArguments.value
    ? parseJsonObject(form.value.argumentsJson || "{}")
    : { ...structuredArguments.value };
  if (!args) return;
  if (!form.value.name.trim() || !form.value.metric_id || !(form.value.question || "").trim()) {
    ElMessage.warning(t("validation.requiredFields"));
    return;
  }
  if (form.value.assertion_type === "METRIC_VALUE" && !form.value.expected_value?.trim()) {
    ElMessage.warning(t("validation.metricValueRequired"));
    return;
  }
  if (
    form.value.assertion_type === "METRIC_RECONCILIATION" &&
    !(await validationForm.value?.validateField("baseline_metric_id").catch(() => false))
  ) {
    return;
  }
  saving.value = true;
  try {
    const payload: ValidationCasePayload = {
      name: form.value.name,
      description: form.value.description || "",
      metric_id: form.value.metric_id,
      question: form.value.question,
      arguments: args,
      dimensions: Array.isArray(form.value.dimensions)
        ? form.value.dimensions
        : (form.value.dimensionsText || "")
            .split(",")
            .map((item) => item.trim())
            .filter(Boolean),
      assertion_type: form.value.assertion_type,
      owner: form.value.owner || "",
      enabled: form.value.enabled,
    };
    if (payload.assertion_type === "ROW_COUNT" || payload.assertion_type === "METRIC_VALUE") {
      payload.expected_value = form.value.expected_value || "";
    }
    if (payload.assertion_type === "METRIC_RECONCILIATION") {
      payload.baseline_metric_id = form.value.baseline_metric_id;
    }
    if (
      payload.assertion_type === "METRIC_VALUE" ||
      payload.assertion_type === "METRIC_RECONCILIATION"
    ) {
      payload.absolute_tolerance = form.value.absolute_tolerance?.trim() || "";
      payload.relative_tolerance = form.value.relative_tolerance?.trim() || "";
    }
    if (editingCase.value?.id) {
      const updatePayload = { ...payload };
      delete updatePayload.metric_id;
      await updateValidationCase(editingCase.value.id, updatePayload);
      ElMessage.success(t("validation.updateSuccess"));
    } else {
      await createValidationCase(props.subjectId, payload);
      ElMessage.success(t("validation.createSuccess"));
    }
    dialogVisible.value = false;
    emit("refresh");
    await loadCases();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}

function resetAssertionInputs() {
  if (form.value.assertion_type !== "METRIC_RECONCILIATION") form.value.baseline_metric_id = "";
  form.value.expected_value = "";
  form.value.absolute_tolerance = "";
  form.value.relative_tolerance = "";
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

function setStatusFilter(value: "ALL" | "PASS" | "ISSUES") {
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

function statusType(status?: string) {
  if (status === "PASS") return "success";
  if (status === "FAIL") return "warning";
  if (status === "ERROR") return "danger";
  return "info";
}

function metricLabel(metricId?: string) {
  const metric = metrics.value.find((item) => item.id === metricId);
  return metric ? `${metric.name} (${metric.code})` : metricId || "-";
}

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
watch(
  () => form.value.metric_id,
  () => {
    if (!editingCase.value) onMetricChanged();
  },
);
watch(structuredArguments, syncArgumentsJson, { deep: true });

onMounted(() => {
  loadMetrics();
  loadCases();
});
</script>

<template>
  <div class="validation-workbench flex flex-col gap-4">
    <ConsoleToolbar>
      <div>
        <div class="text-base font-semibold text-[var(--ep-text-color-primary)]">
          {{ t("validation.title") }}
        </div>
        <div class="mt-1 text-xs text-[var(--ep-text-color-secondary)]">
          {{ t("validation.subtitle") }}
        </div>
      </div>
      <template #actions>
        <el-button :icon="Refresh" @click="loadCases">{{ t("common.refresh") }}</el-button>
        <el-button
          :loading="batchRunning"
          :disabled="!enabledCases.length"
          @click="runAllEnabledCases"
          >{{ t("validation.runAll") }}</el-button
        >
        <el-button :icon="Plus" @click="openCreate">{{ t("validation.createButton") }}</el-button>
      </template>
    </ConsoleToolbar>

    <div v-if="batchRunning" class="batch-progress" aria-live="polite">
      <span>{{ t("validation.batchProgress", { done: batchDone, total: batchTotal }) }}</span>
      <div class="batch-progress-track">
        <div class="batch-progress-bar" :style="{ width: `${batchProgress}%` }"></div>
      </div>
    </div>

    <div class="validation-summary">
      <button type="button" :aria-pressed="statusFilter === 'ALL'" @click="setStatusFilter('ALL')">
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
      <button type="button" :aria-pressed="statusFilter === 'ALL'" @click="setStatusFilter('ALL')">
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
        <el-table-column prop="name" :label="t('common.name')" min-width="170">
          <template #default="{ row }"><ListCellText :value="row.name" /></template>
        </el-table-column>
        <el-table-column prop="question" :label="t('validation.question')" min-width="240">
          <template #default="{ row }"><ListCellText :value="row.question" /></template>
        </el-table-column>
        <el-table-column :label="t('validation.metric')" min-width="180">
          <template #default="{ row }"
            ><ListCellText :value="metricLabel(row.metric_id)"
          /></template>
        </el-table-column>
        <!-- @vue-generic {ValidationCaseVO} -->
        <el-table-column :label="t('validation.status')" width="155" align="center">
          <template #default="{ row }">
            <div class="flex items-center justify-center gap-1.5">
              <el-tag :type="statusType(row.last_status)" size="small">{{
                resultLabel(row)
              }}</el-tag>
              <span
                v-if="isMetricStale(row)"
                class="stale-warning truncate"
                :title="t('validation.stale')"
                >{{ t("validation.stale") }}</span
              >
            </div>
          </template>
        </el-table-column>
        <el-table-column :label="t('validation.lastRunAt')" width="165">
          <template #default="{ row }">{{
            row.last_run_at ? formatDateTime(row.last_run_at) : "-"
          }}</template>
        </el-table-column>
        <el-table-column
          v-if="!compactColumns"
          :label="t('validation.lastMessage')"
          min-width="210"
        >
          <template #default="{ row }"><ListCellText :value="row.last_message || '-'" /></template>
        </el-table-column>
        <!-- @vue-generic {ValidationCaseVO} -->
        <el-table-column
          class-name="console-action-column"
          fixed="right"
          :label="t('common.actions')"
          :width="compactActions ? 76 : 230"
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
                  run: () => openEdit(row),
                  disabled: resultRestricted(row),
                  inline: true,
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

    <el-dialog
      v-model="dialogVisible"
      :title="editingCase ? t('validation.editTitle') : t('validation.createTitle')"
      width="min(680px, calc(100vw - 32px))"
      destroy-on-close
    >
      <el-form ref="validationForm" :model="form" :rules="reconciliationRules" label-position="top">
        <div class="grid grid-cols-1 gap-4 md:grid-cols-2">
          <el-form-item :label="t('common.name')" required>
            <el-input v-model="form.name" />
          </el-form-item>
          <el-form-item :label="t('validation.metric')" required>
            <el-select
              v-model="form.metric_id"
              :disabled="Boolean(editingCase)"
              filterable
              class="w-full"
            >
              <el-option
                v-for="option in metricOptions"
                :key="option.value"
                :label="option.label"
                :value="option.value"
              />
            </el-select>
          </el-form-item>
        </div>
        <el-form-item :label="t('validation.question')" required>
          <el-input v-model="form.question" type="textarea" :rows="2" />
        </el-form-item>
        <div class="arguments-editor">
          <div class="mb-2 flex items-center justify-between gap-3">
            <span class="text-sm font-medium">{{ t("validation.arguments") }}</span>
            <el-button link type="primary" @click="toggleAdvancedArguments">
              {{
                advancedArguments ? t("validation.structuredMode") : t("validation.advancedMode")
              }}
            </el-button>
          </div>
          <template v-if="!advancedArguments">
            <div v-if="metricParameters.length" class="grid grid-cols-1 gap-4 md:grid-cols-2">
              <el-form-item
                v-for="parameter in metricParameters"
                :key="parameter.name"
                :label="parameter.name"
                :required="parameter.required"
              >
                <ParameterInput
                  v-model="structuredArguments[parameter.name]"
                  :parameter="parameter"
                />
              </el-form-item>
            </div>
            <p v-else class="text-sm text-[var(--ep-text-color-secondary)]">
              {{ t("validation.noMetricParameters") }}
            </p>
          </template>
          <el-form-item v-else :label="t('validation.argumentsJson')">
            <el-input v-model="form.argumentsJson" type="textarea" :rows="7" class="font-mono" />
          </el-form-item>
        </div>
        <div class="grid grid-cols-1 gap-4 md:grid-cols-3">
          <el-form-item :label="t('validation.assertionType')">
            <el-select v-model="form.assertion_type" class="w-full" @change="resetAssertionInputs">
              <el-option label="EXECUTION_SUCCESS" value="EXECUTION_SUCCESS" />
              <el-option label="NON_EMPTY" value="NON_EMPTY" />
              <el-option label="ROW_COUNT" value="ROW_COUNT" />
              <el-option :label="t('validation.metricValueAssertion')" value="METRIC_VALUE" />
              <el-option
                :label="t('validation.reconciliationAssertion')"
                value="METRIC_RECONCILIATION"
              />
            </el-select>
          </el-form-item>
          <el-form-item
            v-if="form.assertion_type === 'METRIC_RECONCILIATION'"
            :label="t('validation.baselineMetric')"
            prop="baseline_metric_id"
          >
            <el-select v-model="form.baseline_metric_id" class="w-full" filterable>
              <el-option
                v-for="option in metricOptions.filter(({ value }) => value !== form.metric_id)"
                :key="option.value"
                :label="option.label"
                :value="option.value"
              />
            </el-select>
          </el-form-item>
          <el-form-item v-else :label="t('validation.expectedValue')">
            <el-input
              v-model.trim="form.expected_value"
              :disabled="!['ROW_COUNT', 'METRIC_VALUE'].includes(form.assertion_type || '')"
            />
          </el-form-item>
          <el-form-item :label="t('validation.owner')">
            <el-input v-model="form.owner" />
          </el-form-item>
        </div>
        <template
          v-if="['METRIC_VALUE', 'METRIC_RECONCILIATION'].includes(form.assertion_type || '')"
        >
          <div class="grid grid-cols-1 gap-4 md:grid-cols-2">
            <el-form-item :label="t('validation.absoluteTolerance')">
              <el-input v-model="form.absolute_tolerance" maxlength="128" />
            </el-form-item>
            <el-form-item :label="t('validation.relativeTolerance')">
              <el-input v-model="form.relative_tolerance" maxlength="128" />
            </el-form-item>
          </div>
        </template>
        <div class="grid grid-cols-1 gap-4 md:grid-cols-2">
          <el-form-item :label="t('validation.dimensions')">
            <el-select
              v-model="form.dimensions"
              multiple
              filterable
              allow-create
              default-first-option
              class="w-full"
              :placeholder="t('validation.dimensionsPlaceholder')"
            >
              <el-option
                v-for="dimension in dimensionOptions"
                :key="dimension"
                :label="dimension"
                :value="dimension"
              />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('validation.enabled')">
            <el-switch v-model="form.enabled" />
          </el-form-item>
        </div>
        <el-form-item :label="t('common.description')">
          <el-input v-model="form.description" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">{{ t("common.cancel") }}</el-button>
        <el-button type="primary" :loading="saving" @click="saveCase">{{
          t("common.save")
        }}</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="detailVisible" :title="detailCase?.name" size="min(720px, 100vw)">
      <div v-if="detailCase" class="flex flex-col gap-4">
        <el-descriptions :column="2" border>
          <el-descriptions-item :label="t('validation.status')">
            <el-tag :type="statusType(detailCase.last_status)" size="small">{{
              resultLabel(detailCase)
            }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('validation.lastRunAt')">{{
            detailCase.last_run_at ? formatDateTime(detailCase.last_run_at) : "-"
          }}</el-descriptions-item>
          <el-descriptions-item :label="t('validation.metric')" :span="2">{{
            metricLabel(detailCase.metric_id)
          }}</el-descriptions-item>
          <el-descriptions-item :label="t('validation.question')" :span="2">{{
            detailCase.question
          }}</el-descriptions-item>
          <template
            v-if="
              ['METRIC_VALUE', 'METRIC_RECONCILIATION'].includes(detailCase.assertion_type || '') &&
              !resultRestricted(detailCase)
            "
          >
            <el-descriptions-item
              v-if="detailCase.assertion_type === 'METRIC_VALUE'"
              :label="t('validation.expectedValue')"
              :span="2"
              >{{ detailCase.expected_value }}</el-descriptions-item
            >
            <template v-else>
              <el-descriptions-item :label="t('validation.baselineMetric')" :span="2">{{
                metricLabel(detailCase.baseline_metric_id)
              }}</el-descriptions-item>
              <el-descriptions-item :label="t('validation.metricValueAssertion')">{{
                detailCase.last_evidence?.metric_value ?? "-"
              }}</el-descriptions-item>
              <el-descriptions-item :label="t('validation.baselineValue')">{{
                detailCase.last_evidence?.baseline_value ?? "-"
              }}</el-descriptions-item>
            </template>
            <el-descriptions-item :label="t('validation.absoluteTolerance')">{{
              detailCase.absolute_tolerance || "0"
            }}</el-descriptions-item>
            <el-descriptions-item :label="t('validation.relativeTolerance')">{{
              detailCase.relative_tolerance || "0"
            }}</el-descriptions-item>
          </template>
          <el-descriptions-item :label="t('validation.lastMessage')" :span="2">{{
            detailCase.last_message || "-"
          }}</el-descriptions-item>
          <el-descriptions-item :label="t('validation.lastMetricRevision')">{{
            detailCase.last_metric_revision ? `v${detailCase.last_metric_revision}` : "-"
          }}</el-descriptions-item>
          <el-descriptions-item :label="t('validation.duration')">{{
            detailCase.last_duration_ms ? `${detailCase.last_duration_ms}ms` : "-"
          }}</el-descriptions-item>
        </el-descriptions>
        <div v-if="!resultRestricted(detailCase)">
          <div class="mb-2 text-sm font-semibold">{{ t("validation.evidence") }}</div>
          <pre
            class="max-h-80 overflow-auto rounded-lg bg-[var(--ep-fill-color)] p-3 text-xs leading-5"
            >{{ formatJson(detailCase.last_evidence) }}</pre>
        </div>
        <div>
          <div class="mb-2 text-sm font-semibold">{{ t("validation.argumentsJson") }}</div>
          <pre
            class="max-h-48 overflow-auto rounded-lg bg-[var(--ep-fill-color)] p-3 text-xs leading-5"
            >{{ formatJson(detailCase.arguments) }}</pre>
        </div>
      </div>
    </el-drawer>
  </div>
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
  font-size: 12px;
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

.stale-warning {
  color: var(--ep-color-warning);
  font-size: 11px;
  line-height: 1;
}
</style>
