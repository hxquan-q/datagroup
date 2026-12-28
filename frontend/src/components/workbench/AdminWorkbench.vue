<script setup lang="ts">
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { ChevronRight, Database, Layers, LoaderCircle, PlugZap, RotateCw } from "@lucide/vue";
import { computed, ref, watch, type Component } from "vue";
import { useI18n } from "vue-i18n";
import { RouterLink, type RouteLocationRaw } from "vue-router";
import { useRelativeDay } from "~/composables/datetime";
import {
  recentVisitPath,
  useRecentVisits,
  type RecentVisitType,
} from "~/composables/useRecentVisits";
import {
  useWorkbench,
  WORKBENCH_LIMIT,
  type AttentionItem,
  type AttentionKind,
  type AttentionTone,
} from "~/composables/useWorkbench";
import { useAuthStore } from "~/stores/auth";

const ATTENTION_VISIBLE = 6;
/** The sidebar icons of each object type. */
const VISIT_ICONS: Record<RecentVisitType, typeof Database> = {
  datasource: Database,
  subject: Layers,
  "mcp-service": PlugZap,
};

interface WorkbenchFact {
  key: string;
  label: string;
  value: string | number;
  icon: Component;
  to: RouteLocationRaw;
}

const { t, te, locale } = useI18n();
const auth = useAuthStore();
const relativeDay = useRelativeDay();
const {
  counts,
  publishedTotal,
  attention,
  attentionLoading,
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

/** The right panel switches between recent releases and recent visits locally. */
const rightTab = ref("releases");
const rightTabs = computed(() => [
  { key: "releases", label: t("workbench.releases.title") },
  { key: "recent", label: t("workbench.recent.title") },
]);

/** The published count opens the MCP directory filtered to published services. */
const facts = computed<WorkbenchFact[]>(() => [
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
const attentionEmptyText = computed(() => {
  if (attentionLoading.value || attentionIncomplete.value || scopedItems.value.length) return;
  return scope.value === "mine"
    ? t("workbench.attention.emptyMine")
    : t("workbench.attention.empty");
});
const expanded = ref(false);
const visibleItems = computed(() =>
  expanded.value ? scopedItems.value : scopedItems.value.slice(0, ATTENTION_VISIBLE),
);
const extraCount = computed(() => Math.max(0, scopedItems.value.length - ATTENTION_VISIBLE));
watch(scope, () => (expanded.value = false));
watch(extraCount, (count) => {
  if (!count) expanded.value = false;
});

/** Kinds keep the order they first appear in the scoped list; counts cover the full kind. */
const attentionGroups = computed(() => {
  const order: AttentionKind[] = [];
  const counts = new Map<AttentionKind, number>();
  const tones = new Map<AttentionKind, AttentionTone>();
  for (const item of scopedItems.value) {
    if (!counts.has(item.kind)) order.push(item.kind);
    counts.set(item.kind, (counts.get(item.kind) ?? 0) + 1);
    if (!tones.has(item.kind)) tones.set(item.kind, item.tone);
  }
  const visibleByKind = new Map<AttentionKind, AttentionItem[]>();
  for (const item of visibleItems.value) {
    const items = visibleByKind.get(item.kind);
    if (items) items.push(item);
    else visibleByKind.set(item.kind, [item]);
  }
  return order
    .filter((kind) => visibleByKind.has(kind))
    .map((kind) => ({
      kind,
      tone: tones.get(kind)!,
      count: counts.get(kind)!,
      items: visibleByKind.get(kind)!,
    }));
});

const attentionText = (item: AttentionItem) => {
  const params = {
    name: item.name ?? "",
    count: item.count ?? 0,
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
const attentionGroupLabel = (kind: AttentionKind, count: number) =>
  t(`workbench.attention.groups.${kind}`, { count });

const visitTypeLabel = (type: string) => t(`workbench.recent.types.${type}`);
const formatCount = (value: number) => value.toLocaleString(locale.value);
</script>

<template>
  <ListPageShell class="workbench-page">
    <template #heading>
      <DetailPageShell
        :breadcrumbs="[{ label: t('layout.side.groups.start') }, { label: t('workbench.title') }]"
        :title="t('workbench.title')"
      >
        <template #actions>
          <span v-if="updatedTime" class="workbench-updated">
            {{ t("workbench.updatedAt", { time: updatedTime }) }}
          </span>
          <Button type="button" variant="outline" :disabled="refreshing" @click="refresh"
            ><LoaderCircle
              v-if="refreshing"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            /><RotateCw v-else aria-hidden="true" />
            {{ t("common.refresh") }}
          </Button>
        </template>
      </DetailPageShell>
    </template>

    <p v-if="failed" class="workbench-alert" role="alert">{{ t("workbench.loadFailed") }}</p>

    <nav class="workbench-facts" :aria-label="t('workbench.title')">
      <RouterLink v-for="item in facts" :key="item.key" :to="item.to" class="workbench-fact">
        <component
          :is="item.icon"
          v-if="item.icon"
          class="workbench-fact-icon"
          :size="16"
          :stroke-width="1.75"
          aria-hidden="true"
        />
        <span class="workbench-fact-label">{{ item.label }}</span>
        <span class="workbench-fact-value">{{ item.value }}</span>
        <ChevronRight
          class="workbench-fact-chevron"
          :size="16"
          :stroke-width="1.75"
          aria-hidden="true"
        />
      </RouterLink>
    </nav>

    <WorkspaceColumns :columns="['minmax(0, 1.6fr)', 'minmax(0, 1fr)']" :collapse="1024" gap="16">
      <WorkSurface
        variant="card"
        data-span="full"
        class="attention-panel"
        :class="{ 'attention-panel--empty': attentionEmptyText && !attention.length }"
        :title="t('workbench.attention.title')"
        :description="attentionEmptyText"
      >
        <template #actions>
          <SegmentedTabs
            v-model="scope"
            :tabs="scopeTabs"
            class="scope-switch"
            :aria-label="t('workbench.attention.title')"
          />
        </template>
        <Skeleton v-if="attentionLoading" class="h-32 w-full" />
        <ul v-else-if="scopedItems.length" id="workbench-attention-items" class="attention-list">
          <template v-for="group in attentionGroups" :key="group.kind">
            <li class="attention-group-header">
              <span class="attention-dot" :data-tone="group.tone" aria-hidden="true" />
              <span>{{ attentionGroupLabel(group.kind, group.count) }}</span>
            </li>
            <li v-for="item in group.items" :key="item.key">
              <RouterLink :to="item.to" class="attention-row">
                <span class="attention-dot" :data-tone="item.tone" aria-hidden="true" />
                <span class="attention-main">
                  <span class="attention-name" :title="attentionText(item).title">
                    {{ attentionText(item).title }}
                  </span>
                  <span class="attention-detail">{{ attentionText(item).detail }}</span>
                </span>
                <span class="attention-action">
                  {{ attentionText(item).action }}
                  <ChevronRight
                    class="attention-chevron"
                    :size="15"
                    :stroke-width="1.75"
                    aria-hidden="true"
                  />
                </span>
              </RouterLink>
            </li>
          </template>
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
        <div v-if="!attentionLoading && attentionIncomplete" class="card-empty" role="status">
          {{ t(scopedItems.length ? "workbench.attention.partial" : "workbench.cardFailed") }}
          <Button type="button" variant="link" :disabled="refreshing" @click="refresh">
            <LoaderCircle v-if="refreshing" class="animate-spin" aria-hidden="true" />
            {{ t("common.refresh") }}
          </Button>
        </div>
        <p v-if="!attentionLoading && truncated" class="surface-note">
          {{ t("workbench.attention.truncated", { limit: WORKBENCH_LIMIT }) }}
        </p>
      </WorkSurface>

      <WorkSurface variant="card" :title="t('workbench.runtime.title')">
        <Skeleton v-if="servicesLoading" class="h-32 w-full" />
        <p v-else-if="!runtimeRows.length && !servicesFailed && !runtimeSkipped" class="card-empty">
          {{ t("workbench.runtime.empty") }}
        </p>
        <table v-else-if="runtimeRows.length" class="summary-table">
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
                <StatusBadge :tone="row.service.status === 'PUBLISHED' ? 'success' : 'neutral'">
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
        <div
          v-if="!servicesLoading && (servicesFailed || runtimeSkipped)"
          class="card-empty"
          role="status"
        >
          {{ t(runtimeRows.length ? "workbench.loadFailed" : "workbench.cardFailed") }}
          <Button type="button" variant="link" :disabled="refreshing" @click="refresh">
            <LoaderCircle v-if="refreshing" class="animate-spin" aria-hidden="true" />
            {{ t("common.refresh") }}
          </Button>
        </div>
      </WorkSurface>

      <WorkSurface variant="card" class="right-panel">
        <SegmentedTabs
          v-model="rightTab"
          :tabs="rightTabs"
          class="right-panel-tabs"
          :aria-label="`${t('workbench.releases.title')} / ${t('workbench.recent.title')}`"
        />
        <template v-if="rightTab === 'releases'">
          <Skeleton v-if="servicesLoading" class="h-32 w-full" />
          <p v-else-if="!releases.length && !servicesFailed && !releasesSkipped" class="card-empty">
            {{ t("workbench.releases.empty") }}
          </p>
          <!-- Two-line rows give the service name the panel width and keep its release date together. -->
          <ul v-else-if="releases.length" class="release-list">
            <li v-for="row in releases" :key="row.service.id" class="release-item">
              <RouterLink
                :to="`/mcp-services/${encodeURIComponent(row.service.id)}/version`"
                class="release-name"
                :title="row.service.name"
              >
                {{ row.service.name }}
              </RouterLink>
              <span class="release-meta">{{ relativeDay(row.latest.created_at) }}</span>
            </li>
          </ul>
          <div
            v-if="!servicesLoading && (servicesFailed || releasesSkipped)"
            class="card-empty"
            role="status"
          >
            {{ t(releases.length ? "workbench.loadFailed" : "workbench.cardFailed") }}
            <Button type="button" variant="link" :disabled="refreshing" @click="refresh">
              <LoaderCircle v-if="refreshing" class="animate-spin" aria-hidden="true" />
              {{ t("common.refresh") }}
            </Button>
          </div>
        </template>
        <template v-else>
          <p v-if="!recentVisits.length" class="card-empty">
            {{ t("workbench.recent.empty") }}
          </p>
          <!-- Narrow column: two-line rows keep the name and its type and visit time readable. -->
          <ul v-else class="recent-list">
            <li v-for="visit in recentVisits.slice(0, 5)" :key="`${visit.type}-${visit.id}`">
              <RouterLink :to="recentVisitPath(visit)" class="recent-item">
                <component
                  :is="VISIT_ICONS[visit.type]"
                  class="recent-icon"
                  :size="16"
                  :stroke-width="1.75"
                  aria-hidden="true"
                />
                <span class="recent-copy">
                  <span class="recent-name" :title="visit.name">{{ visit.name }}</span>
                  <span class="recent-meta">
                    {{ visitTypeLabel(visit.type) }} · {{ relativeDay(visit.visitedAt) }}
                  </span>
                </span>
                <ChevronRight
                  class="recent-chevron"
                  :size="16"
                  :stroke-width="1.75"
                  aria-hidden="true"
                />
              </RouterLink>
            </li>
          </ul>
        </template>
      </WorkSurface>
    </WorkspaceColumns>
  </ListPageShell>
</template>

<style scoped>
.workbench-page {
  gap: 16px;
  padding-block-end: 24px;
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

.workbench-facts {
  display: grid;
  min-width: 0;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  overflow: hidden;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
}

.workbench-fact {
  display: flex;
  min-width: 0;
  min-height: 68px;
  align-items: center;
  gap: 10px;
  padding: 0 20px;
  color: inherit;
  text-decoration: none;
  transition: background-color var(--xiaoai-motion);
}

.workbench-fact + .workbench-fact {
  border-inline-start: 1px solid var(--stroke-default);
}

.workbench-fact:hover {
  background: var(--surface-subtle);
}

.workbench-fact:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.workbench-fact-icon {
  flex: none;
  color: var(--ink-muted);
}

.workbench-fact-label {
  min-width: 0;
  overflow: hidden;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 18px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.workbench-fact-value {
  flex: none;
  color: var(--ink-heading);
  font-size: 20px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
  line-height: 1;
}

.workbench-fact-chevron {
  flex: none;
  margin-inline-start: auto;
  color: var(--ink-muted);
}

@media (width < 640px) {
  .workbench-facts {
    grid-template-columns: minmax(0, 1fr);
  }

  .workbench-fact {
    min-height: 56px;
    padding-inline: 16px;
  }

  .workbench-fact + .workbench-fact {
    border-block-start: 1px solid var(--stroke-default);
    border-inline-start: 0;
  }
}

/* The switch fills its own header slot instead of stretching to the card width. */
.scope-switch {
  width: auto;
}

.card-empty {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  min-height: 64px;
  align-items: center;
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
}

.workbench-page .attention-panel :deep(.work-surface-body) {
  gap: 12px;
}

@container (width >= 680px) {
  .attention-panel--empty {
    padding-block: 12px;
  }

  .attention-panel--empty :deep(.page-section-header) {
    align-items: center;
    margin-bottom: 0;
  }

  .attention-panel--empty :deep(.page-section-heading) {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 4px 16px;
  }

  .attention-panel--empty :deep(.page-section-description) {
    margin: 0;
  }

  .attention-panel--empty .surface-note:first-child {
    margin-top: 8px;
  }
}

.right-panel {
  gap: 12px;
}

.release-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.release-item {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 2px;
  padding: 10px 0;
  border-bottom: 1px solid var(--stroke-default);
}

.release-item:first-child {
  padding-top: 0;
}

.release-item:last-child {
  padding-bottom: 0;
  border-bottom: 0;
}

.release-name {
  overflow: hidden;
  color: var(--brand-link);
  font-size: var(--font-size-body);
  line-height: 20px;
  text-decoration: none;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.release-name:hover {
  text-decoration: underline;
}

.release-name:focus-visible {
  border-radius: var(--radius-control);
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.release-meta {
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  font-variant-numeric: tabular-nums;
  line-height: 18px;
}

.recent-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.recent-list li + li {
  border-top: 1px solid var(--stroke-default);
}

.recent-item {
  display: flex;
  min-height: 56px;
  align-items: center;
  gap: 12px;
  margin-inline: -8px;
  padding: 8px;
  border-radius: var(--radius-control);
  color: inherit;
  text-decoration: none;
  transition: background-color var(--xiaoai-motion);
}

.recent-item:hover {
  background: var(--surface-subtle);
}

.recent-item:focus-visible {
  border-radius: var(--radius-control);
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.recent-icon {
  flex: none;
  color: var(--ink-muted);
}

.recent-copy {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 2px;
}

.recent-name {
  overflow: hidden;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  line-height: 20px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.recent-item:hover .recent-name {
  color: var(--brand-link);
}

.recent-meta {
  overflow: hidden;
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  line-height: 18px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.recent-chevron {
  flex: none;
  color: var(--ink-muted);
}

@media (prefers-reduced-motion: no-preference) {
  .recent-chevron,
  .attention-chevron,
  .workbench-fact-chevron {
    transition:
      transform var(--xiaoai-motion),
      color var(--xiaoai-motion);
  }

  .recent-item:hover .recent-chevron,
  .attention-row:hover .attention-chevron,
  .workbench-fact:hover .workbench-fact-chevron {
    transform: translateX(2px);
  }
}

.attention-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.attention-group-header {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  padding: 8px 0 4px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
  line-height: 18px;
}

.attention-group-header:first-child {
  padding-top: 2px;
}

.attention-group-header:not(:first-child) {
  margin-top: 4px;
}

.attention-row {
  display: grid;
  min-height: 36px;
  grid-template-columns: 8px minmax(0, 1fr) 96px;
  grid-template-areas: "dot main action";
  align-items: center;
  column-gap: 10px;
  margin-inline: -8px;
  padding: 6px 8px;
  border-radius: var(--radius-control);
  color: inherit;
  text-decoration: none;
  transition: background-color var(--xiaoai-motion);
}

.attention-row:hover {
  background: var(--surface-subtle);
}

.attention-row:focus-visible {
  border-radius: var(--radius-control);
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.attention-dot {
  flex: none;
  border-radius: 50%;
  background: var(--ink-muted);
}

.attention-group-header .attention-dot {
  width: 6px;
  height: 6px;
}

.attention-row .attention-dot {
  grid-area: dot;
  width: 8px;
  height: 8px;
}

.attention-dot[data-tone="danger"] {
  background: var(--status-danger-dot);
}

.attention-dot[data-tone="warning"] {
  background: var(--status-warning-dot);
}

.attention-main {
  display: flex;
  min-width: 0;
  grid-area: main;
  align-items: baseline;
  gap: 12px;
}

.attention-name {
  min-width: 0;
  max-width: min(220px, 45%);
  flex: 0 1 auto;
  overflow: hidden;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 500;
  line-height: 20px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.attention-detail {
  min-width: 0;
  flex: 1 1 0;
  overflow: hidden;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 20px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.attention-action {
  display: inline-flex;
  grid-area: action;
  align-items: center;
  justify-self: end;
  gap: 2px;
  color: var(--brand-link);
  font-size: var(--font-size-body);
  line-height: 20px;
  white-space: nowrap;
}

.attention-row:hover .attention-action {
  text-decoration: underline;
}

@media (width < 768px) {
  .attention-row {
    min-height: 44px;
    grid-template-columns: 8px minmax(0, 1fr) auto;
    padding-block: 8px;
  }

  .attention-main {
    flex-direction: column;
    align-items: flex-start;
    gap: 2px;
  }

  .attention-name {
    max-width: 100%;
  }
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
