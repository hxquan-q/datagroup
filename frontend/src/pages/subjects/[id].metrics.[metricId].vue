<route lang="yaml">
meta:
  activeMenu: /subjects
  admin: true
</route>

<script setup lang="ts">
import SearchSelect from "~/components/common/SearchSelect.vue";
import {
  NumberField,
  NumberFieldContent,
  NumberFieldInput,
  NumberFieldDecrement,
  NumberFieldIncrement,
} from "~/components/ui/number-field";
import { TagsInput } from "~/components/ui/tags-input";
import { computed, nextTick, onScopeDispose, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { useQueryClient } from "@tanstack/vue-query";
import { toast } from "vue-sonner";
import type { MetricDimension, MetricPayload, MetricVO } from "~/api/metric";
import { createMetric, getMetric, updateMetric } from "~/api/metric";
import { subjectKeys } from "~/api/query-keys";
import { getSubject } from "~/api/subject";
import { normalizeError } from "~/api/http";
import { resolveErrorMessage } from "~/api/error";
import { Input } from "~/components/ui/input";
import { Textarea } from "~/components/ui/textarea";
import MetricEditorMappings from "~/components/subject/MetricEditorMappings.vue";
import {
  checkMetricEditor,
  type EditorIssue,
  type MetricEditorTab,
} from "~/components/subject/metricEditorValidation";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import { useConcepts } from "~/components/subject/useConcepts";
import { metricEditorQuery, returnToCheck } from "~/components/subject/validation-recheck-route";
import { useDirtySnapshot, workspaceListLocation } from "~/composables/useWorkspaceRoute";

type MetricForm = MetricPayload & { sql_template: string; dimension_mappings: MetricDimension[] };

const { t } = useI18n();
const route = useRoute("/subjects/[id].metrics.[metricId]");
const router = useRouter();
const queryClient = useQueryClient();
const subjectId = computed(() => route.params.id);
const metricId = computed(() => route.params.metricId);
const isEdit = computed(() => metricId.value !== "new");
const checkReturn = computed(() => returnToCheck(subjectId.value, metricId.value, route.query));
const backTo = computed(
  () =>
    checkReturn.value ?? {
      path: `/subjects/${encodeURIComponent(subjectId.value)}/metrics`,
      query: metricEditorQuery(route.query),
    },
);

const loading = ref(true);
const loadFailed = ref(false);
const saving = ref(false);
const subjectName = ref("");
const metric = ref<MetricVO | null>(null);
const { data: concepts, isFetching: conceptsLoading } = useConcepts(
  () => subjectId.value,
  () => true,
);

const form = ref<MetricForm>(emptyForm());
const parametersJson = ref("[]");
const firstPass = ref({ json: "" });
const tab = ref<MetricEditorTab>("identity");
const issue = ref<EditorIssue>();
const submitError = ref("");
const errorRegion = ref<HTMLElement>();
const tabItems = computed(() => [
  { key: "identity", label: t("metric.editor.identityTab") },
  { key: "calculation", label: t("metric.editor.calculationTab") },
  { key: "dimensions", label: t("metric.editor.dimensionsTab") },
  { key: "execution", label: t("metric.editor.executionTab") },
]);

function setTab(value: string) {
  const candidate = tabItems.value.find((item) => item.key === value);
  if (candidate) tab.value = candidate.key as MetricEditorTab;
}

const issueText = computed(() => {
  const problem = issue.value;
  if (!problem) return "";
  switch (problem.reason) {
    case "required":
      return t("common.required", {
        name: problem.field === "code" ? t("metric.code") : t("common.name"),
      });
    case "definition":
      return t("metric.definitionRequired");
    case "mapping":
      return t("metric.dimensionMappingRequired");
    case "firstPass":
      return t("metric.firstPassInvalid");
    case "json":
      return t("metric.parametersInvalid");
    case "parameterFields":
      return t("metric.parameterTypeRequired");
    case "duplicate":
      return t("metric.parameterDuplicate", { name: problem.name });
    case "range":
      return t("metric.editor.range", { max: problem.max });
  }
  return "";
});
const invalid = (field: EditorIssue["field"]) => issue.value?.field === field || undefined;
const described = (field: EditorIssue["field"]) =>
  invalid(field) ? "metric-editor-error" : undefined;
const parameterCount = computed(() => {
  try {
    const parsed: unknown = JSON.parse(parametersJson.value.trim() || "[]");
    return Array.isArray(parsed) ? parsed.length : null;
  } catch {
    return null;
  }
});
const { dirty, markClean } = useDirtySnapshot(() => [
  form.value,
  parametersJson.value,
  firstPass.value.json,
]);

const title = computed(() =>
  isEdit.value ? metric.value?.name || t("metric.editTitle") : t("metric.createTitle"),
);
const breadcrumbs = computed(() => [
  { label: t("subject.title"), to: workspaceListLocation("/subjects", route.query) },
  {
    label: subjectName.value || subjectId.value,
    to: {
      path: `/subjects/${encodeURIComponent(subjectId.value)}`,
      query: metricEditorQuery(route.query),
    },
  },
  { label: t(checkReturn.value ? "validation.title" : "metric.title"), to: backTo.value },
  { label: title.value },
]);
const reviewFacts = computed<InfoListItem[]>(() =>
  [
    ...(tab.value !== "identity"
      ? [
          {
            key: "code",
            label: t("metric.code"),
            value: form.value.code,
            mono: true,
            copyable: true,
          },
          { key: "owner", label: t("metric.owner"), value: form.value.owner },
        ]
      : []),
    ...(tab.value !== "calculation"
      ? [{ key: "grain", label: t("metric.grain"), value: form.value.grain }]
      : []),
    ...(tab.value !== "dimensions"
      ? [
          {
            key: "dims",
            label: t("metric.allowedDimensions"),
            value: form.value.allowed_dimensions?.length || undefined,
          },
        ]
      : []),
    ...(tab.value !== "execution"
      ? [
          {
            key: "parameters",
            label: t("metric.parameters"),
            value: parameterCount.value || undefined,
          },
        ]
      : []),
  ].filter((item) => Boolean(item.value)),
);

function emptyForm(): MetricForm {
  return {
    code: "",
    name: "",
    description: "",
    aliases: [],
    owner: "",
    grain: "",
    time_field: "",
    time_zone: "Asia/Shanghai",
    allowed_dimensions: [],
    dimension_mappings: [],
    measure_expression: "",
    numerator_expression: "",
    denominator_expression: "",
    permission_dimension: "",
    fact_schema: "",
    fact_table_name: "",
    sql_template: "",
    parameters: [],
    timeout: 30,
    max_rows: 1000,
  };
}

function fill(value: MetricVO | null) {
  firstPass.value.json = value?.first_pass_dedup
    ? JSON.stringify(value.first_pass_dedup, null, 2)
    : "";
  if (!value) {
    form.value = emptyForm();
    parametersJson.value = "[]";
    return;
  }
  form.value = {
    code: value.code,
    concept_id: value.concept_id || undefined,
    name: value.name,
    description: value.description || "",
    aliases: [...(value.aliases || [])],
    owner: value.owner || "",
    grain: value.grain || "",
    time_field: value.time_field || "",
    time_zone: value.time_zone || "",
    allowed_dimensions: [...(value.allowed_dimensions || [])],
    dimension_mappings: (value.dimension_mappings || []).map(({ tableName, ...item }) => ({
      ...item,
      table_name: item.table_name ?? tableName,
    })),
    measure_expression: value.measure_expression || "",
    numerator_expression: value.numerator_expression || "",
    denominator_expression: value.denominator_expression || "",
    permission_dimension: value.permission_dimension || "",
    fact_schema: value.fact_schema || "",
    fact_table_name: value.fact_table_name || "",
    sql_template: value.sql_template || "",
    parameters: value.parameters || [],
    timeout: value.timeout ?? 30,
    max_rows: value.max_rows ?? 1000,
  };
  parametersJson.value = JSON.stringify(value.parameters || [], null, 2);
}

let activeLoad: AbortController | undefined;
onScopeDispose(() => activeLoad?.abort());

async function load() {
  activeLoad?.abort();
  const request = new AbortController();
  activeLoad = request;
  const subjectKey = subjectId.value;
  const metricKey = metricId.value;
  loading.value = true;
  loadFailed.value = false;
  submitError.value = "";
  issue.value = undefined;
  tab.value = "identity";
  metric.value = null;
  try {
    const [subject, current] = await Promise.all([
      getSubject(subjectKey, request.signal),
      metricKey !== "new" ? getMetric(metricKey, request.signal) : Promise.resolve(null),
    ]);
    if (request.signal.aborted) return;
    subjectName.value = subject.name;
    if (current && (current.subject_id !== subjectKey || current.id !== metricKey)) {
      loadFailed.value = true;
      return;
    }
    metric.value = current;
    fill(current);
    markClean();
  } catch {
    if (!request.signal.aborted) loadFailed.value = true;
  } finally {
    if (activeLoad === request) loading.value = false;
  }
}

watch([subjectId, metricId], load, { immediate: true });
watch(
  [form, parametersJson, firstPass],
  () => {
    issue.value = undefined;
    submitError.value = "";
  },
  { deep: true },
);

async function focusProblem(problem: EditorIssue) {
  issue.value = problem;
  tab.value = problem.tab;
  await nextTick();
  const mapping =
    problem.field === "mapping"
      ? document.querySelector<HTMLElement>('.mapping-list [aria-invalid="true"]')
      : null;
  const control =
    problem.field === "mapping"
      ? mapping?.matches("input")
        ? mapping
        : (mapping?.querySelector<HTMLElement>("input") ?? null)
      : document.getElementById(`metric-field-${problem.field}`);
  const target = control ?? errorRegion.value;
  target?.focus({ preventScroll: true });
  target?.scrollIntoView({ block: "nearest" });
}

async function save() {
  if (saving.value || loadFailed.value || loading.value || (isEdit.value && !metric.value)) return;
  submitError.value = "";
  const check = checkMetricEditor(form.value, parametersJson.value, firstPass.value.json);
  if (!check.valid) {
    await focusProblem(check.issue);
    return;
  }
  const edited = metric.value;
  const subjectKey = subjectId.value;
  const editorPath = route.path;
  saving.value = true;
  try {
    const payload: MetricPayload = {
      ...form.value,
      code: form.value.code?.trim(),
      name: form.value.name.trim(),
      parameters: check.parameters,
      dimension_mappings: form.value.dimension_mappings.filter((item) => item.name?.trim()),
    };
    if (check.firstPass) payload.first_pass_dedup = check.firstPass;
    else if (edited?.first_pass_dedup) payload.first_pass_dedup = {};

    let savedId: string;
    if (edited) {
      delete payload.code;
      savedId = (await updateMetric(edited.id, payload)).id;
    } else {
      savedId = (await createMetric(subjectKey, payload)).id;
    }
    void queryClient.invalidateQueries({ queryKey: subjectKeys.subject(subjectKey) });
    if (route.path !== editorPath) return;
    // The quality sheet already shows revision/recheck state; avoid covering its mobile close button with a toast.
    if (!checkReturn.value)
      toast.success(t(edited ? "metric.updateSuccess" : "metric.createSuccess"));
    markClean();
    await nextTick();
    const saved = checkReturn.value ?? {
      ...backTo.value,
      query: { ...metricEditorQuery(route.query), metric: savedId },
    };
    await (edited ? router.push(saved) : router.replace(saved));
  } catch (error) {
    if (route.path !== editorPath) return;
    submitError.value = resolveErrorMessage(normalizeError(error), t("common.operationFailed"));
    await nextTick();
    errorRegion.value?.focus();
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
    :save-disabled="isEdit && !dirty"
    footer-actions
    @save="save"
    @retry="load"
  >
    <form class="metric-form" novalidate @submit.prevent="save">
      <SegmentedTabs
        :model-value="tab"
        :tabs="tabItems"
        :aria-label="t('metric.editor.tabsLabel')"
        @update:model-value="setTab"
      />
      <div
        v-if="submitError || (issue && issue.tab === tab)"
        id="metric-editor-error"
        ref="errorRegion"
        class="metric-editor-error"
        role="alert"
        tabindex="-1"
      >
        {{ submitError || issueText }}
      </div>
      <div role="tabpanel" :aria-label="tabItems.find((item) => item.key === tab)?.label">
        <PageSection
          v-if="tab === 'identity'"
          :title="t('metric.editor.identityTitle')"
          :description="t('metric.editor.identityHint')"
        >
          <div class="metric-field-grid">
            <div class="metric-field">
              <label for="metric-field-name">{{ t("common.name") }}</label>
              <Input
                id="metric-field-name"
                v-model="form.name"
                required
                :maxlength="64"
                :placeholder="t('metric.namePlaceholder')"
                :aria-invalid="invalid('name')"
                :aria-describedby="described('name')"
              />
            </div>
            <div class="metric-field">
              <label for="metric-field-code">{{ t("metric.code") }}</label>
              <Input
                id="metric-field-code"
                v-model="form.code"
                :readonly="isEdit"
                required
                :maxlength="128"
                class="metric-mono"
                spellcheck="false"
                placeholder="quality_daily_fpy"
                :aria-invalid="invalid('code')"
                :aria-describedby="described('code') || (isEdit ? 'metric-code-hint' : undefined)"
              />
              <p v-if="isEdit" id="metric-code-hint" class="field-help">
                {{ t("metric.editor.immutableCode") }}
              </p>
            </div>
            <div class="metric-field metric-field-wide">
              <label for="metric-field-description">{{ t("common.description") }}</label>
              <Textarea
                id="metric-field-description"
                v-model="form.description"
                :rows="3"
                :maxlength="1024"
                :placeholder="t('metric.descriptionPlaceholder')"
              />
            </div>
            <div class="metric-field">
              <label for="metric-field-owner">{{ t("metric.owner") }}</label>
              <Input
                id="metric-field-owner"
                v-model="form.owner"
                :maxlength="128"
                :placeholder="t('metric.ownerPlaceholder')"
              />
            </div>
            <div class="metric-field">
              <label for="metric-field-concept">{{ t("ontology.owningConcept") }}</label>
              <SearchSelect
                id="metric-field-concept"
                v-model="form.concept_id"
                :aria-label="t('ontology.owningConcept')"
                :loading="conceptsLoading"
                clearable
                :options="
                  (concepts ?? []).map((item) => ({
                    value: item.id,
                    label: `${item.name} (${item.code})`,
                  }))
                "
              />
            </div>
            <div class="metric-field metric-field-wide">
              <label for="metric-field-aliases">{{ t("common.aliases") }}</label>
              <TagsInput
                v-model="form.aliases"
                input-id="metric-field-aliases"
                :input-label="t('common.aliases')"
                :placeholder="t('metric.aliasesPlaceholder')"
              />
            </div>
          </div>
        </PageSection>

        <PageSection
          v-else-if="tab === 'calculation'"
          :title="t('metric.editor.calculationTitle')"
          :description="t('metric.editor.calculationHint')"
        >
          <div class="metric-field-grid">
            <div class="metric-field">
              <label for="metric-field-fact-table">{{ t("metric.factTable") }}</label>
              <Input
                id="metric-field-fact-table"
                v-model="form.fact_table_name"
                class="metric-mono"
                :maxlength="128"
                :aria-invalid="invalid('fact-table')"
                :aria-describedby="described('fact-table')"
              />
            </div>
            <div class="metric-field">
              <label for="metric-field-fact-schema">{{ t("metric.factSchema") }}</label>
              <Input
                id="metric-field-fact-schema"
                v-model="form.fact_schema"
                class="metric-mono"
                :maxlength="128"
              />
            </div>
            <div class="metric-field">
              <label for="metric-field-time">{{ t("metric.timeField") }}</label>
              <Input
                id="metric-field-time"
                v-model="form.time_field"
                class="metric-mono"
                :maxlength="128"
              />
            </div>
            <div class="metric-field">
              <label for="metric-field-time-zone">{{ t("metric.timeZone") }}</label>
              <Input
                id="metric-field-time-zone"
                v-model="form.time_zone"
                class="metric-mono"
                :maxlength="64"
              />
            </div>
            <div class="metric-field">
              <label for="metric-field-grain">{{ t("metric.grain") }}</label>
              <Input id="metric-field-grain" v-model="form.grain" :maxlength="128" />
            </div>
            <div class="metric-field metric-field-wide metric-field-divider">
              <h3 class="metric-field-heading">{{ t("metric.editor.expressionTitle") }}</h3>
            </div>
            <div class="metric-field metric-field-wide">
              <label for="metric-field-measure">{{ t("metric.measureExpression") }}</label>
              <Textarea
                id="metric-field-measure"
                v-model="form.measure_expression"
                class="metric-mono"
                :rows="2"
                :aria-invalid="invalid('measure')"
                :aria-describedby="described('measure')"
              />
            </div>
            <div class="metric-field">
              <label for="metric-field-numerator">{{ t("metric.numeratorExpression") }}</label>
              <Textarea
                id="metric-field-numerator"
                v-model="form.numerator_expression"
                class="metric-mono"
                :rows="2"
              />
            </div>
            <div class="metric-field">
              <label for="metric-field-denominator">{{ t("metric.denominatorExpression") }}</label>
              <Textarea
                id="metric-field-denominator"
                v-model="form.denominator_expression"
                class="metric-mono"
                :rows="2"
              />
            </div>
            <div class="metric-field metric-field-wide">
              <label for="metric-field-first-pass">{{ t("metric.firstPassDedup") }}</label>
              <Textarea
                id="metric-field-first-pass"
                v-model="firstPass.json"
                class="metric-mono"
                :rows="3"
                spellcheck="false"
                :aria-invalid="invalid('first-pass')"
                :aria-describedby="described('first-pass') || 'metric-first-pass-help'"
              />
              <p id="metric-first-pass-help" class="field-help">{{ t("metric.firstPassHelp") }}</p>
            </div>
          </div>
        </PageSection>

        <PageSection
          v-else-if="tab === 'dimensions'"
          :title="t('metric.editor.dimensionsTitle')"
          :description="t('metric.editor.dimensionsHint')"
        >
          <div class="metric-field-grid">
            <div class="metric-field">
              <label for="metric-field-dimensions">{{ t("metric.allowedDimensions") }}</label>
              <TagsInput
                v-model="form.allowed_dimensions"
                input-id="metric-field-dimensions"
                :input-label="t('metric.allowedDimensions')"
                :placeholder="t('metric.dimensionsPlaceholder')"
              />
            </div>
            <div class="metric-field">
              <label for="metric-field-permission">{{ t("metric.permissionDimension") }}</label>
              <SearchSelect
                id="metric-field-permission"
                v-model="form.permission_dimension"
                clearable
                :aria-label="t('metric.permissionDimension')"
                :placeholder="t('metric.permissionDimensionPlaceholder')"
                :options="[
                  ...new Set(
                    form.dimension_mappings.map((row) => row.name).filter((name) => name?.trim()),
                  ),
                ]"
              />
              <p class="field-help">{{ t("metric.editor.permissionHint") }}</p>
            </div>
            <MetricEditorMappings
              v-model="form.dimension_mappings"
              :subject-id="subjectId"
              :fact-schema="form.fact_schema"
              :invalid="invalid('mapping')"
              class="metric-field-wide metric-field-divider"
            />
          </div>
        </PageSection>

        <PageSection
          v-else
          :title="t('metric.editor.executionTitle')"
          :description="t('metric.editor.executionHint')"
        >
          <div class="metric-field-grid">
            <SqlTemplateEditor
              v-model="form.sql_template"
              :label="t('metric.sqlTemplate')"
              class="metric-field-wide"
            />
            <div class="metric-field metric-field-wide">
              <label for="metric-field-parameters">{{ t("metric.parametersJson") }}</label>
              <Textarea
                id="metric-field-parameters"
                v-model="parametersJson"
                :rows="6"
                class="metric-mono"
                spellcheck="false"
                :aria-invalid="invalid('parameters')"
                :aria-describedby="described('parameters')"
              />
            </div>
            <div class="metric-field">
              <label for="metric-field-timeout">{{ t("metric.timeout") }}</label>
              <NumberField v-model="form.timeout" :min="1" :max="300" :step="1" class="!w-full"
                ><NumberFieldContent
                  ><NumberFieldDecrement /><NumberFieldInput
                    id="metric-field-timeout"
                    :aria-invalid="invalid('timeout')"
                    :aria-describedby="described('timeout')"
                    class="px-8" /><NumberFieldIncrement /></NumberFieldContent
              ></NumberField>
            </div>
            <div class="metric-field">
              <label for="metric-field-max-rows">{{ t("metric.maxRows") }}</label>
              <NumberField v-model="form.max_rows" :min="1" :max="10000" :step="1" class="!w-full"
                ><NumberFieldContent
                  ><NumberFieldDecrement /><NumberFieldInput
                    id="metric-field-max-rows"
                    :aria-invalid="invalid('max-rows')"
                    :aria-describedby="described('max-rows')"
                    class="px-8" /><NumberFieldIncrement /></NumberFieldContent
              ></NumberField>
            </div>
          </div>
        </PageSection>
      </div>
    </form>

    <template v-if="reviewFacts.length" #aside>
      <PageSection
        :title="t('metric.editor.summaryTitle')"
        :description="isEdit ? t('metric.editor.summaryHint') : undefined"
      >
        <InfoList :items="reviewFacts" />
      </PageSection>
    </template>
    <template #footer-status>
      <span v-if="checkReturn">{{ t("validation.recheck.returnHint") }}</span>
    </template>
  </EditorPageShell>
</template>

<style scoped>
.metric-form {
  display: grid;
  min-width: 0;
  gap: 24px;
}
.metric-form :deep(.segmented-tabs) {
  width: fit-content;
  max-width: 100%;
}
.metric-field-grid {
  display: grid;
  min-width: 0;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  align-items: start;
  gap: 16px;
}
.metric-field {
  display: grid;
  min-width: 0;
  gap: 4px;
}
.metric-field-wide {
  grid-column: 1 / -1;
}
.metric-field-divider {
  margin-block-start: 8px;
  padding-block-start: 16px;
  border-top: 1px solid var(--stroke-default);
}
.metric-field label,
.metric-field-heading {
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 600;
}
.metric-field input[readonly] {
  background: var(--surface-subtle);
}
.metric-field .metric-mono {
  font-family: var(--font-mono);
}
.field-help {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}
.metric-editor-error {
  padding: 8px 12px;
  border-inline-start: 2px solid var(--color-destructive);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--color-destructive);
  font-size: var(--font-size-body);
}
.metric-field :deep(input),
.metric-field :deep(textarea) {
  scroll-margin-block: 72px;
}
@media (width < 680px) {
  .metric-form {
    gap: 16px;
  }
  .metric-form :deep(.segmented-tabs) {
    width: 100%;
  }
  .metric-form :deep(.segmented-tab) {
    flex: 1 0 auto;
    justify-content: center;
    padding-inline: 8px;
  }
  .metric-field-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .metric-field :deep(input) {
    min-height: 36px;
  }
}
</style>
