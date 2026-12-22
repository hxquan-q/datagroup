<script setup lang="ts">
export type StatusTone = "success" | "warning" | "danger" | "primary" | "neutral";

withDefaults(defineProps<{ tone?: StatusTone; dot?: boolean }>(), { tone: "neutral" });
</script>

<template>
  <span class="status-badge" :class="{ 'has-dot': dot }" :data-tone="tone">
    <span v-if="dot" class="status-badge-dot" aria-hidden="true" />
    <slot />
  </span>
</template>

<style scoped>
.status-badge {
  --badge-tone: var(--ink-secondary);
  --badge-dot: var(--ink-muted);

  display: inline-flex;
  max-width: 100%;
  height: 22px;
  flex: none;
  align-items: center;
  gap: 6px;
  padding: 0 8px;
  overflow: hidden;
  border: 1px solid color-mix(in srgb, var(--badge-tone) 14%, transparent);
  border-radius: 6px;
  background: color-mix(in srgb, var(--badge-tone) 7%, var(--surface-default));
  color: var(--badge-tone);
  font-size: var(--font-size-support);
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
}

.status-badge[data-tone="success"] {
  --badge-tone: var(--status-success);
  --badge-dot: var(--status-success-dot);
}

.status-badge[data-tone="warning"] {
  --badge-tone: var(--status-warning);
  --badge-dot: var(--status-warning-dot);
}

.status-badge[data-tone="danger"] {
  --badge-tone: var(--status-danger);
  --badge-dot: var(--status-danger-dot);
}

.status-badge[data-tone="primary"] {
  --badge-tone: var(--brand-link);
  --badge-dot: var(--brand-primary);
}

/* Dot badges sit in running text and table rows. Aligning on the text makes the badge's
   baseline the text baseline; with the dot as first item it would be the dot's bottom edge,
   which drops the text below its neighbours. */
.status-badge.has-dot {
  height: auto;
  align-items: baseline;
  gap: 6px;
  padding: 0;
  overflow: visible;
  border: 0;
  background: transparent;
  color: var(--ink-primary);
  font-weight: 400;
}

.status-badge-dot {
  width: 6px;
  height: 6px;
  flex: none;
  align-self: center;
  border-radius: var(--radius-pill);
  background: var(--badge-dot);
}
</style>
