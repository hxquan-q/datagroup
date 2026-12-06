<script setup lang="ts">
import { computed, ref } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { ElMessage, ElMessageBox } from "element-plus";
import { notifyError } from "~/api/http";
import { deleteMetric, getMetricJoinPlan, type MetricJoinPlan, type MetricVO } from "~/api/metric";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import { formatDateTime } from "~/composables/datetime";
import MetricJoinDiagnostics from "./MetricJoinDiagnostics.vue";

const props = defineProps<{ subjectId: string; metric: MetricVO }>();
const emit = defineEmits<{ deleted: [metricId: string] }>();

const { t } = useI18n();
const route = useRoute();
const router = useRouter();

const kind = computed(() => {
  const { numerator_expression, denominator_expression, measure_expression } = props.metric;
  if (numerator_expression && denominator_expression) return "ratio";
  return measure_expression ? "measure" : "sql";
});

const expressions = computed<{ key: string; label?: string; code: string }[]>(() => {
  const { numerator_expression, denominator_expression, measure_expression, sql_template } =
    props.metric;
  if (kind.value === "ratio") {
    return [
      {
        key: "numerator",
        label: t("subjectWorkspace.metrics.numerator"),
        code: numerator_expression ?? "",
      },
      {
        key: "denominator",
        label: t("subjectWorkspace.metrics.denominator"),
        code: denominator_expression ?? "",
      },
    ];
  }
  const code = kind.value === "measure" ? measure_expression : sql_template;
  return code ? [{ key: kind.value, code }] : [];
});

const meta = computed(() => {
  const { owner, revision, updated_at } = props.metric;
  return [
    owner ? `${t("metric.owner")} ${owner}` : "",
    revision ? `${t("metric.revision")} v${revision}` : "",
    updated_at ? `${t("common.updatedAt")} ${formatDateTime(updated_at)}` : "",
  ].filter(Boolean);
});

const mapping = computed<InfoListItem[]>(() => {
  const { fact_schema, fact_table_name, time_field, time_zone, grain } = props.metric;
  const factTable = [fact_schema, fact_table_name].filter(Boolean).join(".");
  const timeField = time_field ? [time_field, time_zone].filter(Boolean).join(" · ") : "";
  // Empty values show the shared placeholder in body type, matching the other rows.
  return [
    {
      key: "factTable",
      label: t("metric.factTable"),
      value: factTable || null,
      mono: Boolean(factTable),
    },
    {
      key: "timeField",
      label: t("metric.timeField"),
      value: timeField || null,
      mono: Boolean(timeField),
    },
    { key: "grain", label: t("metric.grain"), value: grain },
  ];
});

const metricPath = computed(
  () =>
    `/subjects/${encodeURIComponent(props.subjectId)}/metrics/${encodeURIComponent(props.metric.id)}`,
);

const joinVisible = ref(false);
const joinLoading = ref(false);
const joinPlan = ref<MetricJoinPlan | null>(null);
let joinRequest = 0;

async function openJoinPlan() {
  const request = ++joinRequest;
  joinPlan.value = null;
  joinVisible.value = true;
  joinLoading.value = true;
  try {
    const plan = await getMetricJoinPlan(props.metric.id);
    if (request === joinRequest) joinPlan.value = plan;
  } catch (error) {
    if (request === joinRequest) {
      joinVisible.value = false;
      notifyError(error, t("common.loadFailed"));
    }
  } finally {
    if (request === joinRequest) joinLoading.value = false;
  }
}

async function removeMetric() {
  try {
    await ElMessageBox.confirm(
      t("metric.deleteConfirm", { name: props.metric.name }),
      t("common.warning"),
      {
        type: "warning",
        confirmButtonText: t("common.confirm"),
        cancelButtonText: t("common.cancel"),
      },
    );
    await deleteMetric(props.metric.id);
    ElMessage.success(t("metric.deleteSuccess"));
    emit("deleted", props.metric.id);
  } catch (error) {
    if (error !== "cancel") notifyError(error, t("common.operationFailed"));
  }
}
</script>

