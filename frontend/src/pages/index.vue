<script setup lang="ts">
import { computed, ref } from "vue";
import { useI18n } from "vue-i18n";
import { ChevronRight, Database, Layers, PlugZap, RotateCw } from "@lucide/vue";
import type { HeaderFact } from "~/components/common/HeaderFacts.vue";
import { useRelativeDay } from "~/composables/datetime";
import {
  recentVisitPath,
  useRecentVisits,
  type RecentVisitType,
} from "~/composables/useRecentVisits";
import { useWorkbench, WORKBENCH_LIMIT, type AttentionItem } from "~/composables/useWorkbench";
import { useAuthStore } from "~/stores/auth";

const ATTENTION_VISIBLE = 6;
/** The sidebar icons of each object type. */
const VISIT_ICONS: Record<RecentVisitType, typeof Database> = {
  datasource: Database,
  subject: Layers,
  "mcp-service": PlugZap,
};

const { t, locale } = useI18n();
const auth = useAuthStore();
const relativeDay = useRelativeDay();
const {
  counts,
  publishedTotal,
  attention,
  attentionLoading,
  attentionFailed,
  attentionIncomplete,
  truncated,
  releases,
  releasesSkipped,
  runtimeRows,
  runtimeSkipped,
  servicesLoading,
  servicesFailed,
  updatedAt,
  refreshing,
  failed,
  refresh,
} = useWorkbench();
const recentVisits = useRecentVisits();

const facts = computed<HeaderFact[]>(() => [
  { key: "ds", label: t("workbench.facts.datasources"), value: counts.value?.datasources ?? "–" },
  { key: "subjects", label: t("workbench.facts.subjects"), value: counts.value?.subjects ?? "–" },
  { key: "published", label: t("workbench.facts.published"), value: publishedTotal.value ?? "–" },
]);

const updatedTime = computed(() =>
  updatedAt.value
    ? new Date(updatedAt.value).toLocaleTimeString(locale.value, {
        hour: "2-digit",
        minute: "2-digit",
        hour12: false,
      })
    : "",
);

const scope = ref<"all" | "mine">("all");
const mine = computed(() =>
  attention.value.filter((item) => !!auth.user?.id && item.createdBy === auth.user.id),
);
const scopeTabs = computed(() => [
  { key: "all", label: t("workbench.attention.all"), badge: attention.value.length },
  { key: "mine", label: t("workbench.attention.mine"), badge: mine.value.length },
]);
const scopedItems = computed(() => (scope.value === "mine" ? mine.value : attention.value));
const expanded = ref(false);
const visibleItems = computed(() =>
  expanded.value ? scopedItems.value : scopedItems.value.slice(0, ATTENTION_VISIBLE),
);
const hiddenCount = computed(() => scopedItems.value.length - visibleItems.value.length);

const attentionText = (item: AttentionItem) => ({
  title: t(`workbench.attention.kinds.${item.kind}.title`),
  detail: t(`workbench.attention.kinds.${item.kind}.detail`, {
    name: item.name ?? "",
    count: item.count ?? 0,
    version: item.version ?? "",
  }),
  action: t(`workbench.attention.kinds.${item.kind}.action`),
});

const visitTypeLabel = (type: string) => t(`workbench.recent.types.${type}`);
const formatCount = (value: number) => value.toLocaleString(locale.value);
</script>

