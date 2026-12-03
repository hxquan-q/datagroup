<script setup lang="ts">
import { useId } from "vue";

defineProps<{ title?: string; description?: string; level?: 2 | 3 }>();

const headingId = useId();
</script>

<template>
  <section class="page-section" :aria-labelledby="title ? headingId : undefined">
    <header v-if="title || $slots.actions" class="page-section-header">
      <div class="min-w-0">
        <component :is="`h${level ?? 2}`" v-if="title" :id="headingId" class="page-section-title">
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
  margin-top: 20px;
  padding-top: 20px;
  border-top: 1px solid var(--ep-border-color-lighter);
}

.page-section-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px 16px;
  margin-bottom: 12px;
}

.page-section-title {
  margin: 0;
  color: var(--ep-text-color-primary);
  font-size: var(--font-size-section);
  font-weight: 600;
  line-height: 1.4;
}

.page-section-description {
  margin: 2px 0 0;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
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
