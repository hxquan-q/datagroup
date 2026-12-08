<script setup lang="ts">
import { computed, onScopeDispose, ref } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { Ellipsis } from "@lucide/vue";
import { toast } from "vue-sonner";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import {
  DropdownMenu,
  DropdownMenuTrigger,
  DropdownMenuContent,
  DropdownMenuItem,
} from "~/components/ui/dropdown-menu";
import { confirm } from "~/composables/confirm";
import { metricDimensionRows } from "./metricCatalogState";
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
const joinFailed = ref(false);
let joinRequest = 0;
onScopeDispose(() => {
  joinRequest += 1;
});
const dimensions = computed(() => metricDimensionRows(props.metric));

async function openJoinPlan() {
  const request = ++joinRequest;
  joinPlan.value = null;
  joinFailed.value = false;
  joinVisible.value = true;
  joinLoading.value = true;
  try {
    const plan = await getMetricJoinPlan(props.metric.id);
    if (request === joinRequest) joinPlan.value = plan;
  } catch (error) {
    if (request === joinRequest) {
      joinFailed.value = true;
      notifyError(error, t("common.loadFailed"));
    }
  } finally {
    if (request === joinRequest) joinLoading.value = false;
  }
}

async function removeMetric() {
  const { id, name } = props.metric;
  if (
    !(await confirm({
      title: t("common.delete"),
      description: t("metric.deleteConfirm", { name }),
      confirmText: t("common.delete"),
      cancelText: t("common.cancel"),
      tone: "danger",
    }))
  )
    return;
  try {
    await deleteMetric(id);
    toast.success(t("metric.deleteSuccess"));
    emit("deleted", id);
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}
</script>

<template>
  <WorkSurface aria-labelledby="metric-definition-title">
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
        <Button type="button" variant="outline" @click="openJoinPlan">{{
          t("metric.joinPlan")
        }}</Button>
        <DropdownMenu>
          <DropdownMenuTrigger as-child>
            <Button
              type="button"
              variant="ghost"
              size="icon"
              :aria-label="t('subjectWorkspace.metrics.moreActions')"
            >
              <Ellipsis :size="16" :stroke-width="1.75" aria-hidden="true" />
            </Button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end">
            <DropdownMenuItem class="text-destructive" @select="removeMetric">{{
              t("common.delete")
            }}</DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
        <Button type="button" @click="router.push({ path: metricPath, query: route.query })">{{
          t("common.edit")
        }}</Button>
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
        <dl v-if="dimensions.length" class="dimension-list">
          <div v-for="item in dimensions" :key="item.name" class="dimension-row">
            <dt>{{ item.name }}</dt>
            <dd>
              <code v-if="item.field">{{ item.field }}</code>
              <span v-else>{{ t("subjectWorkspace.metrics.unmappedDimension") }}</span>
              <p v-if="item.description">{{ item.description }}</p>
            </dd>
          </div>
        </dl>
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

    <Dialog v-model:open="joinVisible">
      <DialogContent class="max-h-[85vh] w-[calc(100%-2rem)] max-w-2xl overflow-y-auto">
        <DialogHeader>
          <DialogTitle class="wrap-anywhere pr-4">{{
            t("metric.joinPlanFor", { name: metric.name })
          }}</DialogTitle>
          <DialogDescription>{{ t("subjectWorkspace.metrics.joinDescription") }}</DialogDescription>
        </DialogHeader>
        <div v-loading="joinLoading" class="min-h-16">
          <MetricJoinDiagnostics v-if="joinPlan" :plan="joinPlan" />
          <div v-else-if="joinFailed" class="grid justify-items-start gap-2" role="status">
            <p>{{ t("common.loadFailed") }}</p>
            <Button type="button" size="sm" variant="outline" @click="openJoinPlan">{{
              t("subjectWorkspace.metrics.retry")
            }}</Button>
          </div>
        </div>
      </DialogContent>
    </Dialog>
  </WorkSurface>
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
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.definition-title h2 {
  min-width: 0;
  margin: 0;
  overflow-wrap: anywhere;
  color: var(--ink-primary);
  font-size: var(--font-size-section);
  font-weight: 600;
  line-height: 1.3;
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
  overflow-wrap: anywhere;
  font-family: var(--font-mono);
}

.definition-actions {
  display: flex;
  min-height: 32px;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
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
  overflow-wrap: anywhere;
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
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 220px), 1fr));
  gap: 16px 24px;
}

.chip-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.dimension-list {
  border-block-start: 1px solid var(--stroke-default);
}
.dimension-row {
  display: grid;
  gap: 2px;
  padding-block: 8px;
  border-block-end: 1px solid var(--stroke-default);
  overflow-wrap: anywhere;
}
.dimension-row dt {
  font-size: var(--font-size-body);
  font-weight: 600;
}
.dimension-row dd {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.dimension-row code {
  font-family: var(--font-mono);
}
</style>
