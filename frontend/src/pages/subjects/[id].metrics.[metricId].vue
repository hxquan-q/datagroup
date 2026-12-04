<route lang="yaml">
meta:
  activeMenu: /subjects
</route>

<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { useQueryClient } from "@tanstack/vue-query";
import { ElMessage } from "element-plus";
import type { FormInstance, FormRules } from "element-plus";
import type { MetricParameter, MetricPayload, MetricVO } from "~/api/metric";
import { createMetric, getMetric, updateMetric } from "~/api/metric";
import { subjectKeys } from "~/api/query-keys";
import { getSubject } from "~/api/subject";
import { notifyError } from "~/api/http";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import { useConcepts } from "~/components/subject/useConcepts";
import { useDirtySnapshot, workspaceListLocation } from "~/composables/useWorkspaceRoute";

type MetricForm = MetricPayload & { sql_template: string };

const { t } = useI18n();
const route = useRoute("/subjects/[id].metrics.[metricId]");
const router = useRouter();
const queryClient = useQueryClient();
const subjectId = computed(() => route.params.id);
const metricId = computed(() => route.params.metricId);
const isEdit = computed(() => metricId.value !== "new");
const backTo = computed(() => ({
  path: `/subjects/${encodeURIComponent(subjectId.value)}/metrics`,
  query: route.query,
}));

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
const firstPassForm = ref<FormInstance>();
const firstPass = ref({ json: "" });
const firstPassRules: FormRules<{ json: string }> = {
  json: [
    {
      trigger: "blur",
      validator: (_rule, value: string, callback) => {
        if (value.trim()) {
          try {
            const parsed = JSON.parse(value);
            if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) {
              callback();
              return;
            }
          } catch {
            // Invalid JSON is reported by the form item.
          }
          callback(new Error(t("metric.firstPassInvalid")));
          return;
        }
        callback();
      },
    },
  ],
};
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
    to: { path: `/subjects/${encodeURIComponent(subjectId.value)}`, query: route.query },
  },
  { label: t("metric.title"), to: backTo.value },
  { label: title.value },
]);
const mappingColumns = computed(() => [
  { key: "name", label: t("metric.dimensionName") },
  { key: "schema", label: t("metric.dimensionSchema") },
  { key: "table", label: t("metric.dimensionTable") },
  { key: "column", label: t("metric.dimensionColumn") },
]);
const reviewFacts = computed<InfoListItem[]>(() => [
  { key: "code", label: t("metric.code"), value: form.value.code, mono: true },
  { key: "name", label: t("common.name"), value: form.value.name },
  { key: "owner", label: t("metric.owner"), value: form.value.owner },
  { key: "grain", label: t("metric.grain"), value: form.value.grain },
  {
    key: "allowed-dimensions",
    label: t("metric.allowedDimensions"),
    value: form.value.allowed_dimensions?.join(", "),
    wrap: true,
  },
  { key: "parameters", label: t("metric.parameters"), value: form.value.parameters?.length || 0 },
]);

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
    dimension_mappings: (value.dimension_mappings || []).map((item) => ({ ...item })),
    measure_expression: value.measure_expression || "",
    numerator_expression: value.numerator_expression || "",
    denominator_expression: value.denominator_expression || "",
    permission_dimension: value.permission_dimension || "",
    fact_schema: value.fact_schema || "",
    fact_table_name: value.fact_table_name || "",
    sql_template: value.sql_template || "",
    parameters: value.parameters || [],
    timeout: value.timeout || 30,
    max_rows: value.max_rows || 1000,
  };
  parametersJson.value = JSON.stringify(value.parameters || [], null, 2);
}

async function load() {
  loading.value = true;
  loadFailed.value = false;
  try {
    const [subject, current] = await Promise.all([
      getSubject(subjectId.value),
      isEdit.value ? getMetric(metricId.value) : Promise.resolve(null),
    ]);
    subjectName.value = subject.name;
    metric.value = current;
    fill(current);
    markClean();
  } catch {
    loadFailed.value = true;
  } finally {
    loading.value = false;
  }
}

watch([subjectId, metricId], load, { immediate: true });

function validateBasic(): boolean {
  if (!form.value.code?.trim() || !form.value.name?.trim()) {
    ElMessage.warning(t("metric.basicRequired"));
    return false;
  }
  return true;
}

function parseParameters(): MetricParameter[] | null {
  try {
    const parsed = JSON.parse(parametersJson.value || "[]");
    if (!Array.isArray(parsed)) throw new Error("not-array");
    const names = new Set<string>();
    for (const item of parsed) {
      if (!item || typeof item !== "object" || !item.name?.trim() || !item.type?.trim()) {
        ElMessage.error(t("metric.parameterTypeRequired"));
        return null;
      }
      if (names.has(item.name)) {
        ElMessage.error(t("metric.parameterDuplicate", { name: item.name }));
        return null;
      }
      names.add(item.name);
    }
    return parsed;
  } catch {
    ElMessage.error(t("metric.parametersInvalid"));
    return null;
  }
}

