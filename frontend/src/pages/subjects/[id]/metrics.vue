<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/vue-query";
import { ApiError } from "~/api/http";
import { listMetrics } from "~/api/metric";
import { subjectKeys } from "~/api/query-keys";
import { ChevronLeft } from "@lucide/vue";
import { TabsRoot, TabsList, TabsTrigger, TabsContent } from "reka-ui";
import MasterDetailWorkspace from "~/components/common/MasterDetailWorkspace.vue";
import DbtImportDialog from "~/components/subject/DbtImportDialog.vue";
import MetricCatalog from "~/components/subject/MetricCatalog.vue";
import MetricCatalogHeader from "~/components/subject/MetricCatalogHeader.vue";
import MetricCatalogFooter from "~/components/subject/MetricCatalogFooter.vue";
import MetricDefinition from "~/components/subject/MetricDefinition.vue";
import MetricDefinitionHeader from "~/components/subject/MetricDefinitionHeader.vue";
import MetricEvidence from "~/components/subject/MetricEvidence.vue";
import { readMetricListQuery } from "~/components/subject/metricCatalogState";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { useSubjectMetric } from "~/composables/useSubjectWorkbench";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string }>();
const emit = defineEmits<{ refresh: [] }>();
const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const queryClient = useQueryClient();

const filters = computed(() => readMetricListQuery(route.query));
const keyword = ref(filters.value.q);
watch(
  () => filters.value.q,
  (q) => {
    keyword.value = q;
  },
);
const explicitId = computed(() =>
  typeof route.query.metric === "string" ? route.query.metric || undefined : undefined,
);
const view = computed(() => (route.query.metric_view === "evidence" ? "evidence" : "definition"));
const panels = computed(() => [
  { key: "definition", label: t("subjectWorkspace.metrics.definitionView") },
  { key: "evidence", label: t("subjectWorkspace.metrics.evidenceView") },
]);

function search(q: string) {
  const value = q.trim();
  keyword.value = value;
  if (value === filters.value.q && filters.value.page === 1) return;
  return router.replace({
    query: {
      ...route.query,
      metric_q: value || undefined,
      metric_page: undefined,
      metric: undefined,
      metric_view: undefined,
    },
    state: { subjectMetricList: null },
  });
}
function selectPage(page: number) {
  if (page === filters.value.page) return;
  return router.replace({
    query: {
      ...route.query,
      metric_page: page === 1 ? undefined : String(page),
      metric: undefined,
      metric_view: undefined,
    },
    state: { subjectMetricList: null },
  });
}

const list = useQuery({
  queryKey: computed(() => subjectKeys.metrics(props.subjectId, filters.value)),
  queryFn: ({ signal }) =>
    listMetrics(
      props.subjectId,
      filters.value.page,
      filters.value.size,
      filters.value.q || undefined,
      signal,
    ),
  placeholderData: keepPreviousData,
});
const listPending = computed(() => list.isPending.value || list.isPlaceholderData.value);
const data = computed(() => (listPending.value ? undefined : list.data.value));
const items = computed(() => data.value?.data ?? []);
const total = computed(() => data.value?.total ?? 0);

const workspace = ref<InstanceType<typeof MasterDetailWorkspace>>();
const selectedId = computed(
  () =>
    explicitId.value ??
    (workspace.value && !workspace.value.compact ? items.value[0]?.id : undefined),
);
const listKey = computed(() =>
  JSON.stringify([props.subjectId, filters.value.q, filters.value.page]),
);
const detailKey = computed(() => JSON.stringify([selectedId.value, view.value]));

function listQuery() {
  return { ...route.query, metric: undefined, metric_view: undefined };
}

function select(id: string) {
  if (explicitId.value === id) return;
  const query = { ...route.query, metric: id };
  if (workspace.value?.compact && !explicitId.value) {
    const from = router.resolve({ path: route.path, query: listQuery() }).fullPath;
    return router.push({ query, state: { subjectMetricList: from } });
  }
  return router.replace({ query });
}

function returnToList() {
  const query = listQuery();
  const from = router.resolve({ path: route.path, query }).fullPath;
  // New compact selections have a real list history entry. A copied deep link doesn't.
  if (window.history.state?.subjectMetricList === from) {
    router.back();
    return;
  }
  return router.replace({ query, state: { subjectMetricList: null } });
}

watch(explicitId, (currentId, previousId) => {
  if (!workspace.value?.compact) return;
  if (currentId) void workspace.value.focusDetail();
  else if (previousId) void workspace.value.focusList();
});

const metric = useSubjectMetric(() => props.subjectId, selectedId);
// A previous selection (including a same-subject cached placeholder) cannot expose actions.
const current = computed(() => {
  const value = metric.data.value;
  return selectedId.value &&
    value?.id === selectedId.value &&
    value.subject_id === props.subjectId &&
    !metric.isError.value &&
    !metric.isPlaceholderData.value
    ? value
    : null;
});
const notFound = computed(() =>
  Boolean(
    selectedId.value &&
    ((metric.error.value instanceof ApiError && metric.error.value.status === 404) ||
      (metric.data.value &&
        !metric.isPlaceholderData.value &&
        !current.value &&
        !metric.isError.value)),
  ),
);
function changeView(value: string | number) {
  void router.replace({
    query: { ...route.query, metric_view: value === "evidence" ? value : undefined },
  });
}
const metricsPath = computed(() => `/subjects/${encodeURIComponent(props.subjectId)}/metrics`);
const createMetric = () => router.push({ path: `${metricsPath.value}/new`, query: route.query });
const dbtImportVisible = ref(false);

