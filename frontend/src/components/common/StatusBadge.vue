<script setup lang="ts">
export type StatusTone = "success" | "warning" | "danger" | "primary" | "neutral";

withDefaults(defineProps<{ tone?: StatusTone }>(), {
  tone: "neutral",
});
</script>

<template>
  <span class="status-badge" :data-tone="tone">
    <span class="status-badge-dot" aria-hidden="true" />
    <slot />
  </span>
</template>

<style scoped>
.status-badge {
  --badge-dot: var(--ink-muted);

  display: inline-flex;
  max-width: 100%;
  align-items: center;
  gap: 6px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 400;
  line-height: 20px;
  white-space: nowrap;
}

.status-badge[data-tone="success"] {
  --badge-dot: var(--status-success-dot);
  color: var(--ink-primary);
}

.status-badge[data-tone="warning"] {
  --badge-dot: var(--status-warning-dot);
  color: var(--status-warning);
}

.status-badge[data-tone="danger"] {
  --badge-dot: var(--status-danger-dot);
  color: var(--status-danger);
}

.status-badge[data-tone="primary"] {
  --badge-dot: var(--brand-primary);
  color: var(--brand-link);
}

.status-badge-dot {
  width: 6px;
  height: 6px;
  flex: none;
  border-radius: 50%;
  background: var(--badge-dot);
}
</style>
