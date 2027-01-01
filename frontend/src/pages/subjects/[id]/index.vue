<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { ChevronRight, MessageSquareText } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { subjectQuestionLink } from "~/components/subject/subjectQuestion";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import {
  summarizeValidations,
  useSubjectOverview,
  useSubjectDetail,
  useSubjectServices,
  useSubjectValidations,
} from "~/composables/useSubjectWorkbench";
import { useAuthStore } from "~/stores/auth";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string }>();

const { t } = useI18n();
const route = useRoute();
const auth = useAuthStore();
const admin = computed(() => auth.isAdmin);
// The workspace page already loads these; the overview reads the same cached queries.
const detail = useSubjectDetail(() => props.subjectId);
const subject = computed(() => detail.data.value);
const overview = useSubjectOverview(
  () => props.subjectId,
  () => !admin.value,
);
const counts = computed(() => overview.data.value?.counts);
const validations = useSubjectValidations(() => props.subjectId, admin);
const services = useSubjectServices(() => props.subjectId, admin);

const sectionTo = (tab: string) => ({
  path: `/subjects/${encodeURIComponent(props.subjectId)}/${tab}`,
  query: route.query,
});

const assetStats = computed(() => [
  { key: "tables", label: t("subjectWorkspace.assets.tables"), value: counts.value?.tables },
  {
    key: "metrics",
    label: t("subjectWorkspace.assets.metrics"),
    value: counts.value?.metrics,
  },
  { key: "terms", label: t("subjectWorkspace.assets.terms"), value: counts.value?.terms },
  {
    key: "concepts",
    label: t("subjectWorkspace.assets.concepts"),
    value: counts.value?.concepts,
  },
]);

const examples = computed(() => {
  const data = overview.data.value;
  if (!data || admin.value || overview.isError.value) return [];
  return [
    {
      kind: "metric" as const,
      title: t("subjectWorkspace.overview.metricExamples"),
      tab: "metrics",
      items: data.metrics,
      action: t("subjectWorkspace.overview.askMetric"),
    },
    {
      kind: "term" as const,
      title: t("subjectWorkspace.overview.termExamples"),
      tab: "terms",
      items: data.terms,
      action: t("subjectWorkspace.overview.askTerm"),
    },
  ].filter((group) => group.items.length);
});

const summary = computed(() =>
  validations.data.value ? summarizeValidations(validations.data.value) : null,
);

const validationFacts = computed<InfoListItem[]>(() => [
  {
    key: "enabled",
    label: t("subjectWorkspace.overview.validationEnabled"),
    value: summary.value?.enabled,
  },
  {
    key: "checked",
    label: t("subjectWorkspace.overview.validationChecked"),
    value: summary.value?.checked,
  },
  {
    key: "passed",
    label: t("subjectWorkspace.overview.validationPassed"),
    value: summary.value?.passed,
  },
  {
    key: "stale",
    label: t("subjectWorkspace.overview.validationStale"),
    value: summary.value?.stale,
  },
  {
    key: "pending",
    label: t("subjectWorkspace.overview.validationPending"),
    value: summary.value?.pending,
  },
]);
</script>

