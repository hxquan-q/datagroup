<script setup lang="ts">
import { useMediaQuery } from "@vueuse/core";

defineProps<{ label: string }>();
const mobile = useMediaQuery("(width < 768px)");
</script>

<template>
  <div class="min-w-0 @container">
    <ul v-if="mobile" class="m-0 list-none p-0" :aria-label="label">
      <slot name="cards" />
    </ul>
    <table v-else class="people-table" :aria-label="label">
      <thead>
        <tr>
          <slot name="columns" />
        </tr>
      </thead>
      <tbody>
        <slot />
      </tbody>
    </table>
  </div>
</template>

<style scoped>
.people-table {
  width: 100%;
  border-collapse: collapse;
  table-layout: fixed;
  font-size: var(--font-size-body);
}

.people-table :deep(th),
.people-table :deep(td) {
  padding: 6px 12px;
  overflow: hidden;
  border-block-end: 1px solid var(--stroke-default);
  text-align: start;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.people-table :deep(th) {
  position: sticky;
  top: 0;
  z-index: 1;
  height: 36px;
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
}

.people-table :deep(td) {
  height: var(--table-row-min);
  color: var(--ink-primary);
}

.people-table :deep(tbody tr:last-child td) {
  border-block-end: 0;
}

.people-table :deep(.people-select-row) {
  cursor: pointer;
}

.people-table :deep(.people-select-row:hover td) {
  background: var(--surface-subtle);
}

.people-table :deep(.people-select-row.is-selected td) {
  background: var(--brand-soft);
}

.people-table :deep(.people-select-row.is-selected td:first-child) {
  border-inline-start: 2px solid var(--brand-primary);
}

.people-table :deep(.col-time) {
  width: max(154px, 16cqi);
}
</style>
