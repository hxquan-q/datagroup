<route lang="yaml">
meta:
  activeMenu: /subjects
</route>

<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import { PanelLeftClose, PanelLeftOpen } from "@lucide/vue";
import { useEventBus, useMediaQuery } from "@vueuse/core";
import { useQueryClient } from "@tanstack/vue-query";
import { useRoute } from "vue-router";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { normalizeError, notifyError } from "~/api/http";
import { subjectKeys, workbenchKeys } from "~/api/query-keys";
import { runSubjectValidations } from "~/api/validation-case";
import type { HeaderFact } from "~/components/common/HeaderFacts.vue";
import type { SectionNavGroup } from "~/components/common/SectionNav.vue";
import WorkspaceShell from "~/components/common/WorkspaceShell.vue";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { assistantWorkspaceChange } from "~/composables/useAssistantDock";
import { useRecordVisit } from "~/composables/useRecentVisits";
import {
  summarizeValidations,
  useSubjectCounts,
  useSubjectDetail,
  useSubjectEditAccess,
  useSubjectServices,
  useSubjectValidations,
} from "~/composables/useSubjectWorkbench";
import { useDetailTabs, workspaceListLocation } from "~/composables/useWorkspaceRoute";

const SURFACE_TABS = ["overview", "metrics", "concepts", "dictionary", "impact", "settings"];

const { t } = useI18n();
const route = useRoute("/subjects/[id]");
const queryClient = useQueryClient();
const subjectId = computed(() => route.params.id);

const detail = useSubjectDetail(subjectId);
const inaccessible = computed(
  () => detail.isError.value && [401, 403, 404].includes(normalizeError(detail.error.value).status),
);
const subject = computed(() => (inaccessible.value ? undefined : detail.data.value));
const subjectReady = computed(() => Boolean(subject.value));
const counts = useSubjectCounts(subjectId, subjectReady);
const validations = useSubjectValidations(subjectId, subjectReady);
const { editable: validationEditable } = useSubjectEditAccess(subjectId, subjectReady);
const services = useSubjectServices(subjectId, subjectReady);
useRecordVisit("subject", subjectId, () => subject.value?.name);

const refresh = () =>
  queryClient.invalidateQueries({ queryKey: subjectKeys.subject(subjectId.value) });
useEventBus(assistantWorkspaceChange).on(refresh);

// /subjects/:id is the overview; every other section is its own path segment.
const { tab: segment, section } = useDetailTabs("/subjects", { indexTab: "overview" });
const isMetrics = computed(() => segment.value === "metrics");
const desktop = useMediaQuery("(width >= 768px)");
const navCollapsed = ref(false);
const navToggleLabel = computed(() =>
  t(navCollapsed.value ? "subjectWorkspace.expandNav" : "subjectWorkspace.collapseNav"),
);
watch([subjectId, segment], () => {
  navCollapsed.value = false;
});

const sections = computed<SectionNavGroup[]>(() => [
  { key: "overview", items: [section("overview", t("subjectWorkspace.tabs.overview"))] },
  {
    key: "assets",
    label: t("subjectWorkspace.tabs.assets"),
    items: [
      section("tables", t("subjectWorkspace.assets.tables"), counts.data.value?.tables),
      section("metrics", t("subjectWorkspace.assets.metrics"), counts.data.value?.metrics),
      section("terms", t("subjectWorkspace.assets.terms"), counts.data.value?.terms),
      section("concepts", t("subjectWorkspace.assets.concepts"), counts.data.value?.concepts),
      section("dictionary", t("subjectWorkspace.assets.dictionary")),
    ],
  },
  {
    key: "modeling",
    label: t("subjectWorkspace.groups.modeling"),
    items: [
      section("relations", t("subjectWorkspace.tabs.relations")),
      section("validation", t("subjectWorkspace.tabs.validation")),
    ],
  },
  {
    key: "release",
    label: t("subjectWorkspace.groups.release"),
    items: [
      section("impact", t("subjectWorkspace.tabs.impact")),
      section("settings", t("subjectWorkspace.tabs.settings")),
    ],
  },
]);

