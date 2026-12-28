<script setup lang="ts">
import type { RouteLocationRaw } from "vue-router";

defineProps<{ to: RouteLocationRaw; name: string }>();
</script>

<template>
  <article class="resource-card">
    <div class="flex min-w-0 items-center gap-2">
      <slot name="icon" />
      <h2 class="m-0 min-w-0 flex-1 text-body font-semibold">
        <RouterLink
          :to="to"
          :title="name"
          class="block whitespace-normal text-brand-link [overflow-wrap:anywhere] after:absolute after:inset-0 hover:underline"
        >
          {{ name }}
        </RouterLink>
      </h2>
      <div v-if="$slots.actions" class="relative shrink-0">
        <slot name="actions" />
      </div>
    </div>
    <slot />
  </article>
</template>

<style scoped>
.resource-card {
  position: relative;
  display: flex;
  min-width: 0;
  flex-direction: column;
  padding: 16px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-card);
  background: var(--surface-default);
  transition: border-color var(--xiaoai-motion);
}
.resource-card:hover {
  border-color: var(--selection-border);
}
.resource-card:has(h2 a:focus-visible) {
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}
</style>