function validateDefinition(): boolean {
  const hasSql = Boolean(form.value.sql_template?.trim());
  const hasRatio = Boolean(
    form.value.numerator_expression?.trim() && form.value.denominator_expression?.trim(),
  );
  const hasStructured = Boolean(
    (form.value.measure_expression?.trim() || hasRatio) && form.value.fact_table_name?.trim(),
  );
  if (!hasSql && !hasStructured) {
    ElMessage.warning(t("metric.definitionRequired"));
    return false;
  }
  if (!hasSql && hasStructured) {
    const invalid = (form.value.dimension_mappings || []).some(
      (item) => !item.name?.trim() || !item.table_name?.trim() || !item.column?.trim(),
    );
    if (invalid) {
      ElMessage.warning(t("metric.dimensionMappingRequired"));
      return false;
    }
  }
  const parameters = parseParameters();
  if (!parameters) return false;
  form.value.parameters = parameters;
  return true;
}

function addDimensionMapping() {
  form.value.dimension_mappings = [
    ...(form.value.dimension_mappings || []),
    { name: "", schema: "", table_name: "", column: "", description: "" },
  ];
}

function removeDimensionMapping(index: number) {
  form.value.dimension_mappings = (form.value.dimension_mappings || []).filter(
    (_, itemIndex) => itemIndex !== index,
  );
}