async function onDeleted(metricId: string) {
  await queryClient.invalidateQueries({ queryKey: subjectKeys.metricLists(props.subjectId) });
  queryClient.removeQueries({ queryKey: subjectKeys.metric(props.subjectId, metricId) });
  if (explicitId.value === metricId)
    await router.replace({ query: listQuery(), state: { subjectMetricList: null } });
  emit("refresh");
}
</script>

<template>
  <TabsRoot as-child :model-value="view" @update:model-value="changeView">
    <MasterDetailWorkspace
      ref="workspace"
      class="metric-workspace"
      :list-label="t('subjectWorkspace.metrics.listLabel')"
      :detail-label="t('subjectWorkspace.metrics.detailLabel')"
      :detail-open="Boolean(explicitId)"
      :list-scroll-key="listKey"
      :detail-scroll-key="detailKey"
    >
      <template #list-header>
        <MetricCatalogHeader
          v-model:keyword="keyword"
          :pending="listPending"
          :failed="list.isError.value"
          :q="filters.q"
          :total="total"
          @search="search"
        />
      </template>

      <template #list-body>
        <MetricCatalog
          :items="items"
          :selected="selectedId"
          :pending="listPending"
          :failed="list.isError.value"
          :q="filters.q"
          @clear="search('')"
          @select="select"
          @retry="list.refetch()"
        />
      </template>

      <template #list-footer>
        <MetricCatalogFooter
          :pending="listPending"
          :failed="list.isError.value"
          :page="filters.page"
          :size="filters.size"
          :total="total"
          @page="selectPage"
          @create="createMetric"
          @import-dbt="dbtImportVisible = true"
        />
      </template>

      <template #detail-header="{ compact }">
        <div class="metric-detail-header">
          <Button
            v-if="compact"
            type="button"
            size="sm"
            variant="ghost"
            class="w-fit"
            data-pane-focus
            @click="returnToList"
          >
            <ChevronLeft :size="16" aria-hidden="true" />
            {{ t("subjectWorkspace.metrics.backToList") }}
          </Button>
          <template v-if="current">
            <MetricDefinitionHeader
              :key="current.id"
              :subject-id="subjectId"
              :metric="current"
              :actions="view === 'definition'"
              @deleted="onDeleted"
            />
          </template>
          <h2 v-else class="metric-detail-title">
            {{ t("subjectWorkspace.metrics.detailLabel") }}
          </h2>
        </div>
      </template>

      <template #detail-body>
        <template v-if="current">
          <TabsContent value="definition" class="metric-tab-panel">
            <MetricDefinition :key="current.id" :metric="current" />
          </TabsContent>
          <TabsContent value="evidence" class="metric-detail-state metric-tab-panel">
            <MetricEvidence :key="current.id" :subject-id="subjectId" :metric="current" />
          </TabsContent>
        </template>
        <div v-else class="metric-detail-state">
          <div
            v-if="metric.isError.value && !notFound"
            class="grid justify-items-start gap-2"
            role="status"
          >
            <p class="surface-empty">{{ t("subjectWorkspace.metrics.detailFailed") }}</p>
            <Button type="button" size="sm" variant="outline" @click="metric.refetch()">{{
              t("subjectWorkspace.metrics.retry")
            }}</Button>
          </div>
          <p v-else-if="notFound" class="surface-empty" role="status">
            {{ t("subjectWorkspace.metrics.notFound") }}
          </p>
          <div
            v-else-if="selectedId || listPending"
            class="grid gap-3"
            aria-busy="true"
            role="status"
            :aria-label="t('subjectWorkspace.metrics.loadingDetail')"
          >
            <Skeleton class="h-6 w-1/2" />
            <Skeleton class="h-16 w-full" />
          </div>
          <p v-else class="surface-empty">{{ t("subjectWorkspace.metrics.selectHint") }}</p>
        </div>
      </template>

      <template v-if="current" #detail-footer>
        <div class="metric-detail-footer">
          <p v-if="view === 'definition'" class="surface-note">
            {{ t("subjectWorkspace.metrics.draftNote") }}
          </p>
          <TabsList
            class="metric-view-tabs"
            :aria-label="t('subjectWorkspace.metrics.detailLabel')"
          >
            <TabsTrigger
              v-for="panel in panels"
              :key="panel.key"
              :value="panel.key"
              class="metric-view-tab"
            >
              {{ panel.label }}
            </TabsTrigger>
          </TabsList>
        </div>
      </template>
    </MasterDetailWorkspace>
  </TabsRoot>

  <DbtImportDialog
    v-model:visible="dbtImportVisible"
    :subject-id="subjectId"
    @applied="emit('refresh')"
  />
</template>

<style scoped>
.metric-workspace {
  --object-list-track: clamp(14rem, 30%, 20rem);
}

.metric-detail-header {
  display: grid;
  min-width: 0;
  gap: 8px;
}

.metric-detail-title {
  margin: 0;
  font-size: var(--font-size-section);
  font-weight: 600;
  color: var(--ink-primary);
}

.metric-detail-state {
  min-width: 0;
  padding: 12px;
}

.metric-detail-footer {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.metric-detail-footer .surface-note {
  flex: 1 1 10rem;
  min-width: 0;
}

.metric-view-tabs {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: center;
  gap: 2px;
  padding: 3px;
  border-block-end: 1px solid var(--stroke-default);
}

.metric-view-tab {
  min-height: 32px;
  padding: 4px 12px;
  border-block-end: 2px solid transparent;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
}

.metric-view-tab[data-state="active"] {
  border-block-end-color: var(--brand-link);
  color: var(--brand-link);
  font-weight: 600;
}

.metric-view-tab:focus-visible,
.metric-tab-panel:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

@media (width < 768px) {
  .metric-view-tab {
    min-height: 40px;
  }
}
</style>
