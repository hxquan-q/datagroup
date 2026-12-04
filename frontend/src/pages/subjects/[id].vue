<route lang="yaml">
meta:
  activeMenu: /subjects
</route>

<script setup lang="ts">
import { computed, ref } from "vue";
import { useEventBus } from "@vueuse/core";
import { useQueryClient } from "@tanstack/vue-query";
import { useRoute } from "vue-router";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { notifyError } from "~/api/http";
import { subjectKeys, workbenchKeys } from "~/api/query-keys";
import { runSubjectValidations } from "~/api/validation-case";
import type { HeaderFact } from "~/components/common/HeaderFacts.vue";
import { assistantWorkspaceChange } from "~/composables/useAssistantDock";
import { useRecordVisit } from "~/composables/useRecentVisits";
import {
  summarizeValidations,
  useSubjectCounts,
  useSubjectDetail,
  useSubjectServices,
  useSubjectValidations,
} from "~/composables/useSubjectWorkbench";
import { useDetailTabs, workspaceListLocation } from "~/composables/useWorkspaceRoute";

const ASSET_TABS = ["tables", "metrics", "terms", "concepts", "dictionary"];
const SURFACE_TABS = ["metrics", "impact", "settings"];

const { t } = useI18n();
const route = useRoute("/subjects/[id]");
const queryClient = useQueryClient();
const subjectId = computed(() => route.params.id);

const detail = useSubjectDetail(subjectId);
const counts = useSubjectCounts(subjectId);
const validations = useSubjectValidations(subjectId);
const services = useSubjectServices(subjectId);
const subject = computed(() => detail.data.value);
useRecordVisit("subject", subjectId, () => subject.value?.name);

const refresh = () =>
  queryClient.invalidateQueries({ queryKey: subjectKeys.subject(subjectId.value) });
useEventBus(assistantWorkspaceChange).on(refresh);

// /subjects/:id redirects to the metrics tab, so every tab here maps to its own path segment.
const segment = useDetailTabs("/subjects");
const activeTab = computed({
  get: () => (ASSET_TABS.includes(segment.value) ? "assets" : segment.value),
  set: (value: string) => {
    segment.value = value === "assets" ? "metrics" : value;
  },
});

const tabs = computed(() => [
  { key: "assets", label: t("subjectWorkspace.tabs.assets") },
  { key: "relations", label: t("subjectWorkspace.tabs.relations") },
  { key: "validation", label: t("subjectWorkspace.tabs.validation") },
  { key: "impact", label: t("subjectWorkspace.tabs.impact") },
  { key: "settings", label: t("subjectWorkspace.tabs.settings") },
]);

const assetTabs = computed(() => [
  { key: "tables", label: t("subjectWorkspace.assets.tables"), badge: counts.data.value?.tables },
  {
    key: "metrics",
    label: t("subjectWorkspace.assets.metrics"),
    badge: counts.data.value?.metrics,
  },
  { key: "terms", label: t("subjectWorkspace.assets.terms"), badge: counts.data.value?.terms },
  { key: "concepts", label: t("subjectWorkspace.assets.concepts") },
  { key: "dictionary", label: t("subjectWorkspace.assets.dictionary") },
]);

const breadcrumbs = computed(() => [
  { label: t("subject.title"), to: workspaceListLocation("/subjects", route.query) },
  { label: subject.value?.name || subjectId.value },
]);

const validationSummary = computed(() =>
  validations.data.value ? summarizeValidations(validations.data.value) : null,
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
    } else {
      validationText = summary.enabled
        ? t("subjectWorkspace.facts.validationNotRun")
        : t("subjectWorkspace.facts.validationEmpty");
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
  running.value = true;
  try {
    const summary = await runSubjectValidations(subjectId.value);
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
  <div
    v-loading="detail.isPending.value"
    class="subject-workspace flex min-h-0 flex-1 flex-col gap-4 overflow-hidden p-5 md:gap-6 md:p-6"
  >
    <DetailPageShell
      :breadcrumbs="breadcrumbs"
      :title="subject?.name || subjectId"
      :description="subject?.description || undefined"
    >
      <template #meta>
        <HeaderFacts :items="headerFacts" />
      </template>
      <template #actions>
        <el-button
          type="primary"
          round
          :loading="running"
          :disabled="!validationSummary?.enabled"
          @click="runValidations"
        >
          {{ t("subjectWorkspace.runValidation") }}
        </el-button>
      </template>
    </DetailPageShell>

    <SegmentedTabs v-model="activeTab" :tabs="tabs" variant="page" class="shrink-0" />

    <div class="detail-page-content min-h-0 min-w-0 flex-1 overflow-y-auto pb-2">
      <div class="flex flex-col gap-4">
        <SegmentedTabs
          v-if="activeTab === 'assets'"
          v-model="segment"
          :tabs="assetTabs"
          class="asset-switch"
        />
        <!-- List tabs sit in a panel on phones; the workspace tabs bring their own surfaces. -->
        <div :class="{ 'scope-panel': !SURFACE_TABS.includes(segment) }">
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
      </div>
    </div>
  </div>
</template>

<style scoped>
.subject-workspace {
  width: min(var(--xiaoai-page-max), 100%);
  margin: 0 auto;
}

.asset-switch {
  align-self: flex-start;
  width: auto;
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
