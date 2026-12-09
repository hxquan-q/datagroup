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
import type { SectionNavGroup } from "~/components/common/SectionNav.vue";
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
const counts = useSubjectCounts(subjectId);
const validations = useSubjectValidations(subjectId);
const { editable: validationEditable } = useSubjectEditAccess(subjectId);
const services = useSubjectServices(subjectId);
const subject = computed(() => detail.data.value);
useRecordVisit("subject", subjectId, () => subject.value?.name);

const refresh = () =>
  queryClient.invalidateQueries({ queryKey: subjectKeys.subject(subjectId.value) });
useEventBus(assistantWorkspaceChange).on(refresh);

// /subjects/:id is the overview; every other section is its own path segment.
const { tab: segment, section } = useDetailTabs("/subjects", { indexTab: "overview" });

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

const breadcrumbs = computed(() => [
  { label: t("subject.title"), to: workspaceListLocation("/subjects", route.query) },
  { label: subject.value?.name || subjectId.value },
]);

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
  <div v-loading="detail.isPending.value" class="workspace-page flex-1">
    <DetailPageShell
      :breadcrumbs="breadcrumbs"
      :title="subject?.name || subjectId"
      :description="subject?.description || undefined"
    >
      <template #meta>
        <HeaderFacts :items="headerFacts" />
      </template>
      <template v-if="validationEditable" #actions>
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

    <div class="section-layout">
      <SectionNav
        :groups="sections"
        :active="segment"
        :label="t('subjectWorkspace.sectionsLabel')"
      />
      <div class="detail-page-content min-w-0 pb-2">
        <!-- List sections sit in a panel on phones; the others bring their own surfaces. -->
        <div :class="SURFACE_TABS.includes(segment) ? 'surface-tab' : 'scope-panel'">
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
.surface-tab {
  display: flex;
  flex-direction: column;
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
