<script setup lang="ts">
import { computed } from "vue";
import { useQuery } from "@tanstack/vue-query";
import { ArrowRight, Cable, Database, Layers } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { listDataSources } from "~/api/datasource";
import { listSubjects } from "~/api/subject";
import { listMcpServices } from "~/api/mcp-service";
import { formatDateTime } from "~/composables";

const { t } = useI18n();
const sources = useQuery({
  queryKey: ["home", "sources"],
  queryFn: ({ signal }) => listDataSources(1, 8, undefined, signal),
});
const subjects = useQuery({
  queryKey: ["home", "subjects"],
  queryFn: ({ signal }) => listSubjects(1, 8, undefined, signal),
});
const services = useQuery({
  queryKey: ["home", "services"],
  queryFn: ({ signal }) => listMcpServices(1, 8, undefined, undefined, signal),
});
const published = useQuery({
  queryKey: ["home", "published"],
  queryFn: ({ signal }) => listMcpServices(1, 1, undefined, "PUBLISHED", signal),
});

const pending = computed(() => [sources, subjects, services, published].some((query) => query.isPending.value));
const failed = computed(() => [sources, subjects, services, published].some((query) => query.isError.value));
const steps = computed(() => [
  { icon: Database, title: t("home.taskFlow.connect"), detail: t("home.workflow.step1Desc"),
    count: sources.data.value?.total, to: "/datasources" },
  { icon: Layers, title: t("home.taskFlow.model"), detail: t("home.workflow.step2Desc"),
    count: subjects.data.value?.total, to: "/subjects" },
  { icon: Cable, title: t("home.taskFlow.publish"), detail: t("home.taskFlow.publishDetail"),
    count: published.data.value?.total, to: services.data.value?.data.find((item) => item.status === "DRAFT")
      ? `/mcp-services/${services.data.value.data.find((item) => item.status === "DRAFT")!.id}/version`
      : "/mcp-services" },
]);
const complete = computed(() => steps.value.filter((step) => (step.count ?? 0) > 0).length);
const next = computed(() => steps.value.find((step) => step.count === 0));
const activity = computed(() => [
  ...(sources.data.value?.data ?? []).map((item) => ({ ...item, kind: t("home.stats.dataSources"), to: `/datasources/${item.id}/tables` })),
  ...(subjects.data.value?.data ?? []).map((item) => ({ ...item, kind: t("home.stats.subjects"), to: `/subjects/${item.id}` })),
  ...(services.data.value?.data ?? []).map((item) => ({ ...item, kind: t("home.stats.mcpServices"), to: `/mcp-services/${item.id}` })),
].flatMap((item) => {
  const date = item.updated_at || item.created_at;
  return date ? [{ id: item.id, name: item.name, kind: item.kind, to: item.to, date }] : [];
}).sort((a, b) => Date.parse(b.date) - Date.parse(a.date)).slice(0, 8));

function retry() {
  void Promise.all([sources.refetch(), subjects.refetch(), services.refetch(), published.refetch()]);
}
</script>

<template>
  <div class="list-page task-dashboard">
    <header class="page-heading">
      <div>
        <h1>{{ t("home.taskFlow.title") }}</h1>
        <p>{{ t("home.workflowSubtitle") }}</p>
      </div>
      <el-button v-if="next" type="primary" :icon="ArrowRight" @click="$router.push(next.to)">
        {{ next.title }}
      </el-button>
    </header>

    <el-alert v-if="failed" :title="t('common.loadFailed')" type="warning" :closable="false" show-icon>
      <el-button link type="primary" @click="retry">{{ t("common.refresh") }}</el-button>
    </el-alert>

    <section class="dashboard-panel" aria-labelledby="workflow-heading">
      <div class="dashboard-heading">
        <h2 id="workflow-heading">{{ t("home.taskFlow.setup") }}</h2>
        <span v-if="!pending">{{ t("home.taskFlow.progress", { count: complete }) }}</span>
      </div>
      <el-skeleton v-if="pending" :rows="3" animated />
      <ol v-else class="task-list">
        <li v-for="(step, index) in steps" :key="step.title">
          <RouterLink class="task-row" :to="step.to">
            <span class="task-icon"><component :is="step.icon" :size="20" /></span>
            <span class="min-w-0">
              <strong>{{ index + 1 }}. {{ step.title }}</strong>
              <span class="task-detail">{{ step.detail }}</span>
            </span>
            <el-tag v-if="step.count !== undefined" :type="step.count > 0 ? 'success' : 'info'" effect="plain">
              {{ t(step.count > 0 ? "home.onboarding.done" : "home.onboarding.pending") }}
            </el-tag>
            <ArrowRight :size="16" />
          </RouterLink>
        </li>
      </ol>
    </section>

    <section class="dashboard-panel" aria-labelledby="activity-heading">
      <div class="dashboard-heading"><h2 id="activity-heading">{{ t("home.taskFlow.activity") }}</h2></div>
      <el-skeleton v-if="pending" :rows="3" animated />
      <el-empty v-else-if="!activity.length" :description="t('home.taskFlow.noActivity')" />
      <ul v-else class="task-list">
        <li v-for="item in activity" :key="item.to">
          <RouterLink class="activity-row" :to="item.to">
            <span class="min-w-0">
              <strong class="block truncate" :title="item.name">{{ item.name }}</strong>
              <span class="task-detail">{{ item.kind }}</span>
            </span>
            <time :datetime="item.date">{{ formatDateTime(item.date) }}</time>
          </RouterLink>
        </li>
      </ul>
    </section>
  </div>
</template>

<style scoped>
.task-dashboard { gap: 24px; }
.dashboard-panel {
  padding: 20px 24px;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: 16px;
  background: var(--ep-bg-color);
}
.dashboard-heading { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
.dashboard-heading h2 { font-size: 18px; font-weight: 700; }
.dashboard-heading span, time, .task-detail { color: var(--ep-text-color-secondary); font-size: 13px; }
.task-list { margin: 0; padding: 0; list-style: none; }
.task-list li + li { border-top: 1px solid var(--ep-border-color-lighter); }
.task-row, .activity-row {
  display: grid; align-items: center; gap: 16px; padding: 12px 8px;
  color: var(--ep-text-color-primary); text-decoration: none; border-radius: 8px;
}
.task-row { grid-template-columns: auto minmax(0, 1fr) auto auto; }
.activity-row { grid-template-columns: minmax(0, 1fr) auto; }
.task-row:hover, .activity-row:hover { background: var(--ep-fill-color-light); }
.task-icon { display: grid; place-items: center; width: 40px; height: 40px; border-radius: 10px; color: var(--ep-color-primary); background: var(--ep-fill-color-light); }
.task-detail { display: block; margin-top: 4px; }
@media (max-width: 768px) {
  .dashboard-panel { padding: 16px; }
  .task-row { gap: 8px; }
  .task-row > svg:last-child { display: none; }
  time { text-align: end; }
}
</style>