<template>
  <WorkspaceColumns :columns="['minmax(0, 1fr)', 'minmax(0, 1fr)']" :collapse="640" gap="16">
    <p
      v-if="subject?.description"
      data-span="full"
      class="m-0 max-w-[72em] text-body leading-[1.55] text-[var(--ink-secondary)] [overflow-wrap:anywhere]"
    >
      {{ subject.description }}
    </p>
    <WorkSurface
      :title="t(admin ? 'subjectWorkspace.tabs.assets' : 'subjectWorkspace.overview.contents')"
      :data-span="admin ? undefined : 'full'"
      class="asset-surface self-stretch"
    >
      <div
        v-if="overview.isError.value"
        class="flex items-center justify-between gap-2"
        role="status"
      >
        <span class="text-sm text-text-secondary">{{ t("common.loadFailed") }}</span>
        <Button
          size="sm"
          variant="outline"
          :disabled="overview.isFetching.value"
          @click="overview.refetch()"
        >
          {{ t("common.refresh") }}
        </Button>
      </div>
      <div v-else-if="overview.isPending.value" class="asset-stats" aria-busy="true">
        <Skeleton v-for="stat in assetStats" :key="stat.key" class="h-19" />
      </div>
      <div v-else class="asset-stats">
        <RouterLink
          v-for="stat in assetStats"
          :key="stat.key"
          :to="sectionTo(stat.key)"
          class="asset-stat"
        >
          <span class="asset-stat-value">{{ stat.value ?? "–" }}</span>
          <span class="asset-stat-label">{{ stat.label }}</span>
        </RouterLink>
      </div>
    </WorkSurface>

    <WorkSurface
      v-for="group in examples"
      :key="group.kind"
      :title="group.title"
      :data-span="examples.length === 1 ? 'full' : undefined"
    >
      <template #actions>
        <RouterLink
          :to="sectionTo(group.tab)"
          class="surface-link"
          :aria-label="t('subjectWorkspace.overview.viewGroup', { name: group.title })"
        >
          {{ t("subjectWorkspace.overview.viewAll") }}
          <ChevronRight :size="16" :stroke-width="1.75" aria-hidden="true" />
        </RouterLink>
      </template>
      <ul class="divide-y divide-[var(--stroke-default)]">
        <li v-for="item in group.items" :key="item.id">
          <RouterLink
            :to="subjectQuestionLink(subjectId, group.kind, item.id)"
            class="flex min-h-11 min-w-0 items-center gap-3 rounded-lg px-2 py-2.5 hover:bg-[var(--surface-subtle)] focus-visible:outline-2 focus-visible:outline-ring"
            :aria-label="t('subjectWorkspace.overview.askAbout', { name: item.name })"
          >
            <span class="grid min-w-0 flex-1 gap-1">
              <span class="truncate text-sm font-medium text-text-primary" :title="item.name">{{
                item.name
              }}</span>
              <span
                v-if="item.description"
                class="truncate text-xs text-text-secondary"
                :title="item.description"
                >{{ item.description }}</span
              >
            </span>
            <span class="inline-flex shrink-0 items-center gap-1.5 text-sm text-brand-link">
              <MessageSquareText :size="14" :stroke-width="1.75" aria-hidden="true" />{{
                group.action
              }}
            </span>
          </RouterLink>
        </li>
      </ul>
    </WorkSurface>

    <WorkSurface v-if="admin" :title="t('subjectWorkspace.tabs.validation')" class="self-stretch">
      <template #actions>
        <RouterLink :to="sectionTo('validation')" class="surface-link">
          {{ t("subjectWorkspace.overview.viewAll") }}
          <ChevronRight :size="15" :stroke-width="1.75" aria-hidden="true" />
        </RouterLink>
      </template>
      <div v-if="validations.isPending.value" v-loading="true" class="surface-placeholder" />
      <p v-else-if="validations.isError.value" class="surface-empty">
        {{ t("common.loadFailed") }}
      </p>
      <p v-else-if="!summary?.enabled" class="surface-empty">
        {{ t("subjectWorkspace.facts.validationEmpty") }}
      </p>
      <InfoList v-else :items="validationFacts" layout="inline" />
    </WorkSurface>

    <WorkSurface v-if="admin" :title="t('subjectWorkspace.impact.servicesTitle')" data-span="full">
      <template #actions>
        <RouterLink :to="sectionTo('impact')" class="surface-link">
          {{ t("subjectWorkspace.tabs.impact") }}
          <ChevronRight :size="15" :stroke-width="1.75" aria-hidden="true" />
        </RouterLink>
      </template>
      <div v-if="services.isPending.value" v-loading="true" class="surface-placeholder" />
      <p v-else-if="services.isError.value" class="surface-empty">{{ t("common.loadFailed") }}</p>
      <ul v-else-if="services.data.value?.length" class="service-list">
        <li v-for="entry in services.data.value" :key="entry.service.id">
          <RouterLink
            :to="`/mcp-services/${encodeURIComponent(entry.service.id)}`"
            :title="entry.service.name"
          >
            {{ entry.service.name }}
          </RouterLink>
        </li>
      </ul>
      <p v-else class="surface-empty">{{ t("subjectWorkspace.impact.servicesEmpty") }}</p>
    </WorkSurface>
  </WorkspaceColumns>
</template>

<style scoped>
.asset-surface {
  container-type: inline-size;
}

.asset-stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}

@container (width < 340px) {
  .asset-stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.asset-stat {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 4px;
  padding: 12px 14px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  text-decoration: none;
  transition:
    border-color var(--xiaoai-motion),
    background-color var(--xiaoai-motion),
    color var(--xiaoai-motion);
}

.asset-stat:hover,
.asset-stat:focus-visible {
  border-color: var(--selection-border);
  background: var(--brand-soft);
  color: var(--brand-link);
}

.asset-stat:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.asset-stat-value {
  color: var(--ink-heading);
  font-size: var(--font-size-page);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
  line-height: 1.2;
  transition: color var(--xiaoai-motion);
}

.asset-stat:hover .asset-stat-value,
.asset-stat:focus-visible .asset-stat-value {
  color: var(--brand-link);
}

.asset-stat-label {
  font-size: var(--font-size-support);
  overflow-wrap: anywhere;
}

.service-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.service-list li {
  display: flex;
  min-width: 0;
  min-height: var(--table-row-min);
  align-items: center;
  padding-inline: 8px;
  border-radius: var(--radius-control);
  transition: background-color var(--xiaoai-motion);
}

.service-list li:hover {
  background: var(--surface-subtle);
}

.service-list li + li {
  border-top: 1px solid var(--stroke-default);
}

.service-list a {
  overflow: hidden;
  color: var(--brand-link);
  font-size: var(--font-size-body);
  text-decoration: none;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.service-list a:hover {
  text-decoration: underline;
}
</style>
