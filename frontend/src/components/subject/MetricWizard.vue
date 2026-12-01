<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { ElMessage } from "element-plus";
import type { FormInstance, FormRules } from "element-plus";
import type { MetricParameter, MetricPayload, MetricVO } from "~/api/metric";
import { createMetric, updateMetric } from "~/api/metric";
import { notifyError } from "~/api/http";
import { allPages, listConcepts, type Concept } from "~/api/ontology";

const props = defineProps<{
  visible: boolean;
  subjectId: string;
  metric?: MetricVO | null;
}>();
const emit = defineEmits<{
  (e: "update:visible", value: boolean): void;
  (e: "saved"): void;
}>();

const { t } = useI18n();
const activeStep = ref(0);
const saving = ref(false);
const concepts = ref<Concept[]>([]);
const conceptsLoading = ref(false);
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
const form = ref<MetricPayload & { sql_template: string }>(emptyForm());

function emptyForm(): MetricPayload & { sql_template: string } {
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

const isEdit = computed(() => Boolean(props.metric?.id));
const dialogVisible = computed({
  get: () => props.visible,
  set: (value: boolean) => emit("update:visible", value),
});

watch(
  () => [props.visible, props.subjectId] as const,
  async ([visible, subjectId], _previous, onCleanup) => {
    if (!visible) return;
    const controller = new AbortController();
    onCleanup(() => controller.abort());
    concepts.value = [];
    conceptsLoading.value = true;
    try {
      const result = await allPages((page) =>
        listConcepts(subjectId, page, 100, controller.signal),
      );
      if (!controller.signal.aborted) concepts.value = result;
    } catch (error) {
      if (!controller.signal.aborted) notifyError(error, t("common.loadFailed"));
    } finally {
      if (!controller.signal.aborted) conceptsLoading.value = false;
    }
  },
);

watch(
  () => props.visible,
  (visible) => {
    if (!visible) return;
    activeStep.value = 0;
    firstPass.value.json = props.metric?.first_pass_dedup
      ? JSON.stringify(props.metric.first_pass_dedup, null, 2)
      : "";
    firstPassForm.value?.clearValidate();
    if (props.metric) {
      const metric = props.metric;
      form.value = {
        code: metric.code,
        concept_id: metric.concept_id || undefined,
        name: metric.name,
        description: metric.description || "",
        aliases: [...(metric.aliases || [])],
        owner: metric.owner || "",
        grain: metric.grain || "",
        time_field: metric.time_field || "",
        time_zone: metric.time_zone || "",
        allowed_dimensions: [...(metric.allowed_dimensions || [])],
        dimension_mappings: (metric.dimension_mappings || []).map((item) => ({ ...item })),
        measure_expression: metric.measure_expression || "",
        numerator_expression: metric.numerator_expression || "",
        denominator_expression: metric.denominator_expression || "",
        permission_dimension: metric.permission_dimension || "",
        fact_schema: metric.fact_schema || "",
        fact_table_name: metric.fact_table_name || "",
        sql_template: metric.sql_template || "",
        parameters: metric.parameters || [],
        timeout: metric.timeout || 30,
        max_rows: metric.max_rows || 1000,
      };
      parametersJson.value = JSON.stringify(metric.parameters || [], null, 2);
    } else {
      form.value = emptyForm();
      parametersJson.value = "[]";
    }
  },
);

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

async function next() {
  if (activeStep.value === 0 && !validateBasic()) return;
  if (activeStep.value === 1) {
    if (!validateDefinition() || !(await firstPassForm.value?.validate().catch(() => false))) {
      return;
    }
  }
  activeStep.value += 1;
}

function addDimensionMapping() {
  form.value.dimension_mappings = [
    ...(form.value.dimension_mappings || []),
    {
      name: "",
      schema: "",
      table_name: "",
      column: "",
      description: "",
    },
  ];
}

function removeDimensionMapping(index: number) {
  form.value.dimension_mappings = (form.value.dimension_mappings || []).filter(
    (_, itemIndex) => itemIndex !== index,
  );
}

async function save() {
  if (!validateBasic() || !validateDefinition()) return;
  if (!(await firstPassForm.value?.validate().catch(() => false))) {
    activeStep.value = 1;
    return;
  }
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
    } else if (props.metric?.first_pass_dedup) {
      payload.first_pass_dedup = {};
    }
    if (isEdit.value && props.metric?.id) {
      const updatePayload = { ...payload };
      delete updatePayload.code;
      await updateMetric(props.metric.id, updatePayload);
    } else {
      await createMetric(props.subjectId, payload);
    }
    ElMessage.success(t(isEdit.value ? "metric.updateSuccess" : "metric.createSuccess"));
    dialogVisible.value = false;
    emit("saved");
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <el-dialog
    v-model="dialogVisible"
    :title="isEdit ? t('metric.editTitle') : t('metric.createTitle')"
    width="920px"
    destroy-on-close
    class="metric-wizard-dialog"
  >
    <el-steps :active="activeStep" align-center finish-status="success" class="mb-6">
      <el-step :title="t('metric.stepBasic')" />
      <el-step :title="t('metric.stepDefinition')" />
      <el-step :title="t('metric.stepReview')" />
    </el-steps>

    <div v-show="activeStep === 0" class="grid gap-4 md:grid-cols-2">
      <el-form label-position="top" class="contents">
        <el-form-item :label="t('metric.code')" required>
          <el-input v-model="form.code" :disabled="isEdit" placeholder="quality_daily_fpy" />
        </el-form-item>
        <el-form-item :label="t('common.name')" required>
          <el-input v-model="form.name" :placeholder="t('metric.namePlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('common.aliases')" class="md:col-span-2">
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
        <el-form-item :label="t('ontology.owningConcept')" class="md:col-span-2">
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
        <el-form-item :label="t('common.description')" class="md:col-span-2">
          <el-input
            v-model="form.description"
            type="textarea"
            :rows="3"
            :placeholder="t('metric.descriptionPlaceholder')"
          />
        </el-form-item>
      </el-form>
    </div>

    <div v-show="activeStep === 1" class="flex flex-col gap-4">
      <div class="grid gap-4 md:grid-cols-3">
        <el-form label-position="top" class="contents">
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
        </el-form>
      </div>
      <div
        class="rounded-panel border border-[var(--ep-border-color-lighter)] bg-[var(--ep-fill-color-light)] p-4"
      >
        <div class="mb-3 flex items-start justify-between gap-3">
          <div>
            <div class="text-sm font-semibold text-[var(--ep-text-color-primary)]">
              {{ t("metric.structuredTitle") }}
            </div>
          </div>
          <el-button size="small" type="primary" plain @click="addDimensionMapping">{{
            t("metric.addDimensionMapping")
          }}</el-button>
        </div>
        <div class="grid gap-3 md:grid-cols-3">
          <el-form
            ref="firstPassForm"
            :model="firstPass"
            :rules="firstPassRules"
            label-position="top"
            class="contents"
          >
            <el-form-item :label="t('metric.measureExpression')">
              <el-input v-model="form.measure_expression" />
            </el-form-item>
            <el-form-item :label="t('metric.numeratorExpression')">
              <el-input v-model="form.numerator_expression" />
            </el-form-item>
            <el-form-item :label="t('metric.denominatorExpression')">
              <el-input v-model="form.denominator_expression" />
            </el-form-item>
            <el-form-item prop="json" :label="t('metric.firstPassDedup')" class="md:col-span-3">
              <el-input
                v-model="firstPass.json"
                type="textarea"
                :rows="2"
                placeholder='{"partition_columns":["barcode","station"],"order_columns":["occurred_at","id"]}'
              />
              <span class="text-xs text-[var(--ep-text-color-secondary)]">
                {{ t("metric.firstPassHelp") }}
              </span>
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
          </el-form>
        </div>
        <div v-if="form.dimension_mappings?.length" class="mt-2 flex flex-col gap-2">
          <div
            v-for="(dimension, index) in form.dimension_mappings"
            :key="index"
            class="grid items-end gap-2 rounded-lg bg-[var(--ep-bg-color)] p-3 md:grid-cols-[1fr_1fr_1fr_1fr_auto]"
          >
            <el-input
              v-model="dimension.name"
              :placeholder="t('metric.dimensionName')"
              size="small"
            />
            <el-input
              v-model="dimension.schema"
              :placeholder="t('metric.dimensionSchema')"
              size="small"
            />
            <el-input
              v-model="dimension.table_name"
              :placeholder="t('metric.dimensionTable')"
              size="small"
            />
            <el-input
              v-model="dimension.column"
              :placeholder="t('metric.dimensionColumn')"
              size="small"
            />
            <el-button size="small" type="danger" link @click="removeDimensionMapping(index)">{{
              t("common.delete")
            }}</el-button>
          </div>
        </div>
      </div>
      <SqlTemplateEditor v-model="form.sql_template" :label="t('metric.sqlTemplate')" />
      <el-form label-position="top">
        <el-form-item :label="t('metric.parametersJson')">
          <el-input v-model="parametersJson" type="textarea" :rows="7" spellcheck="false" />
        </el-form-item>
      </el-form>
      <div class="grid gap-4 md:grid-cols-2">
        <el-form label-position="top" class="contents">
          <el-form-item :label="t('metric.timeout')">
            <el-input-number v-model="form.timeout" :min="1" :max="300" class="w-full" />
          </el-form-item>
          <el-form-item :label="t('metric.maxRows')">
            <el-input-number v-model="form.max_rows" :min="1" :max="10000" class="w-full" />
          </el-form-item>
        </el-form>
      </div>
    </div>

    <div
      v-show="activeStep === 2"
      class="rounded-panel border border-[var(--ep-border-color-lighter)] bg-[var(--ep-fill-color-light)] p-4"
    >
      <div class="mb-4 text-sm font-semibold text-[var(--ep-text-color-primary)]">
        {{ t("metric.reviewTitle") }}
      </div>
      <el-descriptions :column="2" border size="small">
        <el-descriptions-item :label="t('metric.code')">{{ form.code }}</el-descriptions-item>
        <el-descriptions-item :label="t('common.name')">{{ form.name }}</el-descriptions-item>
        <el-descriptions-item :label="t('metric.owner')">{{
          form.owner || "-"
        }}</el-descriptions-item>
        <el-descriptions-item :label="t('metric.grain')">{{
          form.grain || "-"
        }}</el-descriptions-item>
        <el-descriptions-item :label="t('metric.allowedDimensions')" :span="2">{{
          form.allowed_dimensions?.join(", ") || "-"
        }}</el-descriptions-item>
        <el-descriptions-item :label="t('metric.parameters')" :span="2">{{
          form.parameters?.length || 0
        }}</el-descriptions-item>
      </el-descriptions>
      <pre
        class="mt-4 max-h-52 overflow-auto rounded-lg bg-[var(--ep-bg-color)] p-3 text-xs leading-6"
        >{{ form.sql_template }}</pre>
    </div>

    <template #footer>
      <div class="flex items-center justify-between">
        <el-button :disabled="activeStep === 0" @click="activeStep -= 1">{{
          t("metric.previous")
        }}</el-button>
        <div class="flex gap-2">
          <el-button @click="dialogVisible = false">{{ t("common.cancel") }}</el-button>
          <el-button v-if="activeStep < 2" type="primary" @click="next">{{
            t("metric.next")
          }}</el-button>
          <el-button v-else type="primary" :loading="saving" @click="save">{{
            t("metric.saveMetric")
          }}</el-button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>