<template>
  <section class="work-surface" aria-labelledby="metric-definition-title">
    <div class="definition-head">
      <div class="min-w-0">
        <div class="definition-title">
          <h2 id="metric-definition-title" :title="metric.name">{{ metric.name }}</h2>
          <StatusBadge>{{ t(`subjectWorkspace.metrics.kinds.${kind}`) }}</StatusBadge>
        </div>
        <p class="definition-meta">
          <code>{{ metric.code }}</code>
          <span v-for="item in meta" :key="item">{{ item }}</span>
        </p>
      </div>
      <div class="definition-actions">
        <el-button text @click="openJoinPlan">{{ t("metric.joinPlan") }}</el-button>
        <el-button text type="danger" @click="removeMetric">{{ t("common.delete") }}</el-button>
        <el-button round @click="router.push({ path: metricPath, query: route.query })">
          {{ t("common.edit") }}
        </el-button>
      </div>
    </div>

    <div class="definition-section">
      <h3>{{ t("subjectWorkspace.metrics.definition") }}</h3>
      <p v-if="metric.description" class="definition-text">{{ metric.description }}</p>
      <p v-else class="definition-text is-muted">
        {{ t("subjectWorkspace.metrics.noDescription") }}
      </p>
    </div>

    <div class="definition-section">
      <h3>{{ t("subjectWorkspace.metrics.mapping") }}</h3>
      <InfoList :items="mapping" />
    </div>

    <div class="definition-section">
      <h3>{{ t("subjectWorkspace.metrics.expression") }}</h3>
      <div v-if="expressions.length" class="expression-block">
        <div v-for="item in expressions" :key="item.key" class="expression-line">
          <span v-if="item.label" class="expression-label">{{ item.label }}</span>
          <pre>{{ item.code }}</pre>
        </div>
      </div>
      <p v-else class="definition-text is-muted">—</p>
    </div>

    <div class="definition-columns">
      <div class="definition-section">
        <h3>{{ t("metric.allowedDimensions") }}</h3>
        <div v-if="metric.allowed_dimensions?.length" class="chip-row">
          <el-tag
            v-for="dimension in metric.allowed_dimensions"
            :key="dimension"
            size="small"
            type="primary"
            class="semantic-entity-tag"
          >
            {{ dimension }}
          </el-tag>
        </div>
        <p v-else class="definition-text is-muted">—</p>
      </div>
      <div class="definition-section">
        <h3>{{ t("common.aliases") }}</h3>
        <div v-if="metric.aliases?.length" class="chip-row">
          <el-tag
            v-for="alias in metric.aliases"
            :key="alias"
            size="small"
            type="info"
            class="semantic-alias-tag"
          >
            {{ alias }}
          </el-tag>
        </div>
        <p v-else class="definition-text is-muted">—</p>
      </div>
    </div>

    <p class="surface-note">{{ t("subjectWorkspace.metrics.draftNote") }}</p>

    <el-dialog
      v-model="joinVisible"
      :title="t('metric.joinPlanFor', { name: metric.name })"
      width="min(640px, calc(100vw - 32px))"
      append-to-body
    >
      <div v-loading="joinLoading" class="min-h-16">
        <MetricJoinDiagnostics v-if="joinPlan" :plan="joinPlan" />
      </div>
    </el-dialog>
  </section>
</template>

<style scoped>
.definition-head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

/* The title line and the actions share one 32px line, like the other section headers. */
.definition-title {
  display: flex;
  min-width: 0;
  min-height: 32px;
  align-items: center;
  gap: 8px;
}

.definition-title h2 {
  min-width: 0;
  margin: 0;
  overflow: hidden;
  color: var(--ink-primary);
  font-size: var(--font-size-section);
  font-weight: 600;
  line-height: 1.3;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.definition-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.definition-meta code {
  font-family: var(--font-mono);
}

.definition-actions {
  display: flex;
  min-height: 32px;
  flex: none;
  align-items: center;
  gap: 4px;
}

.definition-actions .ep-button + .ep-button {
  margin-left: 0;
}

.definition-section {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 8px;
}

.definition-section h3 {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
}

.definition-text {
  margin: 0;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  line-height: 1.6;
  white-space: pre-wrap;
}

.definition-text.is-muted {
  color: var(--ink-muted);
}

.expression-block {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px 16px;
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.expression-line {
  display: flex;
  min-width: 0;
  align-items: baseline;
  gap: 12px;
}

.expression-label {
  flex: none;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.expression-line pre {
  min-width: 0;
  margin: 0;
  color: var(--ink-primary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.definition-columns {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: 16px 24px;
}

.chip-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
</style>
