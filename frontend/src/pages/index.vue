<script setup lang="ts">
import { computed, ref, watch } from "vue";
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

const { t, te, locale } = useI18n();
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

/** The published count opens the MCP directory filtered to published services. */
const facts = computed<HeaderFact[]>(() => [
  {
    key: "ds",
    label: t("workbench.facts.datasources"),
    value: counts.value?.datasources ?? "–",
    icon: VISIT_ICONS.datasource,
    to: "/datasources",
  },
  {
    key: "subjects",
    label: t("workbench.facts.subjects"),
    value: counts.value?.subjects ?? "–",
    icon: VISIT_ICONS.subject,
    to: "/subjects",
  },
  {
    key: "published",
    label: t("workbench.facts.published"),
    value: publishedTotal.value ?? "–",
    icon: VISIT_ICONS["mcp-service"],
    to: { path: "/mcp-services", query: { status: "PUBLISHED" } },
  },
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
const extraCount = computed(() => Math.max(0, scopedItems.value.length - ATTENTION_VISIBLE));
watch(scope, () => (expanded.value = false));
watch(extraCount, (count) => {
  if (!count) expanded.value = false;
});

const attentionText = (item: AttentionItem) => {
  const params = {
    name: item.name ?? "",
    count: item.count ?? 0,
    version: item.version ?? "",
  };
  // Named objects lead with the object; the kind explains what needs doing underneath.
  const summaryKey = `workbench.attention.kinds.${item.kind}.summary`;
  const named = Boolean(item.name) && te(summaryKey);
  return {
    title: named ? item.name! : t(`workbench.attention.kinds.${item.kind}.title`),
    detail: t(`workbench.attention.kinds.${item.kind}.${named ? "summary" : "detail"}`, params),
    action: t(`workbench.attention.kinds.${item.kind}.action`),
  };
};

const visitTypeLabel = (type: string) => t(`workbench.recent.types.${type}`);
const formatCount = (value: number) => value.toLocaleString(locale.value);
</script>

<template>
  <ListPageShell class="workbench-page" dock-heading :title="t('workbench.title')">
    <template #actions>
      <span v-if="updatedTime" class="workbench-updated">
        {{ t("workbench.updatedAt", { time: updatedTime }) }}
      </span>
      <el-button :icon="RotateCw" :loading="refreshing" @click="refresh">
        {{ t("common.refresh") }}
      </el-button>
    </template>

    <p v-if="failed" class="workbench-alert" role="alert">{{ t("workbench.loadFailed") }}</p>

    <HeaderFacts :items="facts" size="large" />

    <!-- Columns stack their cards at natural height, so no card stretches to its neighbour. -->
    <WorkspaceColumns :columns="['minmax(0, 2fr)', 'minmax(0, 1fr)']" :collapse="1024">
      <div class="flex min-w-0 flex-col gap-6">
        <WorkSurface variant="card" :title="t('workbench.attention.title')">
          <template #actions>
            <SegmentedTabs
              v-model="scope"
              :tabs="scopeTabs"
              class="scope-switch"
              :aria-label="t('workbench.attention.title')"
            />
          </template>
          <div v-if="attentionLoading" v-loading="true" class="card-placeholder" />
          <p v-else-if="!scopedItems.length && attentionFailed" class="card-empty">
            {{ t("workbench.cardFailed") }}
          </p>
          <p v-else-if="!scopedItems.length" class="card-empty">
            {{
              scope === "mine" ? t("workbench.attention.emptyMine") : t("workbench.attention.empty")
            }}
          </p>
          <ul v-else id="workbench-attention-items" class="attention-list">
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
            v-if="!attentionLoading && extraCount > 0"
            type="button"
            class="attention-more"
            aria-controls="workbench-attention-items"
            :aria-expanded="expanded"
            @click="expanded = !expanded"
          >
            {{
              expanded
                ? t("workbench.attention.less")
                : t("workbench.attention.more", { count: extraCount })
            }}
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
        </WorkSurface>

        <WorkSurface variant="card" :title="t('workbench.runtime.title')">
          <div v-if="servicesLoading" v-loading="true" class="card-placeholder" />
          <p
            v-else-if="servicesFailed || (!runtimeRows.length && runtimeSkipped)"
            class="card-empty"
          >
            {{ t("workbench.cardFailed") }}
          </p>
          <p v-else-if="!runtimeRows.length" class="card-empty">
            {{ t("workbench.runtime.empty") }}
          </p>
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
                  <StatusBadge
                    dot
                    :tone="row.service.status === 'PUBLISHED' ? 'success' : 'neutral'"
                  >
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
        </WorkSurface>
      </div>

      <div class="flex min-w-0 flex-col gap-6">
        <WorkSurface variant="card" :title="t('workbench.releases.title')">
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
        </WorkSurface>

        <WorkSurface variant="card" :title="t('workbench.recent.title')">
          <p v-if="!recentVisits.length" class="card-empty">{{ t("workbench.recent.empty") }}</p>
          <!-- A third of the page wide: the type is an icon so the name gets the room. -->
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
        </WorkSurface>
      </div>
    </WorkspaceColumns>
  </ListPageShell>
</template>

<style scoped>
.workbench-page {
  gap: var(--workspace-block-space);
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

/* The switch fills its own header slot instead of stretching to the card width. */
.scope-switch {
  width: auto;
}

.card-placeholder {
  min-height: 132px;
}

.card-empty {
  display: flex;
  min-height: 64px;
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
  min-height: 56px;
  align-items: center;
  gap: 14px;
  padding: 8px 0;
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
</style>
