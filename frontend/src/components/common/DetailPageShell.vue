<script setup lang="ts">
import { inject, nextTick, onBeforeUnmount, ref, useId, watch, watchEffect } from "vue";
import { useI18n } from "vue-i18n";
import { useResizeObserver } from "@vueuse/core";
import { workspaceBreadcrumbs, type WorkspaceBreadcrumb } from "~/composables/workspaceBreadcrumbs";

export type DetailBreadcrumbItem = WorkspaceBreadcrumb;

const props = defineProps<{
  breadcrumbs: DetailBreadcrumbItem[];
  title?: string;
  description?: string;
  focusableTitle?: boolean;
}>();

const headerBreadcrumbs = inject(workspaceBreadcrumbs);
watchEffect(() => {
  if (headerBreadcrumbs) headerBreadcrumbs.value = props.breadcrumbs;
});
onBeforeUnmount(() => {
  if (headerBreadcrumbs?.value === props.breadcrumbs) headerBreadcrumbs.value = [];
});

/** The description starts collapsed; a show more/less toggle appears when the collapsed text overflows. */
const { t } = useI18n();
const descriptionId = useId();
const descriptionText = ref<HTMLElement>();
const descriptionExpanded = ref(false);
const descriptionClipped = ref(false);
function measureDescription() {
  const el = descriptionText.value;
  if (el && !descriptionExpanded.value)
    descriptionClipped.value = el.scrollHeight > el.clientHeight + 1;
}
useResizeObserver(descriptionText, measureDescription);
watch(
  () => props.description,
  () => {
    descriptionExpanded.value = false;
    void nextTick(measureDescription);
  },
  { flush: "post" },
);
</script>

<template>
  <header class="detail-shell">
    <div class="detail-shell-main">
      <!-- The header shows the breadcrumbs on wider screens. -->
      <WorkspaceBreadcrumbs
        v-if="breadcrumbs.length"
        class="detail-shell-breadcrumb"
        :items="breadcrumbs"
      />

      <div v-if="title || $slots.badges" class="detail-shell-title-row">
        <h1 v-if="title" :tabindex="focusableTitle ? -1 : undefined">{{ title }}</h1>
        <slot name="badges" />
      </div>

      <div v-if="description" class="detail-shell-description">
        <p
          :id="descriptionId"
          ref="descriptionText"
          class="detail-shell-description-text"
          :class="{ 'is-clamped': !descriptionExpanded }"
        >
          {{ description }}
        </p>
        <button
          v-if="descriptionClipped || descriptionExpanded"
          type="button"
          class="detail-shell-toggle"
          :aria-expanded="descriptionExpanded"
          :aria-controls="descriptionId"
          @click="descriptionExpanded = !descriptionExpanded"
        >
          {{ t(descriptionExpanded ? "common.showLess" : "common.showMore") }}
        </button>
      </div>
      <div v-if="$slots.meta" class="detail-shell-meta">
        <slot name="meta" />
      </div>
    </div>

    <div v-if="$slots.actions" class="detail-shell-actions">
      <slot name="actions" />
    </div>
  </header>
</template>

<style scoped>
.detail-shell {
  display: flex;
  flex-shrink: 0;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: 2px 0 0;
  border: 0;
  background: transparent;
  box-shadow: none;
}

.detail-shell-main {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 8px;
}

.detail-shell-breadcrumb {
  min-width: 0;
}

@media (width >= 768px) {
  .detail-shell-breadcrumb {
    display: none;
  }
}

@media (width >= 1100px) {
  .sectioned-workspace > .detail-shell .detail-shell-main:has(.header-facts) {
    flex-flow: row wrap;
    align-items: center;
    gap: 8px 24px;

    .detail-shell-description {
      flex-basis: 100%;
      order: 1;
    }
  }
}

.detail-shell-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.detail-shell-title-row h1 {
  margin: 0;
  color: var(--ink-heading);
  font-size: var(--font-size-page);
  font-weight: 600;
  letter-spacing: -0.015em;
  line-height: 1.25;
  overflow-wrap: anywhere;
  text-wrap: balance;
}

.detail-shell-description {
  display: flex;
  min-width: 0;
  align-items: flex-end;
  gap: 8px;
}

.detail-shell-description-text {
  min-width: 0;
  max-inline-size: 72em;
  flex: 1;
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
  line-height: 1.55;
  overflow-wrap: anywhere;
  text-wrap: pretty;
}

.detail-shell-description-text.is-clamped {
  display: -webkit-box;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.detail-shell-toggle {
  flex: none;
  padding: 0;
  border: 0;
  border-radius: var(--radius-control);
  background: transparent;
  color: var(--brand-link);
  cursor: pointer;
  font-size: var(--font-size-support);
  line-height: 18px;
}

.detail-shell-toggle:hover {
  text-decoration: underline;
}

.detail-shell-toggle:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.detail-shell-meta {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 16px;
  padding-block-start: 2px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.detail-shell-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
}

.detail-shell-actions :deep(.ep-button + .ep-button) {
  margin-inline-start: 0;
}

@media (height < 30rem) {
  .sectioned-workspace .detail-shell-meta {
    display: none;
  }
}

@media (width < 768px) {
  .detail-shell {
    flex-direction: column;
    padding: 2px 0 0;
  }

  .detail-shell-main {
    width: 100%;
  }

  .detail-shell-actions {
    width: 100%;
    justify-content: flex-start;
  }

  .detail-shell-toggle {
    min-height: 40px;
    padding: 0 8px;
  }
}
</style>
