<route lang="yaml">
meta:
  activeMenu: /subjects
</route>

<script setup lang="ts">
import { computed, nextTick, ref } from "vue";
import { LoaderCircle, MessageSquareText } from "@lucide/vue";
import { useEventBus } from "@vueuse/core";
import { useQueryClient } from "@tanstack/vue-query";
import { useRoute } from "vue-router";
import { toast } from "vue-sonner";
import { useI18n } from "vue-i18n";
import { normalizeError, notifyError } from "~/api/http";
import { subjectKeys, workbenchKeys } from "~/api/query-keys";
import { runSubjectValidations } from "~/api/validation-case";
import type { SectionNavItem } from "~/components/common/SectionNav.vue";
import WorkspaceShell from "~/components/common/WorkspaceShell.vue";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { assistantWorkspaceChange } from "~/composables/useAssistantDock";
import { useRecordVisit } from "~/composables/useRecentVisits";
import {
  summarizeValidations,
  useSubjectDetail,
  useSubjectValidations,
} from "~/composables/useSubjectWorkbench";
import { useDetailTabs, workspaceListLocation } from "~/composables/useWorkspaceRoute";
import { useAuthStore } from "~/stores/auth";

const SURFACE_TABS = [
  "overview",
  "metrics",
  "concepts",
  "dictionary",
  "impact",
  "members",
  "settings",
];

const { t } = useI18n();
const route = useRoute("/subjects/[id]");
const queryClient = useQueryClient();
const auth = useAuthStore();
const subjectId = computed(() => route.params.id);

const detail = useSubjectDetail(subjectId);
const inaccessible = computed(
  () => detail.isError.value && [401, 403, 404].includes(normalizeError(detail.error.value).status),
);
const subject = computed(() => (inaccessible.value ? undefined : detail.data.value));
const subjectReady = computed(() => Boolean(subject.value));
const validationEditable = computed(() => auth.isAdmin);
const validations = useSubjectValidations(
  subjectId,
  computed(() => subjectReady.value && validationEditable.value),
);
useRecordVisit("subject", subjectId, () => subject.value?.name);

const refresh = () =>
  queryClient.invalidateQueries({ queryKey: subjectKeys.subject(subjectId.value) });
useEventBus(assistantWorkspaceChange).on(refresh);

// /subjects/:id is the overview; every other section is its own path segment.
const { tab: segment, section } = useDetailTabs("/subjects", { indexTab: "overview" });
const validationVariant = computed(() =>
  ["overview", "impact"].includes(segment.value) ? "default" : "outline",
);

// Regular users read the five subject assets; the remaining sections are administrator pages.
const sections = computed<SectionNavItem[]>(() => {
  const base = [
    section("overview", t("subjectWorkspace.tabs.overview")),
    section("tables", t("subjectWorkspace.assets.tables")),
    section("metrics", t("subjectWorkspace.assets.metrics")),
    section("terms", t("subjectWorkspace.assets.terms")),
    section("concepts", t("subjectWorkspace.assets.concepts")),
  ];
  if (!auth.isAdmin) return base;
  return [
    ...base,
    section("dictionary", t("subjectWorkspace.assets.dictionary")),
    section("relations", t("subjectWorkspace.tabs.relations")),
    section("validation", t("subjectWorkspace.tabs.validation")),
    section("impact", t("subjectWorkspace.tabs.impact")),
    section("members", t("subjectWorkspace.tabs.members")),
    section("settings", t("subjectWorkspace.tabs.settings")),
  ];
});

const listLocation = computed(() => workspaceListLocation("/subjects", route.query));
const breadcrumbs = computed(() => [
  {
    label: auth.isAdmin ? t("subject.title") : t("subject.regularTitle"),
    to: listLocation.value,
  },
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
    toast[failed ? "warning" : "success"](
      t("subjectWorkspace.runSummary", {
        total: summary.total,
        pass: summary.pass,
        fail: failed,
      }),
    );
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
  <WorkspaceShell ref="workspace" :ready="Boolean(subject)" content-class="detail-page-content">
    <template #header>
      <DetailPageShell
        :breadcrumbs="breadcrumbs"
        :title="subject?.name ?? t('subjectWorkspace.detail.title')"
        focusable-title
      >
        <template
          v-if="subject && ((validationEditable && segment !== 'validation') || !auth.isAdmin)"
          #actions
        >
          <Button
            v-if="validationEditable && segment !== 'validation'"
            type="button"
            :variant="validationVariant"
            :disabled="running || !validationSummary?.enabled"
            @click="runValidations"
          >
            <LoaderCircle v-if="running" class="motion-safe:animate-spin" aria-hidden="true" />
            {{ t("subjectWorkspace.runValidation") }}
          </Button>
          <Button v-else-if="subject && !auth.isAdmin" as-child>
            <RouterLink :to="{ path: '/chat', query: { subject: subjectId } }">
              <MessageSquareText :size="16" :stroke-width="1.75" aria-hidden="true" />
              {{ t("workbench.member.start") }}
            </RouterLink>
          </Button>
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
        :items="sections"
        :active="segment"
        :label="t('subjectWorkspace.sectionsLabel')"
      />
    </template>
    <!-- List sections sit in a panel on phones; the others bring their own surfaces. -->
    <div
      data-section-workspace-view
      :class="[
        SURFACE_TABS.includes(segment) || (segment === 'terms' && route.query.term !== undefined)
          ? 'surface-tab'
          : 'scope-panel',
        { 'fill-section': ['impact', 'concepts', 'validation', 'members'].includes(segment) },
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
