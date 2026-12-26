<route lang="yaml">
meta:
  activeMenu: /datasources
  admin: true
</route>

<script setup lang="ts">
import { Check } from "@lucide/vue";
import { useQueryClient } from "@tanstack/vue-query";
import { computed, markRaw, nextTick, ref, shallowRef, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { notifyError } from "~/api/http";
import { datasourceKeys, mcpDirectoryKeys, subjectKeys, workbenchKeys } from "~/api/query-keys";
import {
  applySemanticPackage,
  isStalePreview,
  previewSemanticPackage,
  type SemanticPackage,
  type SemanticPackageApplyResult,
  type SemanticPackagePreview,
  type SemanticPackageTarget,
} from "~/api/semantic-package";
import SemanticPackageFileStep, {
  type SemanticPackageFileInfo,
} from "~/components/datasource/SemanticPackageFileStep.vue";
import SemanticPackagePreviewStep from "~/components/datasource/SemanticPackagePreviewStep.vue";
import SemanticPackageResultStep from "~/components/datasource/SemanticPackageResultStep.vue";
import SemanticPackageTargetStep from "~/components/datasource/SemanticPackageTargetStep.vue";

type Step = 1 | 2 | 3 | 4;

const { t } = useI18n();
const route = useRoute("/datasources/import");
const queryClient = useQueryClient();
const region = useTemplateRef<HTMLElement>("region");
const initialTargetId = typeof route.query.target === "string" ? route.query.target : "";

const step = ref<Step>(1);
// The package can be tens of megabytes; it is kept raw and never made deeply reactive.
const pkg = shallowRef<SemanticPackage>();
const file = ref<SemanticPackageFileInfo>();
// The chosen target, including a NEW connection's password, lives only in this page's memory.
const target = shallowRef<SemanticPackageTarget>();
const preview = shallowRef<SemanticPackagePreview>();
const result = shallowRef<SemanticPackageApplyResult>();
const previewing = ref(false);
const applying = ref(false);
const stale = ref(false);

const steps = computed(() =>
  (["file", "target", "preview", "result"] as const).map((key, index) => ({
    key,
    number: (index + 1) as Step,
    label: t(`semanticPackage.steps.${key}`),
  })),
);

const breadcrumbs = computed(() => [
  { label: t("layout.side.dataSources"), to: "/datasources" },
  { label: t("semanticPackage.import.title") },
]);

// Steps 1 and 2 stay mounted (hidden) to keep their input, so focus the visible step's title.
watch(step, async () => {
  await nextTick();
  const headings = region.value?.querySelectorAll<HTMLElement>("h2") ?? [];
  [...headings].find((heading) => heading.getClientRects().length > 0)?.focus();
});

function loadPackage(value: SemanticPackage, info: SemanticPackageFileInfo) {
  pkg.value = markRaw(value);
  file.value = info;
  target.value = undefined;
  preview.value = undefined;
  stale.value = false;
}

async function runPreview(next: SemanticPackageTarget) {
  const current = pkg.value;
  if (!current || previewing.value || applying.value) return;
  previewing.value = true;
  try {
    const plan = await previewSemanticPackage({ package: current, target: next });
    target.value = next;
    preview.value = plan;
    stale.value = false;
    step.value = 3;
  } catch (error) {
    notifyError(error, t("semanticPackage.preview.failed"));
  } finally {
    previewing.value = false;
  }
}

async function apply() {
  const current = pkg.value;
  const chosen = target.value;
  const plan = preview.value;
  if (!current || !chosen || !plan || applying.value || previewing.value || stale.value) return;
  applying.value = true;
  try {
    result.value = await applySemanticPackage({
      package: current,
      target: chosen,
      token: plan.token,
    });
    target.value = undefined;
    step.value = 4;
    void queryClient.invalidateQueries({ queryKey: datasourceKeys.all });
    void queryClient.invalidateQueries({ queryKey: subjectKeys.all });
    void queryClient.invalidateQueries({ queryKey: mcpDirectoryKeys.all });
    void queryClient.invalidateQueries({ queryKey: workbenchKeys.all });
  } catch (error) {
    if (isStalePreview(error)) stale.value = true;
    else notifyError(error, t("semanticPackage.apply.failed"));
  } finally {
    applying.value = false;
  }
}
</script>

<template>
  <ListPageShell>
    <template #heading>
      <DetailPageShell :breadcrumbs="breadcrumbs" :title="t('semanticPackage.import.title')" />
    </template>

    <ol class="import-steps" :aria-label="t('semanticPackage.import.stepsLabel')">
      <li
        v-for="item in steps"
        :key="item.key"
        :data-state="item.number < step ? 'done' : item.number === step ? 'current' : 'todo'"
        :aria-current="item.number === step ? 'step' : undefined"
      >
        <span class="import-step-index" aria-hidden="true">
          <Check v-if="item.number < step" :size="14" aria-hidden="true" />
          <template v-else>{{ item.number }}</template>
        </span>
        <span>{{ item.label }}</span>
      </li>
    </ol>

    <div ref="region" class="import-body">
      <template v-if="step < 4">
        <SemanticPackageFileStep
          v-show="step === 1"
          :pkg="pkg"
          :file="file"
          @loaded="loadPackage"
          @next="step = 2"
        />
        <SemanticPackageTargetStep
          v-if="pkg"
          v-show="step === 2"
          :source="pkg.data_source"
          :initial-target-id="initialTargetId"
          :previewing="previewing"
          @back="step = 1"
          @submit="runPreview"
        />
      </template>
      <SemanticPackagePreviewStep
        v-if="step === 3 && preview"
        :preview="preview"
        :applying="applying"
        :previewing="previewing"
        :stale="stale"
        @back="step = 2"
        @apply="apply"
        @repreview="target && runPreview(target)"
      />
      <SemanticPackageResultStep
        v-if="step === 4 && result"
        :result="result"
        :target-name="preview?.target.name ?? ''"
      />
    </div>
  </ListPageShell>
</template>

<style scoped>
.import-steps {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 20px;
  margin: 0;
  padding: 10px 16px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-card);
  background: var(--surface-default);
  box-shadow: var(--shadow-card);
  list-style: none;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
}

.import-steps li {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.import-step-index {
  display: inline-flex;
  width: 22px;
  height: 22px;
  flex: none;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--stroke-strong);
  border-radius: var(--radius-pill);
  font-size: var(--font-size-support);
  font-variant-numeric: tabular-nums;
}

.import-steps li[data-state="current"] {
  color: var(--brand-link);
  font-weight: 600;
}

.import-steps li[data-state="current"] .import-step-index {
  border-color: var(--brand-primary);
  background: var(--brand-primary);
  color: var(--brand-on-primary);
}

.import-steps li[data-state="done"] {
  color: var(--ink-primary);
}

.import-steps li[data-state="done"] .import-step-index {
  border-color: var(--selection-border);
  background: var(--brand-soft);
  color: var(--brand-link);
}

.import-body {
  display: flex;
  min-width: 0;
  max-width: 64rem;
  flex-direction: column;
}

.import-body :deep(h2[tabindex="-1"]:focus) {
  outline: none;
}
</style>
