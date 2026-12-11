<script setup lang="ts">
import { useId } from "vue";

defineProps<{
  title?: string;
  description?: string;
  level?: 2 | 3;
  /** The title can take programmatic focus, e.g. when a wizard step opens. */
  focusableTitle?: boolean;
}>();

const headingId = useId();
</script>

<template>
  <section class="page-section" :aria-labelledby="title ? headingId : undefined">
    <header v-if="title || description || $slots.actions" class="page-section-header">
      <div class="page-section-heading">
        <component
          :is="`h${level ?? 2}`"
          v-if="title"
          :id="headingId"
          class="page-section-title"
          :tabindex="focusableTitle ? -1 : undefined"
        >
          {{ title }}
        </component>
        <p v-if="description" class="page-section-description">{{ description }}</p>
      </div>
      <div v-if="$slots.actions" class="page-section-actions">
        <slot name="actions" />
      </div>
    </header>
    <slot />
  </section>
</template>

<style scoped>
.page-section {
  min-width: 0;
}

.page-section + .page-section {
  margin-top: 24px;
  padding-top: 24px;
  border-top: 1px solid var(--stroke-default);
}

/* The heading keeps at least 10rem; actions that do not fit beside it wrap onto their own line. */
.page-section-header {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px 16px;
  margin-bottom: 12px;
}

.page-section-heading {
  flex: 1 1 10rem;
  min-width: 0;
}

.page-section-title {
  margin: 0;
  color: var(--ink-primary);
  font-size: var(--font-size-section);
  font-weight: 600;
  line-height: 1.35;
  text-wrap: balance;
}

.page-section-description {
  margin: 4px 0 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
  text-wrap: pretty;
}

.page-section-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  font-size: var(--font-size-support);
}

.page-section-actions :deep(.ep-button + .ep-button) {
  margin-inline-start: 0;
}
</style>
