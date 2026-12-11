<script setup lang="ts">
import { CircleAlert, LoaderCircle } from "@lucide/vue";
import { computed, nextTick, ref, useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import { categoryLabel, type SemanticPackagePreview } from "~/api/semantic-package";
import { Button } from "~/components/ui/button";
import SemanticPackageCategoryTable from "./SemanticPackageCategoryTable.vue";
import SemanticPackageSkippedList from "./SemanticPackageSkippedList.vue";

const SKIPPED_SAMPLE = 3;

const props = defineProps<{
  preview: SemanticPackagePreview;
  applying: boolean;
  previewing: boolean;
  /** The target changed after this preview; it has to run again before applying. */
  stale: boolean;
}>();
const emit = defineEmits<{ back: []; apply: []; repreview: [] }>();

const { t, locale } = useI18n();
const details = useTemplateRef<HTMLElement>("details");
const skippedCategory = ref<string | null>(null);
const busy = computed(() => props.applying || props.previewing);

const description = computed(() =>
  t(
    props.preview.target.mode === "NEW"
      ? "semanticPackage.preview.targetNew"
      : "semanticPackage.preview.targetExisting",
    { name: props.preview.target.name },
  ),
);
const skippedTotal = computed(() =>
  props.preview.categories.reduce((total, category) => total + category.skipped, 0),
);
const skippedSample = computed(() =>
  props.preview.skipped
    .slice(0, SKIPPED_SAMPLE)
    .map((item) => `${categoryLabel(item.category, t)} ${item.key}`),
);

async function showSkipped(category: string | null) {
  skippedCategory.value = category;
  await nextTick();
  const heading = details.value?.querySelector<HTMLElement>("h3");
  heading?.scrollIntoView({ block: "start" });
  heading?.focus({ preventScroll: true });
}
</script>

<template>
  <WorkSurface
    :title="t('semanticPackage.steps.preview')"
    :description="description"
    focusable-title
  >
    <div v-if="stale" role="alert" class="package-notice">
      <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
      <span class="min-w-0 flex-1">{{ t("semanticPackage.preview.stale") }}</span>
      <Button type="button" variant="outline" size="sm" :disabled="busy" @click="emit('repreview')">
        <LoaderCircle
          v-if="previewing"
          class="animate-spin motion-reduce:animate-none"
          aria-hidden="true"
        />
        {{ t("semanticPackage.actions.repreview") }}
      </Button>
    </div>

    <ul v-if="preview.warnings.length" class="package-notice package-notice-list">
      <li v-for="warning in preview.warnings" :key="warning.code + warning.message">
        <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
        <span class="min-w-0">{{ warning.message }}</span>
      </li>
    </ul>

    <div v-if="skippedTotal > 0" class="package-notice">
      <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
      <p class="m-0 min-w-0 flex-1">
        {{
          t("semanticPackage.preview.skippedSummary", {
            count: skippedTotal.toLocaleString(locale),
          })
        }}
        <span v-if="skippedSample.length" class="font-mono text-xs">{{
          skippedSample.join(t("semanticPackage.preview.listSeparator"))
        }}</span>
        <template v-if="preview.skipped.length > SKIPPED_SAMPLE">
          {{ t("semanticPackage.preview.moreSkipped") }}</template
        >
      </p>
      <Button v-if="preview.skipped.length" type="button" variant="link" @click="showSkipped(null)">
        {{ t("semanticPackage.preview.viewSkipped") }}
      </Button>
    </div>

    <SemanticPackageCategoryTable
      :categories="preview.categories"
      :link-skipped="preview.skipped.length > 0"
      @show-skipped="showSkipped"
    />

    <ul class="package-notes">
      <li>{{ t("semanticPackage.preview.draftNote") }}</li>
      <li>{{ t("semanticPackage.preview.keepNote") }}</li>
    </ul>

    <div v-if="preview.skipped.length" ref="details">
      <SemanticPackageSkippedList
        :items="preview.skipped"
        :category="skippedCategory"
        @show-all="skippedCategory = null"
      />
    </div>

    <FormActionBar>
      <Button type="button" variant="outline" :disabled="busy" @click="emit('back')">
        {{ t("semanticPackage.actions.back") }}
      </Button>
      <Button
        type="button"
        :disabled="busy || stale"
        :aria-busy="applying || undefined"
        @click="emit('apply')"
      >
        <LoaderCircle
          v-if="applying"
          class="animate-spin motion-reduce:animate-none"
          aria-hidden="true"
        />
        {{ t("semanticPackage.actions.apply") }}
      </Button>
      <span v-if="applying" role="status" class="package-progress">
        {{ t("semanticPackage.preview.applying") }}
      </span>
    </FormActionBar>
  </WorkSurface>
</template>

<style scoped>
.package-notice {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 10px;
  margin: 0;
  padding: 10px 12px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  line-height: 1.5;
}

.package-notice > :deep(svg),
.package-notice-list :deep(svg) {
  flex-shrink: 0;
  color: var(--status-warning);
}

.package-notice-list {
  flex-direction: column;
  align-items: stretch;
  list-style: none;
}

.package-notice-list li {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}

.package-notice-list li > :deep(svg) {
  margin-top: 2px;
}

.package-notes {
  display: grid;
  gap: 4px;
  margin: 0;
  padding-inline-start: 18px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.package-progress {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
</style>
