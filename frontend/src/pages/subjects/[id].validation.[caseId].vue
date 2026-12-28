<route lang="yaml">
meta:
  activeMenu: /subjects
  admin: true
</route>

<script setup lang="ts">
import { Switch } from "~/components/ui/switch";
import { Input } from "~/components/ui/input";
import {
  Select,
  SelectTrigger,
  SelectValue,
  SelectItem,
  SelectContent,
} from "~/components/ui/select";
import { Textarea } from "~/components/ui/textarea";
import { Button } from "~/components/ui/button";
import { computed, nextTick, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { useQueryClient } from "@tanstack/vue-query";
import { toast } from "vue-sonner";
import type { MetricVO } from "~/api/metric";
import { listMetrics } from "~/api/metric";
import { getSubject } from "~/api/subject";
import type { ValidationCasePayload, ValidationCaseVO } from "~/api/validation-case";
import {
  createValidationCase,
  getValidationCase,
  updateValidationCase,
} from "~/api/validation-case";
import { allPages, notifyError } from "~/api/http";
import { subjectKeys } from "~/api/query-keys";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import ParameterInput from "~/components/mcp-service/ParameterInput.vue";
import { useDirtySnapshot, workspaceListLocation } from "~/composables/useWorkspaceRoute";

type CaseForm = ValidationCasePayload & { argumentsJson: string; dimensions: string[] };

const { t } = useI18n();
const route = useRoute("/subjects/[id].validation.[caseId]");
const router = useRouter();
const queryClient = useQueryClient();
const subjectId = computed(() => route.params.id);
const caseId = computed(() => route.params.caseId);
const isEdit = computed(() => caseId.value !== "new");
const backTo = computed(() => ({
  path: `/subjects/${encodeURIComponent(subjectId.value)}/validation`,
  query: route.query,
}));

const loading = ref(true);
const loadFailed = ref(false);
const saving = ref(false);
const subjectName = ref("");
const metrics = ref<MetricVO[]>([]);
const editingCase = ref<ValidationCaseVO | null>(null);
const advancedArguments = ref(false);
const structuredArguments = ref<Record<string, unknown>>({});

const emptyForm = (): CaseForm => ({
  name: "",
  description: "",
  metric_id: "",
  baseline_metric_id: "",
  question: "",
  argumentsJson: "{}",
  dimensions: [],
  assertion_type: "EXECUTION_SUCCESS",
  expected_value: "",
  absolute_tolerance: "",
  relative_tolerance: "",
  owner: "",
  enabled: true,
});

const form = ref(emptyForm());
const issue = ref<{ field: keyof CaseForm; message: string }>();
const fieldError = (field: keyof CaseForm) =>
  issue.value?.field === field ? issue.value.message : "";

async function focusProblem(field: keyof CaseForm, message: string) {
  issue.value = { field, message };
  await nextTick();
  const control = document.getElementById(`case-field-${field}`);
  control?.focus({ preventScroll: true });
  control?.scrollIntoView({ block: "center" });
}

const { dirty, markClean } = useDirtySnapshot(() => [form.value, structuredArguments.value]);

const restricted = computed(() => editingCase.value?.last_evidence?.result_redacted === true);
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
const hasTolerance = computed(() =>
  ["METRIC_VALUE", "METRIC_RECONCILIATION"].includes(form.value.assertion_type || ""),
);

const title = computed(() =>
  isEdit.value ? editingCase.value?.name || t("validation.editTitle") : t("validation.createTitle"),
);
const breadcrumbs = computed(() => [
  { label: t("subject.title"), to: workspaceListLocation("/subjects", route.query) },
  {
    label: subjectName.value || subjectId.value,
    to: { path: `/subjects/${encodeURIComponent(subjectId.value)}`, query: route.query },
  },
  { label: t("validation.title"), to: backTo.value },
  { label: title.value },
]);
const assertionOptions = computed(() => [
  { value: "EXECUTION_SUCCESS", label: "EXECUTION_SUCCESS" },
  { value: "NON_EMPTY", label: "NON_EMPTY" },
  { value: "ROW_COUNT", label: "ROW_COUNT" },
  { value: "METRIC_VALUE", label: t("validation.metricValueAssertion") },
  { value: "METRIC_RECONCILIATION", label: t("validation.reconciliationAssertion") },
]);
const summaryFacts = computed<InfoListItem[]>(() => [
  { key: "metric", label: t("validation.metric"), value: selectedMetric.value?.name, wrap: true },
  {
    key: "parameters",
    label: t("validation.arguments"),
    value: metricParameters.value.map((parameter) => parameter.name).join(", "),
    wrap: true,
  },
  {
    key: "dimensions",
    label: t("validation.dimensions"),
    value: form.value.dimensions.join(", "),
    wrap: true,
  },
  {
    key: "assertion",
    label: t("validation.assertionType"),
    value: assertionOptions.value.find((option) => option.value === form.value.assertion_type)
      ?.label,
  },
  { key: "owner", label: t("validation.owner"), value: form.value.owner },
]);

function syncArgumentsJson() {
  form.value.argumentsJson = JSON.stringify(structuredArguments.value || {}, null, 2);
}

function initializeArguments(existing?: Record<string, unknown>) {
  structuredArguments.value = { ...(existing || {}) };
  syncArgumentsJson();
}

function onMetricChanged() {
  if (form.value.baseline_metric_id === form.value.metric_id) {
    form.value.baseline_metric_id = "";
  }
  if (advancedArguments.value) return;
  const current = { ...structuredArguments.value };
  const allowed = new Set(metricParameters.value.map((parameter) => parameter.name));
  for (const key of Object.keys(current)) {
    if (!allowed.has(key) && key !== "start_time" && key !== "end_time") delete current[key];
  }
  initializeArguments(current);
}

function parseJsonObject(raw: string): Record<string, unknown> | null {
  try {
    const parsed = JSON.parse(raw || "{}");
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) throw new Error("invalid");
    return parsed;
  } catch {
    void focusProblem("argumentsJson", t("validation.argumentsInvalid"));
    return null;
  }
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

function fill(item: ValidationCaseVO | null) {
  advancedArguments.value = false;
  if (!item) {
    form.value = emptyForm();
    initializeArguments();
    return;
  }
  form.value = {
    ...emptyForm(),
    name: item.name || "",
    description: item.description || "",
    metric_id: item.metric_id,
    baseline_metric_id: item.baseline_metric_id || "",
    question: item.question || "",
    dimensions: [...(item.dimensions || [])],
    assertion_type: item.assertion_type || "EXECUTION_SUCCESS",
    expected_value: item.expected_value || "",
    absolute_tolerance: item.absolute_tolerance || "",
    relative_tolerance: item.relative_tolerance || "",
    owner: item.owner || "",
    enabled: item.enabled !== false,
  };
  initializeArguments(item.arguments || {});
}

async function load() {
  loading.value = true;
  loadFailed.value = false;
  try {
    const [subject, metricItems, current] = await Promise.all([
      getSubject(subjectId.value),
      // Metric options only fill the pickers; the case stays editable without them.
      allPages((page) => listMetrics(subjectId.value, page, 100)).catch((error: unknown) => {
        notifyError(error, t("common.loadFailed"));
        return [] as MetricVO[];
      }),
      isEdit.value ? getValidationCase(caseId.value) : Promise.resolve(null),
    ]);
    // A case id from another subject must not open under this subject's breadcrumb.
    if (current && current.subject_id !== subjectId.value) throw new Error("not-found");
    subjectName.value = subject.name;
    metrics.value = metricItems;
    editingCase.value = current || null;
    fill(current || null);
    await nextTick();
    markClean();
  } catch {
    loadFailed.value = true;
  } finally {
    loading.value = false;
  }
}

watch([subjectId, caseId], load, { immediate: true });
watch(
  () => form.value.metric_id,
  () => {
    if (!editingCase.value) onMetricChanged();
  },
);
watch(structuredArguments, syncArgumentsJson, { deep: true });
watch(
  () => ({ ...form.value }),
  (next, previous) => {
    const field = issue.value?.field;
    if (field && next[field] !== previous[field]) issue.value = undefined;
  },
);
watch(
  () => form.value.assertion_type,
  () => {
    if (issue.value?.field === "baseline_metric_id" || issue.value?.field === "expected_value")
      issue.value = undefined;
  },
);

function resetAssertionInputs() {
  if (form.value.assertion_type !== "METRIC_RECONCILIATION") form.value.baseline_metric_id = "";
  form.value.expected_value = "";
  form.value.absolute_tolerance = "";
  form.value.relative_tolerance = "";
}

async function save() {
  if (saving.value || restricted.value || (isEdit.value && !dirty.value)) return;
  if (!form.value.name.trim()) {
    return focusProblem("name", t("common.required", { name: t("common.name") }));
  }
  if (!form.value.metric_id) {
    return focusProblem("metric_id", t("common.selectRequired", { name: t("validation.metric") }));
  }
  if (!form.value.question?.trim()) {
    return focusProblem("question", t("common.required", { name: t("validation.question") }));
  }
  const args = advancedArguments.value
    ? parseJsonObject(form.value.argumentsJson)
    : { ...structuredArguments.value };
  if (!args) return;
  if (form.value.assertion_type === "METRIC_VALUE" && !form.value.expected_value?.trim()) {
    return focusProblem("expected_value", t("validation.metricValueRequired"));
  }
  if (form.value.assertion_type === "METRIC_RECONCILIATION" && !form.value.baseline_metric_id) {
    return focusProblem("baseline_metric_id", t("validation.baselineMetricRequired"));
  }
  saving.value = true;
  try {
    const payload: ValidationCasePayload = {
      name: form.value.name,
      description: form.value.description || "",
      metric_id: form.value.metric_id,
      question: form.value.question,
      arguments: args,
      dimensions: form.value.dimensions,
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
    if (hasTolerance.value) {
      payload.absolute_tolerance = form.value.absolute_tolerance?.trim() || "";
      payload.relative_tolerance = form.value.relative_tolerance?.trim() || "";
    }
    if (editingCase.value) {
      const updatePayload = { ...payload };
      delete updatePayload.metric_id;
      await updateValidationCase(editingCase.value.id, updatePayload);
      toast.success(t("validation.updateSuccess"));
    } else {
      await createValidationCase(subjectId.value, payload);
      toast.success(t("validation.createSuccess"));
    }
    markClean();
    // The workspace may still cache this subject's cases and publish check.
    void queryClient.invalidateQueries({ queryKey: subjectKeys.subject(subjectId.value) });
    await nextTick();
    // A created case replaces the blank /new entry so Back does not reopen an empty form.
    await (editingCase.value ? router.push(backTo.value) : router.replace(backTo.value));
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <EditorPageShell
    :breadcrumbs="breadcrumbs"
    :title="title"
    :back="backTo"
    :creating="!isEdit"
    :dirty="dirty"
    :saving="saving"
    :loading="loading"
    :load-failed="loadFailed"
    :save-disabled="restricted || (isEdit && !dirty)"
    footer-actions
    @save="save"
    @retry="load"
  >
    <StatusBadge v-if="restricted" role="status" class="mb-5" tone="warning">{{
      t("validation.editRestricted")
    }}</StatusBadge>
    <el-form :model="form" :disabled="restricted || saving" label-position="top">
      <PageSection :level="3" :title="t('validation.sectionQuestion')">
        <div class="grid grid-cols-1 gap-x-4 md:grid-cols-2">
          <el-form-item :label="t('common.name')" required :error="fieldError('name')">
            <Input id="case-field-name" v-model="form.name" />
          </el-form-item>
          <el-form-item :label="t('validation.metric')" required :error="fieldError('metric_id')">
            <el-select
              id="case-field-metric_id"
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
          <el-form-item
            :label="t('validation.question')"
            :error="fieldError('question')"
            required
            class="col-span-full"
          >
            <Textarea id="case-field-question" v-model="form.question" :rows="2" />
          </el-form-item>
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
          <el-form-item :label="t('validation.owner')">
            <Input v-model="form.owner" />
          </el-form-item>
          <el-form-item :label="t('common.description')" class="col-span-full">
            <Textarea v-model="form.description" :rows="2" />
          </el-form-item>
        </div>
      </PageSection>

      <PageSection :level="3" :title="t('validation.arguments')">
        <template #actions>
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="saving"
            @click="toggleAdvancedArguments"
          >
            {{ advancedArguments ? t("validation.structuredMode") : t("validation.advancedMode") }}
          </Button>
        </template>
        <template v-if="!advancedArguments">
          <div v-if="metricParameters.length" class="grid grid-cols-1 gap-x-4 md:grid-cols-2">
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
          <p v-else class="empty-note">{{ t("validation.noMetricParameters") }}</p>
        </template>
        <el-form-item
          v-else
          :label="t('validation.argumentsJson')"
          :error="fieldError('argumentsJson')"
        >
          <Textarea
            id="case-field-argumentsJson"
            v-model="form.argumentsJson"
            :rows="7"
            spellcheck="false"
            class="mono-input"
          />
        </el-form-item>
      </PageSection>

      <PageSection :level="3" :title="t('validation.sectionAssertion')">
        <div class="grid grid-cols-1 gap-x-4 md:grid-cols-2">
          <el-form-item :label="t('validation.assertionType')">
            <Select v-model="form.assertion_type" @update:model-value="resetAssertionInputs"
              ><SelectTrigger class="w-full"><SelectValue /></SelectTrigger
              ><SelectContent
                ><SelectItem
                  v-for="option in assertionOptions"
                  :key="option.value"
                  :value="option.value"
                  >{{ option.label }}</SelectItem
                ></SelectContent
              ></Select
            >
          </el-form-item>
          <el-form-item
            v-if="form.assertion_type === 'METRIC_RECONCILIATION'"
            :label="t('validation.baselineMetric')"
            :error="fieldError('baseline_metric_id')"
            required
          >
            <el-select
              id="case-field-baseline_metric_id"
              v-model="form.baseline_metric_id"
              class="w-full"
              filterable
            >
              <el-option
                v-for="option in metricOptions.filter(({ value }) => value !== form.metric_id)"
                :key="option.value"
                :label="option.label"
                :value="option.value"
              />
            </el-select>
          </el-form-item>
          <el-form-item
            v-else
            :label="t('validation.expectedValue')"
            :required="form.assertion_type === 'METRIC_VALUE'"
            :error="fieldError('expected_value')"
          >
            <Input
              id="case-field-expected_value"
              v-model.trim="form.expected_value"
              :disabled="
                restricted ||
                saving ||
                !['ROW_COUNT', 'METRIC_VALUE'].includes(form.assertion_type || '')
              "
            />
          </el-form-item>
          <template v-if="hasTolerance">
            <el-form-item :label="t('validation.absoluteTolerance')">
              <Input v-model="form.absolute_tolerance" maxlength="128" />
            </el-form-item>
            <el-form-item :label="t('validation.relativeTolerance')">
              <Input v-model="form.relative_tolerance" maxlength="128" />
            </el-form-item>
          </template>
          <el-form-item :label="t('validation.enabled')">
            <Switch v-model="form.enabled" :aria-label="t('validation.enabled')" />
          </el-form-item>
        </div>
      </PageSection>
    </el-form>

    <template #aside>
      <PageSection :level="3" :title="t('validation.reviewTitle')">
        <InfoList :items="summaryFacts" />
      </PageSection>
    </template>
  </EditorPageShell>
</template>

<style scoped>
.empty-note {
  margin: 0;
  color: var(--ep-text-color-secondary);
}

.mono-input {
  font-family: var(--font-mono);
}
</style>
