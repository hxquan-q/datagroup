<script setup lang="ts">
import { inject, onBeforeUnmount, watchEffect } from "vue";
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
        <p class="detail-shell-description-text">{{ description }}</p>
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

.detail-shell-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 10px;
}

.detail-shell-title-row h1 {
  margin: 0;
  color: var(--ink-heading);
  font-size: var(--font-size-page);
  font-weight: 600;
  letter-spacing: -0.025em;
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
}
</style>
