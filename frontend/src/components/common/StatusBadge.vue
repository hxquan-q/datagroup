<script setup lang="ts">
export type StatusTone = "success" | "warning" | "danger" | "primary" | "neutral";

/**
 * `status` renders a 6px dot and label for workflow states; `tag` renders a neutral read-only chip
 * for non-status categories such as database types or allowed SQL operations.
 */
withDefaults(defineProps<{ tone?: StatusTone; variant?: "status" | "tag" }>(), {
  tone: "neutral",
  variant: "status",
});
</script>

<template>
  <span class="status-badge" :data-variant="variant" :data-tone="tone">
    <span v-if="variant === 'status'" class="status-badge-dot" aria-hidden="true" />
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

.status-badge[data-variant="tag"] {
  padding: 1px 7px;
  border-radius: 6px;
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  line-height: 18px;
}
</style>