const listLocation = computed(() => workspaceListLocation("/subjects", route.query));
const breadcrumbs = computed(() => [
  { label: t("subject.title"), to: listLocation.value },
  { label: subject.value?.name ?? t("subjectWorkspace.detail.title") },
]);
const workspace = ref<InstanceType<typeof WorkspaceShell>>();

async function retryDetail(event: MouseEvent) {
  const trigger = event.currentTarget;
  const fromKeyboard = event.detail === 0;
  const id = subjectId.value;
  const result = await detail.refetch();
  if (!fromKeyboard || result.isError || subjectId.value !== id) return;
  await nextTick();
  if (document.activeElement === trigger || document.activeElement === document.body) {
    workspace.value?.focusHeading();
  }
}

const validationSummary = computed(() =>
  validations.data.value
    ? summarizeValidations(
        validations.data.value.filter((item) => item.subject_id === subjectId.value),
      )
    : null,
);

const headerFacts = computed<HeaderFact[]>(() => {
  const referencing = services.data.value;
  const pending = referencing?.filter((entry) => entry.changes > 0).length ?? 0;
  const summary = validationSummary.value;
  let validationText = "–";
  if (summary) {
    if (summary.checked) {
      validationText = t("subjectWorkspace.facts.validationPassed", {
        passed: summary.passed,
        checked: summary.checked,
      });
      if (summary.stale) {
        validationText += ` · ${t("subjectWorkspace.facts.validationStale", { count: summary.stale })}`;
      }
      if (summary.pending) {
        validationText += ` · ${t("subjectWorkspace.facts.validationPending", { count: summary.pending })}`;
      }
    } else if (summary.pending) {
      validationText = t("subjectWorkspace.facts.validationNotRun");
    } else if (!summary.enabled) {
      validationText = t("subjectWorkspace.facts.validationEmpty");
    }
  }
  return [
    {
      key: "datasource",
      label: t("subjectWorkspace.facts.datasource"),
      value: subject.value?.datasource_name || subject.value?.datasource_id || "–",
    },
    {
      key: "services",
      label: t("subjectWorkspace.facts.services"),
      value: referencing ? referencing.length : "–",
    },
    {
      key: "pending",
      label: t("subjectWorkspace.facts.pending"),
      value: referencing
        ? pending
          ? t("subjectWorkspace.facts.pendingServices", { count: pending })
          : t("subjectWorkspace.facts.pendingNone")
        : "–",
    },
    { key: "validation", label: t("subjectWorkspace.facts.validation"), value: validationText },
  ];
});

const running = ref(false);
// Remounts the validation tab after a run so its list shows the new results.
const runCount = ref(0);

async function runValidations() {
  if (!validationEditable.value || !validationSummary.value?.enabled || running.value) return;
  const subject = subjectId.value;
  running.value = true;
  try {
    const summary = await runSubjectValidations(subject);
    const failed = summary.fail + summary.error;
    ElMessage({
      type: failed ? "warning" : "success",
      message: t("subjectWorkspace.runSummary", {
        total: summary.total,
        pass: summary.pass,
        fail: failed,
      }),
    });
    runCount.value += 1;
    await Promise.all([refresh(), queryClient.invalidateQueries({ queryKey: workbenchKeys.all })]);
  } catch (error) {
    notifyError(error, t("subjectWorkspace.runFailed"));
  } finally {
    running.value = false;
  }
}
</script>

