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
import { notifyError } from "~/api/http";
import { deleteMetric, getMetricJoinPlan, type MetricJoinPlan, type MetricVO } from "~/api/metric";
import { formatDateTime } from "~/composables/datetime";
import MetricJoinDiagnostics from "./MetricJoinDiagnostics.vue";
import { metricDefinitionKind } from "./metricCatalogState";

const props = defineProps<{ subjectId: string; metric: MetricVO; actions: boolean }>();
const emit = defineEmits<{ deleted: [metricId: string] }>();

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const kind = computed(() => metricDefinitionKind(props.metric));
const meta = computed(() => {
  const { owner, revision, updated_at } = props.metric;
  return [
    owner ? `${t("metric.owner")} ${owner}` : "",
    revision ? `${t("metric.revision")} ${revision}` : "",
    updated_at ? `${t("common.updatedAt")} ${formatDateTime(updated_at)}` : "",
  ].filter(Boolean);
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
  <div class="definition-head">
    <div class="definition-summary">
      <div class="definition-title">
        <h2 id="metric-definition-title" :title="metric.name">{{ metric.name }}</h2>
        <StatusBadge variant="tag">{{ t(`subjectWorkspace.metrics.kinds.${kind}`) }}</StatusBadge>
      </div>
      <p class="definition-meta">
        <span class="inline-flex min-w-0 items-center gap-1">
          <code>{{ metric.code }}</code>
          <CopyButton
            :text="metric.code"
            :label="t('common.copyNamed', { name: t('metric.code') })"
          />
        </span>
        <span v-for="item in meta" :key="item">{{ item }}</span>
      </p>
    </div>
    <div class="definition-actions">
      <Button type="button" variant="outline" @click="openJoinPlan">{{
        t("metric.joinPlan")
      }}</Button>
      <template v-if="actions">
        <DropdownMenu>
          <DropdownMenuTrigger as-child>
            <Button
              type="button"
              variant="ghost"
              size="icon"
              :title="t('subjectWorkspace.metrics.moreActions')"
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
      </template>
    </div>
  </div>

  <Dialog v-model:open="joinVisible">
    <DialogContent class="max-h-[85vh] w-[calc(100%-2rem)] max-w-2xl overflow-y-auto">
      <DialogHeader>
        <DialogTitle class="wrap-anywhere pr-4">{{
          t("metric.joinPlanFor", { name: metric.name })
        }}</DialogTitle>
        <DialogDescription>{{ t("subjectWorkspace.metrics.joinDescription") }}</DialogDescription>
      </DialogHeader>
      <div v-loading="joinLoading" class="min-h-16 min-w-0" :aria-busy="joinLoading">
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
</template>

<style scoped>
.definition-head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.definition-summary {
  min-width: 0;
  flex: 1 1 14rem;
}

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
  color: var(--ink-heading);
  font-size: var(--font-size-section);
  font-weight: 600;
  letter-spacing: -0.01em;
  line-height: 1.3;
}

.definition-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 12px;
  margin: 0;
  overflow-wrap: anywhere;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.definition-meta code {
  padding: 1px 6px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-family: var(--font-mono);
}

.definition-actions {
  display: flex;
  min-height: 32px;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
}
</style>
