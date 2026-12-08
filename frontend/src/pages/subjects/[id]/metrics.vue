<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/vue-query";
import { Plus, Search, Upload } from "@lucide/vue";
import { listMetrics } from "~/api/metric";
import { subjectKeys } from "~/api/query-keys";
import DbtImportDialog from "~/components/subject/DbtImportDialog.vue";
import MetricDefinition from "~/components/subject/MetricDefinition.vue";
import MetricEvidence from "~/components/subject/MetricEvidence.vue";
import { useSubjectMetric } from "~/composables/useSubjectWorkbench";
import { useQueryState } from "~/composables/useWorkspaceRoute";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string; datasourceId?: string }>();
const emit = defineEmits<{ refresh: [] }>();

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const queryClient = useQueryClient();

const { q, page, size } = useQueryState("metric", { q: "", page: 1, size: 20 });
const keyword = ref(q.value);
function search() {
  q.value = keyword.value.trim();
  page.value = 1;
}

const list = useQuery({
  queryKey: computed(() =>
    subjectKeys.metrics(props.subjectId, { q: q.value, page: page.value, size: size.value }),
  ),
  queryFn: ({ signal }) =>
    listMetrics(props.subjectId, page.value, size.value, q.value || undefined, signal),
  // Paging and searching keep the current list on screen. The page remounts per subject.
  placeholderData: keepPreviousData,
});
const metrics = computed(() => list.data.value?.data ?? []);
const total = computed(() => list.data.value?.total ?? 0);

const selectedId = computed(() =>
  typeof route.query.metric === "string" ? route.query.metric : undefined,
);
const selectedLocation = (metricId?: string) => ({
  query: { ...route.query, metric: metricId },
});

// Opening the tab without a selection shows the first metric of the list.
watch(
  [() => list.data.value, selectedId],
  ([result, selected]) => {
    if (!selected && result?.data.length && !list.isPlaceholderData.value) {
      void router.replace(selectedLocation(result.data[0].id));
    }
  },
  { immediate: true },
);

const metric = useSubjectMetric(() => props.subjectId, selectedId);
// A metric id from another subject is treated as missing rather than shown under this one.
// A failed reload keeps the last data, so an error (such as a deleted metric) hides it.
const current = computed(() => {
  const data = metric.data.value;
  return selectedId.value && !metric.isError.value && data?.subject_id === props.subjectId
    ? data
    : null;
});
const missing = computed(
  () =>
    Boolean(selectedId.value) &&
    (metric.isError.value ||
      (metric.data.value != null && metric.data.value.subject_id !== props.subjectId)),
);
// Text for the right side when no metric is shown; empty while a metric is selected or about
// to be, so the loading state shows instead of a passing empty hint.
const emptyText = computed(() => {
  if (missing.value) return t("subjectWorkspace.metrics.notFound");
  if (selectedId.value || list.isPending.value || metrics.value.length) return "";
  if (list.isError.value) return t("common.loadFailed");
  return q.value ? t("subjectWorkspace.noMatches") : t("subjectWorkspace.metrics.emptyHint");
});

const metricsPath = computed(() => `/subjects/${encodeURIComponent(props.subjectId)}/metrics`);
const createMetric = () => router.push({ path: `${metricsPath.value}/new`, query: route.query });

const dbtImportVisible = ref(false);

async function onDeleted(metricId: string) {
  // Reload the list before clearing the selection, so the first-metric selection cannot
  // pick the deleted metric from the old list.
  await queryClient.invalidateQueries({ queryKey: subjectKeys.metricLists(props.subjectId) });
  await router.replace(selectedLocation(undefined));
  queryClient.removeQueries({ queryKey: subjectKeys.metric(props.subjectId, metricId) });
  emit("refresh");
}
</script>

