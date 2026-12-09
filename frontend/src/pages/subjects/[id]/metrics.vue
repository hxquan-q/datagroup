<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/vue-query";
import { ApiError } from "~/api/http";
import { listMetrics } from "~/api/metric";
import { subjectKeys } from "~/api/query-keys";
import DbtImportDialog from "~/components/subject/DbtImportDialog.vue";
import MetricCatalog from "~/components/subject/MetricCatalog.vue";
import MetricDefinition from "~/components/subject/MetricDefinition.vue";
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
const selectedId = computed(() =>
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
    },
  });
}
function selectPage(page: number) {
  if (page === filters.value.page) return;
  return router.replace({
    query: {
      ...route.query,
      metric_page: page === 1 ? undefined : String(page),
      metric: undefined,
    },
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

async function select(id: string) {
  await router.replace({ query: { ...route.query, metric: id } });
}
watch(
  [data, selectedId],
  ([result, selected]) => {
    if (!list.isError.value && !selected && result?.data[0]) void select(result.data[0].id);
  },
  { immediate: true },
);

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
const detail = ref<HTMLElement>();
async function jump() {
  await nextTick();
  if (!detail.value) return;
  detail.value.focus({ preventScroll: true });
  detail.value.scrollIntoView({ block: "nearest" });
}
function changeView(value: string) {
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
  if (selectedId.value === metricId)
    await router.replace({ query: { ...route.query, metric: undefined } });
  emit("refresh");
}
</script>

<template>
  <WorkspaceColumns :columns="['minmax(220px, 270px)', 'minmax(0, 1fr)']" :collapse="680" gap="16">
    <MetricCatalog
      v-model:keyword="keyword"
      :items="items"
      :selected="selectedId"
      :can-jump="Boolean(selectedId)"
      :pending="listPending"
      :failed="list.isError.value"
      :q="filters.q"
      :page="filters.page"
      :size="filters.size"
      :total="total"
      @search="search"
      @page="selectPage"
      @select="select"
      @jump="jump"
      @retry="list.refetch()"
      @create="createMetric"
      @import-dbt="dbtImportVisible = true"
    />

    <section
      ref="detail"
      tabindex="-1"
      class="metric-detail"
      :aria-label="t('subjectWorkspace.metrics.detailLabel')"
    >
      <template v-if="current">
        <SegmentedTabs
          :model-value="view"
          :tabs="panels"
          class="w-fit"
          :aria-label="t('subjectWorkspace.metrics.detailLabel')"
          @update:model-value="changeView"
        />
        <div role="tabpanel" :aria-label="panels.find((panel) => panel.key === view)?.label">
          <MetricDefinition
            v-if="view === 'definition'"
            :key="current.id"
            :subject-id="subjectId"
            :metric="current"
            @deleted="onDeleted"
          />
          <MetricEvidence v-else :key="current.id" :subject-id="subjectId" :metric="current" />
        </div>
      </template>
      <WorkSurface v-else>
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
      </WorkSurface>
    </section>

    <DbtImportDialog
      v-model:visible="dbtImportVisible"
      :subject-id="subjectId"
      @applied="emit('refresh')"
    />
  </WorkspaceColumns>
</template>

<style scoped>
.metric-detail {
  display: grid;
  min-width: 0;
  gap: 12px;
  scroll-margin-block: 72px 24px;
}
</style>