async function save() {
  if (!validateBasic() || !validateDefinition()) return;
  if (!(await firstPassForm.value?.validate().catch(() => false))) return;
  saving.value = true;
  try {
    const payload: MetricPayload = {
      ...form.value,
      code: form.value.code?.trim(),
      name: form.value.name.trim(),
      description: form.value.description || "",
      owner: form.value.owner || "",
      grain: form.value.grain || "",
      time_field: form.value.time_field || "",
      time_zone: form.value.time_zone || "",
      dimension_mappings: (form.value.dimension_mappings || []).filter((item) => item.name?.trim()),
      measure_expression: form.value.measure_expression || "",
      numerator_expression: form.value.numerator_expression || "",
      denominator_expression: form.value.denominator_expression || "",
      permission_dimension: form.value.permission_dimension || "",
      fact_schema: form.value.fact_schema || "",
      fact_table_name: form.value.fact_table_name || "",
      sql_template: form.value.sql_template,
    };
    if (firstPass.value.json.trim()) {
      payload.first_pass_dedup = JSON.parse(firstPass.value.json);
    } else if (metric.value?.first_pass_dedup) {
      payload.first_pass_dedup = {};
    }
    let savedId: string;
    if (metric.value) {
      const updatePayload = { ...payload };
      delete updatePayload.code;
      savedId = (await updateMetric(metric.value.id, updatePayload)).id;
    } else {
      savedId = (await createMetric(subjectId.value, payload)).id;
    }
    ElMessage.success(t(metric.value ? "metric.updateSuccess" : "metric.createSuccess"));
    markClean();
    // The workspace may still cache this subject's metrics, counts and publish check.
    void queryClient.invalidateQueries({ queryKey: subjectKeys.subject(subjectId.value) });
    await nextTick();
    // The workspace opens on the saved metric. A created metric replaces the blank /new entry
    // so Back does not reopen an empty form.
    const saved = { ...backTo.value, query: { ...route.query, metric: savedId } };
    await (metric.value ? router.push(saved) : router.replace(saved));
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
    @save="save"
    @retry="load"
  >
    <el-form
      ref="firstPassForm"
      :model="firstPass"
      :rules="firstPassRules"
      label-position="top"
      class="metric-form"
    >
      <PageSection :level="3" :title="t('metric.sectionBasic')">
        <div class="grid grid-cols-1 gap-x-4 md:grid-cols-2">
          <el-form-item :label="t('metric.code')" required>
            <el-input v-model="form.code" :disabled="isEdit" placeholder="quality_daily_fpy" />
          </el-form-item>
          <el-form-item :label="t('common.name')" required>
            <el-input v-model="form.name" :placeholder="t('metric.namePlaceholder')" />
          </el-form-item>
          <el-form-item :label="t('common.aliases')" class="col-span-full">
            <el-input-tag
              v-model="form.aliases"
              :placeholder="t('metric.aliasesPlaceholder')"
              class="w-full"
            />
          </el-form-item>
          <el-form-item :label="t('metric.owner')">
            <el-input v-model="form.owner" :placeholder="t('metric.ownerPlaceholder')" />
          </el-form-item>
          <el-form-item :label="t('metric.grain')">
            <el-input v-model="form.grain" />
          </el-form-item>
          <el-form-item :label="t('ontology.owningConcept')" class="col-span-full">
            <el-select
              v-model="form.concept_id"
              :loading="conceptsLoading"
              :value-on-clear="''"
              clearable
              filterable
              class="w-full"
            >
              <el-option
                v-for="item in concepts"
                :key="item.id"
                :label="`${item.name} (${item.code})`"
                :value="item.id"
              />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('common.description')" class="col-span-full">
            <el-input
              v-model="form.description"
              type="textarea"
              :rows="3"
              :placeholder="t('metric.descriptionPlaceholder')"
            />
          </el-form-item>
        </div>
      </PageSection>

      <PageSection :level="3" :title="t('metric.structuredTitle')">
        <template #actions>
          <el-button round size="small" @click="addDimensionMapping">
            {{ t("metric.addDimensionMapping") }}
          </el-button>
        </template>
        <div class="grid grid-cols-1 gap-x-4 md:grid-cols-3">
          <el-form-item :label="t('metric.timeField')">
            <el-input v-model="form.time_field" />
          </el-form-item>
          <el-form-item :label="t('metric.timeZone')">
            <el-input v-model="form.time_zone" />
          </el-form-item>
          <el-form-item :label="t('metric.allowedDimensions')">
            <el-input-tag
              v-model="form.allowed_dimensions"
              :placeholder="t('metric.dimensionsPlaceholder')"
              class="w-full"
            />
          </el-form-item>
          <el-form-item :label="t('metric.measureExpression')">
            <el-input v-model="form.measure_expression" />
          </el-form-item>
          <el-form-item :label="t('metric.numeratorExpression')">
            <el-input v-model="form.numerator_expression" />
          </el-form-item>
          <el-form-item :label="t('metric.denominatorExpression')">
            <el-input v-model="form.denominator_expression" />
          </el-form-item>
          <el-form-item :label="t('metric.permissionDimension')">
            <el-select
              v-model="form.permission_dimension"
              clearable
              :placeholder="t('metric.permissionDimensionPlaceholder')"
              class="w-full"
            >
              <el-option
                v-for="item in (form.dimension_mappings || []).filter((d) => d.name?.trim())"
                :key="item.name"
                :label="item.name"
                :value="item.name"
              />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('metric.factSchema')">
            <el-input v-model="form.fact_schema" />
          </el-form-item>
          <el-form-item :label="t('metric.factTable')">
            <el-input v-model="form.fact_table_name" />
          </el-form-item>
          <el-form-item prop="json" :label="t('metric.firstPassDedup')" class="col-span-full">
            <el-input
              v-model="firstPass.json"
              type="textarea"
              :rows="2"
              class="mono-input"
              placeholder='{"partition_columns":["barcode","station"],"order_columns":["occurred_at","id"]}'
            />
            <p class="field-help">{{ t("metric.firstPassHelp") }}</p>
          </el-form-item>
        </div>
        <EditableRowsTable
          v-if="form.dimension_mappings?.length"
          :rows="form.dimension_mappings"
          :columns="mappingColumns"
          @remove="removeDimensionMapping"
        >
          <template #name="{ row }">
            <el-input v-model="row.name" :aria-label="t('metric.dimensionName')" />
          </template>
          <template #schema="{ row }">
            <el-input v-model="row.schema" :aria-label="t('metric.dimensionSchema')" />
          </template>
          <template #table="{ row }">
            <el-input v-model="row.table_name" :aria-label="t('metric.dimensionTable')" />
          </template>
          <template #column="{ row }">
            <el-input v-model="row.column" :aria-label="t('metric.dimensionColumn')" />
          </template>
        </EditableRowsTable>
      </PageSection>

      <PageSection :level="3" :title="t('metric.sectionExecution')">
        <SqlTemplateEditor v-model="form.sql_template" :label="t('metric.sqlTemplate')" />
        <el-form-item :label="t('metric.parametersJson')" class="mt-4">
          <el-input
            v-model="parametersJson"
            type="textarea"
            :rows="7"
            spellcheck="false"
            class="mono-input"
          />
        </el-form-item>
        <div class="grid grid-cols-1 gap-x-4 md:grid-cols-2">
          <el-form-item :label="t('metric.timeout')">
            <el-input-number v-model="form.timeout" :min="1" :max="300" class="w-full" />
          </el-form-item>
          <el-form-item :label="t('metric.maxRows')">
            <el-input-number v-model="form.max_rows" :min="1" :max="10000" class="w-full" />
          </el-form-item>
        </div>
      </PageSection>
    </el-form>

    <template #aside>
      <PageSection :level="3" :title="t('metric.reviewTitle')">
        <InfoList :items="reviewFacts" />
      </PageSection>
    </template>
  </EditorPageShell>
</template>

<style scoped>
.field-help {
  margin: 4px 0 0;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.mono-input :deep(textarea) {
  font-family: var(--font-mono);
}
</style>