<template>
  <div class="metric-workspace">
    <div class="metric-grid">
      <div class="work-surface metric-list">
        <el-input
          v-model="keyword"
          :placeholder="t('metric.searchPlaceholder')"
          :prefix-icon="Search"
          clearable
          @keyup.enter="search"
          @clear="search"
        />
        <div v-loading="list.isPending.value" class="metric-items">
          <nav v-if="metrics.length" :aria-label="t('subjectWorkspace.metrics.listLabel')">
            <RouterLink
              v-for="item in metrics"
              :key="item.id"
              :to="selectedLocation(item.id)"
              :aria-current="item.id === selectedId ? 'true' : undefined"
              replace
              class="metric-item"
              :class="{ 'is-active': item.id === selectedId }"
            >
              <span class="metric-item-name" :title="item.name">{{ item.name }}</span>
              <span class="metric-item-code" :title="item.code">{{ item.code }}</span>
            </RouterLink>
          </nav>
          <p v-else-if="list.isError.value" class="surface-empty">{{ t("common.loadFailed") }}</p>
          <p v-else-if="!list.isPending.value" class="surface-empty">
            {{ q ? t("subjectWorkspace.noMatches") : t("metric.emptyList") }}
          </p>
        </div>
        <el-pagination
          v-if="total > size"
          v-model:current-page="page"
          :page-size="size"
          :total="total"
          layout="prev, pager, next"
          size="small"
          :pager-count="5"
          class="metric-pager"
        />
        <div class="metric-list-footer">
          <el-button text :icon="Plus" @click="createMetric">
            {{ t("metric.createButton") }}
          </el-button>
          <el-button text :icon="Upload" @click="dbtImportVisible = true">
            {{ t("subjectWorkspace.metrics.dbtImport") }}
          </el-button>
        </div>
      </div>

      <!-- While another metric loads, the mask keeps edit and delete off the previous one. -->
      <template v-if="current">
        <MetricDefinition
          v-loading="metric.isPlaceholderData.value"
          class="metric-definition"
          :subject-id="subjectId"
          :metric="current"
          @deleted="onDeleted"
        />
        <MetricEvidence
          v-loading="metric.isPlaceholderData.value"
          class="metric-evidence"
          :subject-id="subjectId"
          :metric="current"
        />
      </template>
      <section v-else class="work-surface metric-empty">
        <p v-if="emptyText" class="surface-empty">{{ emptyText }}</p>
        <div v-else v-loading="true" class="surface-placeholder" />
      </section>
    </div>

    <DbtImportDialog
      v-model:visible="dbtImportVisible"
      :subject-id="subjectId"
      @applied="emit('refresh')"
    />
  </div>
</template>

<style scoped>
/* The workspace fills the content area, so the cards reach its bottom and the list uses the
   full height before it scrolls. */
.metric-workspace {
  display: flex;
  flex: 1;
  flex-direction: column;
  container-type: inline-size;
}

/* Cards in a row stretch to the same height. */
.metric-grid {
  display: grid;
  flex: 1;
  grid-template-columns: 240px minmax(0, 1fr) minmax(0, 320px);
  grid-template-rows: 1fr;
  gap: 16px;
}

/* The list takes the height of the cards beside it and scrolls inside, so a long list neither
   stretches the definition nor pushes the evidence down. */
.metric-list {
  contain: size;
  min-height: 360px;
  gap: 12px;
  padding: 16px;
}

.metric-items {
  min-height: 96px;
  flex: 1;
  overflow-y: auto;
}

.metric-items nav {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.metric-item {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 2px;
  padding: 8px 12px;
  border-radius: var(--radius-control);
  color: var(--ink-primary);
  text-decoration: none;
}

.metric-item:hover {
  background: var(--surface-subtle);
}

.metric-item.is-active {
  background: var(--brand-soft);
}

/* Drawn inside the item, so the scrolling list does not clip the focus ring. */
.metric-item:focus-visible {
  outline-offset: -2px;
}

.metric-item-name {
  overflow: hidden;
  font-size: var(--font-size-body);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.metric-item.is-active .metric-item-name {
  font-weight: 600;
}

.metric-item-code {
  overflow: hidden;
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.metric-pager {
  justify-content: center;
}

.metric-list-footer {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  padding-top: 12px;
  border-top: 1px solid var(--stroke-default);
}

.metric-list-footer .ep-button + .ep-button {
  margin-left: 0;
}

.metric-empty {
  grid-column: 2 / -1;
}

/* Narrow containers move the evidence under the definition, then stack every column. The list
   stays in the first row so it ends with the definition and its create button stays in reach. */
@container (width < 1040px) {
  .metric-grid {
    grid-template-columns: 220px minmax(0, 1fr);
    grid-template-rows: 1fr auto;
  }

  .metric-evidence {
    grid-column: 2;
  }
}

@container (width < 640px) {
  .metric-grid {
    grid-template-columns: minmax(0, 1fr);
    grid-template-rows: none;
    align-content: start;
  }

  /* Stacked, the list has its own row and shows in full. */
  .metric-list {
    contain: none;
    min-height: 0;
  }

  .metric-evidence,
  .metric-empty {
    grid-column: auto;
  }
}
</style>