<template>
  <div class="workbench-page">
    <header class="workbench-heading">
      <div class="workbench-heading-main">
        <h1>{{ t("workbench.title") }}</h1>
        <HeaderFacts :items="facts" size="large" />
      </div>
      <div class="workbench-heading-actions">
        <span v-if="updatedTime" class="workbench-updated">
          {{ t("workbench.updatedAt", { time: updatedTime }) }}
        </span>
        <el-button round :icon="RotateCw" :loading="refreshing" @click="refresh">
          {{ t("common.refresh") }}
        </el-button>
      </div>
    </header>

    <p v-if="failed" class="workbench-alert" role="alert">{{ t("workbench.loadFailed") }}</p>

    <div class="workbench-grid">
      <section class="object-card" aria-labelledby="workbench-attention">
        <div class="surface-header">
          <h2 id="workbench-attention">{{ t("workbench.attention.title") }}</h2>
          <SegmentedTabs v-model="scope" :tabs="scopeTabs" class="scope-switch" />
        </div>
        <div v-if="attentionLoading" v-loading="true" class="card-placeholder" />
        <p v-else-if="!scopedItems.length && attentionFailed" class="card-empty">
          {{ t("workbench.cardFailed") }}
        </p>
        <p v-else-if="!scopedItems.length" class="card-empty">
          {{
            scope === "mine" ? t("workbench.attention.emptyMine") : t("workbench.attention.empty")
          }}
        </p>
        <ul v-else class="attention-list">
          <li v-for="item in visibleItems" :key="item.key">
            <RouterLink :to="item.to" class="attention-row">
              <span class="attention-dot" :data-tone="item.tone" aria-hidden="true" />
              <span class="attention-copy">
                <strong>{{ attentionText(item).title }}</strong>
                <span>{{ attentionText(item).detail }}</span>
              </span>
              <span class="attention-action">
                {{ attentionText(item).action }}
                <ChevronRight :size="15" :stroke-width="1.75" aria-hidden="true" />
              </span>
            </RouterLink>
          </li>
        </ul>
        <button
          v-if="!attentionLoading && hiddenCount > 0"
          type="button"
          class="attention-more"
          @click="expanded = true"
        >
          {{ t("workbench.attention.more", { count: hiddenCount }) }}
        </button>
        <p
          v-if="
            !attentionLoading && attentionIncomplete && !(attentionFailed && !scopedItems.length)
          "
          class="surface-note"
        >
          {{ t("workbench.attention.partial") }}
        </p>
        <p v-if="!attentionLoading && truncated" class="surface-note">
          {{ t("workbench.attention.truncated", { limit: WORKBENCH_LIMIT }) }}
        </p>
      </section>

      <section class="object-card" aria-labelledby="workbench-releases">
        <div class="surface-header">
          <h2 id="workbench-releases">{{ t("workbench.releases.title") }}</h2>
        </div>
        <div v-if="servicesLoading" v-loading="true" class="card-placeholder" />
        <p v-else-if="servicesFailed || (!releases.length && releasesSkipped)" class="card-empty">
          {{ t("workbench.cardFailed") }}
        </p>
        <p v-else-if="!releases.length" class="card-empty">{{ t("workbench.releases.empty") }}</p>
        <table v-else class="summary-table">
          <colgroup>
            <col />
            <col class="w-[22%]" />
            <col class="w-[34%]" />
          </colgroup>
          <thead>
            <tr>
              <th scope="col">{{ t("workbench.releases.service") }}</th>
              <th scope="col">{{ t("workbench.releases.version") }}</th>
              <th scope="col" class="is-num">{{ t("workbench.releases.publishedAt") }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in releases" :key="row.service.id">
              <td :title="row.service.name">
                <RouterLink :to="`/mcp-services/${encodeURIComponent(row.service.id)}/version`">
                  {{ row.service.name }}
                </RouterLink>
              </td>
              <td>v{{ row.latest.version_number }}</td>
              <td class="is-num">{{ relativeDay(row.latest.created_at) }}</td>
            </tr>
          </tbody>
        </table>
      </section>

      <section class="object-card" aria-labelledby="workbench-runtime">
        <div class="surface-header">
          <h2 id="workbench-runtime">{{ t("workbench.runtime.title") }}</h2>
        </div>
        <div v-if="servicesLoading" v-loading="true" class="card-placeholder" />
        <p v-else-if="servicesFailed || (!runtimeRows.length && runtimeSkipped)" class="card-empty">
          {{ t("workbench.cardFailed") }}
        </p>
        <p v-else-if="!runtimeRows.length" class="card-empty">{{ t("workbench.runtime.empty") }}</p>
        <table v-else class="summary-table">
          <colgroup>
            <col />
            <col class="w-[18%]" />
            <col class="w-[16%]" />
            <col class="w-[12%]" />
            <col class="w-[20%]" />
          </colgroup>
          <thead>
            <tr>
              <th scope="col">{{ t("workbench.runtime.service") }}</th>
              <th scope="col">{{ t("workbench.runtime.status") }}</th>
              <th scope="col" class="is-num">{{ t("workbench.runtime.calls") }}</th>
              <th scope="col" class="is-num">{{ t("workbench.runtime.failures") }}</th>
              <th scope="col" class="is-num">{{ t("workbench.runtime.lastCall") }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in runtimeRows" :key="row.service.id">
              <td :title="row.service.name">
                <RouterLink :to="`/mcp-services/${encodeURIComponent(row.service.id)}/stats`">
                  {{ row.service.name }}
                </RouterLink>
              </td>
              <td>
                <StatusBadge dot :tone="row.service.status === 'PUBLISHED' ? 'success' : 'neutral'">
                  {{
                    row.service.status === "PUBLISHED"
                      ? t("workbench.runtime.running")
                      : t("workbench.runtime.stopped")
                  }}
                </StatusBadge>
              </td>
              <td class="is-num">{{ formatCount(row.todayCalls) }}</td>
              <td class="is-num">{{ formatCount(row.todayFailures) }}</td>
              <td class="is-num">{{ row.lastCallAt ? relativeDay(row.lastCallAt) : "—" }}</td>
            </tr>
          </tbody>
        </table>
      </section>

      <section class="object-card" aria-labelledby="workbench-recent">
        <div class="surface-header">
          <h2 id="workbench-recent">{{ t("workbench.recent.title") }}</h2>
        </div>
        <p v-if="!recentVisits.length" class="card-empty">{{ t("workbench.recent.empty") }}</p>
        <!-- The card is a third of the page wide, so the type is an icon and the name gets the room. -->
        <table v-else class="summary-table recent-table">
          <thead>
            <tr>
              <th scope="col">{{ t("workbench.recent.object") }}</th>
              <th scope="col" class="is-num">{{ t("workbench.recent.visitedAt") }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="visit in recentVisits.slice(0, 5)" :key="`${visit.type}-${visit.id}`">
              <td :title="`${visitTypeLabel(visit.type)} · ${visit.name}`">
                <RouterLink :to="recentVisitPath(visit)" class="recent-object">
                  <component
                    :is="VISIT_ICONS[visit.type]"
                    :size="15"
                    :stroke-width="1.75"
                    aria-hidden="true"
                  />
                  <span class="sr-only">{{ visitTypeLabel(visit.type) }}</span>
                  <span class="recent-name">{{ visit.name }}</span>
                </RouterLink>
              </td>
              <td class="is-num">{{ relativeDay(visit.visitedAt) }}</td>
            </tr>
          </tbody>
        </table>
      </section>
    </div>
  </div>
</template>

<style scoped>
.workbench-page {
  display: flex;
  width: min(var(--xiaoai-page-max), 100%);
  min-height: 100%;
  flex-direction: column;
  gap: 24px;
  margin: 0 auto;
  padding: 24px;
}

.workbench-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.workbench-heading-main {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 10px;
}

.workbench-heading h1 {
  margin: 0;
  color: var(--ink-primary);
  font-size: var(--font-size-page);
  font-weight: 600;
  letter-spacing: -0.02em;
  line-height: 1.25;
}

.workbench-heading-actions {
  display: flex;
  flex: none;
  align-items: center;
  gap: 16px;
}

.workbench-updated {
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  font-variant-numeric: tabular-nums;
}

.workbench-alert {
  margin: 0;
  color: var(--status-danger);
  font-size: var(--font-size-support);
}

.workbench-grid {
  display: grid;
  grid-template-columns: minmax(0, 2fr) minmax(0, 1fr);
  gap: 24px;
}

/* The switch is 36px tall; it overhangs the 32px header instead of growing it, so this title
   sits at the same height as the one in the card beside it. */
.scope-switch {
  width: auto;
  margin-block: -2px;
}

.card-placeholder {
  min-height: 132px;
}

.card-empty {
  display: flex;
  min-height: 88px;
  align-items: center;
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
}

/* The time column keeps the width of its text; the name takes the rest. */
.recent-table {
  table-layout: auto;
}

.recent-table td:first-child {
  width: 100%;
  max-width: 0;
}

.recent-object {
  display: flex;
  align-items: center;
  gap: 8px;
}

.recent-object svg {
  flex: none;
  color: var(--ink-muted);
}

.recent-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
}

.attention-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.attention-list li + li {
  border-top: 1px solid var(--stroke-default);
}

.attention-row {
  display: flex;
  min-height: 60px;
  align-items: center;
  gap: 14px;
  padding: 10px 0;
  color: inherit;
  text-decoration: none;
}

.attention-row:focus-visible {
  border-radius: var(--radius-control);
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

/* Centred on the 20px title line rather than on the two-line block. */
.attention-dot {
  width: 8px;
  height: 8px;
  flex: none;
  align-self: flex-start;
  margin-top: 6px;
  border-radius: 50%;
  background: var(--ink-muted);
}

.attention-dot[data-tone="danger"] {
  background: var(--status-danger-dot);
}

.attention-dot[data-tone="warning"] {
  background: var(--status-warning-dot);
}

.attention-copy {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 3px;
}

.attention-copy strong {
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 600;
  line-height: 20px;
}

.attention-copy span {
  overflow: hidden;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.attention-action {
  display: inline-flex;
  flex: none;
  align-items: center;
  gap: 2px;
  color: var(--brand-link);
  font-size: var(--font-size-body);
}

.attention-row:hover .attention-action {
  text-decoration: underline;
}

.attention-more {
  align-self: flex-start;
  margin-top: 8px;
  padding: 0;
  border: 0;
  background: none;
  color: var(--brand-link);
  cursor: pointer;
  font-size: var(--font-size-support);
}

.attention-more:hover {
  text-decoration: underline;
}

.attention-more:focus-visible {
  border-radius: var(--radius-control);
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

@media (width < 1024px) {
  .workbench-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

@media (width < 768px) {
  .workbench-page {
    padding: 20px;
  }

  .workbench-heading {
    flex-direction: column;
  }

  .workbench-heading-actions {
    width: 100%;
    justify-content: space-between;
  }
}
</style>