<template>
  <WorkspaceShell
    ref="workspace"
    :ready="Boolean(subject)"
    :navigation-collapsed="navCollapsed"
    content-class="detail-page-content pb-2"
  >
    <template #header>
      <DetailPageShell
        :breadcrumbs="breadcrumbs"
        :title="subject?.name ?? t('subjectWorkspace.detail.title')"
        :description="subject?.description || undefined"
        focusable-title
      >
        <template v-if="subject && isMetrics && desktop" #badges>
          <Button
            type="button"
            variant="ghost"
            size="icon"
            :title="navToggleLabel"
            :aria-label="navToggleLabel"
            :aria-expanded="!navCollapsed"
            aria-controls="subject-navigation"
            @click="navCollapsed = !navCollapsed"
          >
            <PanelLeftOpen v-if="navCollapsed" :stroke-width="1.75" aria-hidden="true" />
            <PanelLeftClose v-else :stroke-width="1.75" aria-hidden="true" />
          </Button>
        </template>
        <template v-if="subject" #meta>
          <HeaderFacts :items="headerFacts" />
        </template>
        <template v-if="subject && validationEditable" #actions>
          <el-button
            :type="isMetrics ? 'default' : 'primary'"
            round
            :loading="running"
            :disabled="!validationSummary?.enabled"
            @click="runValidations"
          >
            {{ t("subjectWorkspace.runValidation") }}
          </el-button>
        </template>
      </DetailPageShell>
    </template>
    <template #state>
      <WorkSurface
        v-if="!subject && !detail.isError.value"
        as="div"
        role="status"
        :aria-label="t('subjectWorkspace.detail.loading')"
      >
        <Skeleton class="h-4 w-32 motion-reduce:animate-none" aria-hidden="true" />
        <Skeleton class="h-4 w-full max-w-84 motion-reduce:animate-none" aria-hidden="true" />
        <Skeleton class="h-4 w-2/3 max-w-56 motion-reduce:animate-none" aria-hidden="true" />
      </WorkSurface>
      <WorkSurface v-else-if="!subject" as="div">
        <CollectionFeedback
          kind="error"
          announce
          :title="
            t(
              inaccessible
                ? 'subjectWorkspace.detail.unavailable'
                : 'subjectWorkspace.detail.failed',
            )
          "
          :description="
            t(
              inaccessible
                ? 'subjectWorkspace.detail.unavailableHint'
                : 'subjectWorkspace.detail.failedHint',
            )
          "
        >
          <div class="flex flex-wrap items-center justify-center gap-2">
            <Button
              v-if="!inaccessible"
              type="button"
              variant="outline"
              :disabled="detail.isFetching.value"
              @click="retryDetail"
            >
              {{ t("subjectWorkspace.detail.retry") }}
            </Button>
            <Button as-child variant="ghost">
              <RouterLink :to="listLocation">{{ t("subjectWorkspace.detail.back") }}</RouterLink>
            </Button>
          </div>
        </CollectionFeedback>
      </WorkSurface>
    </template>
    <template #navigation>
      <SectionNav
        :id="isMetrics && desktop ? 'subject-navigation' : undefined"
        :groups="sections"
        :active="segment"
        :label="t('subjectWorkspace.sectionsLabel')"
      />
    </template>
    <!-- List sections sit in a panel on phones; the others bring their own surfaces. -->
    <div
      data-section-workspace-view
      :class="[
        SURFACE_TABS.includes(segment) ? 'surface-tab' : 'scope-panel',
        { 'fill-section': ['impact', 'concepts', 'validation'].includes(segment) },
      ]"
    >
      <RouterView v-slot="{ Component }">
        <component
          :is="Component"
          :key="segment === 'validation' ? `validation-${runCount}` : segment"
          :subject-id="subjectId"
          :datasource-id="subject?.datasource_id"
          @refresh="refresh"
        />
      </RouterView>
    </div>
  </WorkspaceShell>
</template>

<style scoped>
.surface-tab {
  display: flex;
  flex-direction: column;
}

@media (width >= 768px) {
  .fill-section {
    display: flex;
    flex-direction: column;
    min-block-size: 100%;
  }
  .fill-section > :first-child {
    flex: 1 0 auto;
    min-inline-size: 0;
  }
  .fill-section:has(.quality-workspace) {
    block-size: 100%;
  }
  .fill-section:has(.quality-workspace) > :first-child {
    flex: 1 1 auto;
    min-block-size: 0;
  }
}

.fill-section:has(> .concepts-relations-view) {
  block-size: 100%;
}

.fill-section > .concepts-relations-view {
  flex: 1 1 0;
  min-block-size: 0;
}

@media (width < 768px) {
  .scope-panel {
    padding: 20px;
    border: 1px solid var(--xiaoai-surface-border);
    border-radius: var(--xiaoai-surface-radius);
    background: var(--ep-bg-color);
  }
}
</style>
