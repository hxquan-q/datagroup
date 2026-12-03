<script setup lang="ts">
export type StatusTone = "success" | "warning" | "danger" | "primary" | "neutral";

withDefaults(defineProps<{ tone?: StatusTone; dot?: boolean }>(), { tone: "neutral" });
</script>

<template>
  <span class="status-badge" :data-tone="tone">
    <span v-if="dot" class="status-badge-dot" aria-hidden="true" />
    <slot />
  </span>
</template>

<style scoped>
.status-badge {
  --badge-tone: var(--ep-text-color-secondary);

  display: inline-flex;
  max-width: 100%;
  height: 20px;
  flex: none;
  align-items: center;
  gap: 5px;
  padding: 0 7px;
  overflow: hidden;
  border: 1px solid color-mix(in srgb, var(--badge-tone) 28%, transparent);
  border-radius: var(--radius-control);
  background: color-mix(in srgb, var(--badge-tone) 9%, transparent);
  color: var(--badge-tone);
  font-size: var(--font-size-support);
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
}

.status-badge[data-tone="neutral"] {
  color: var(--ep-text-color-regular);
}

.status-badge[data-tone="success"] {
  --badge-tone: var(--ep-color-success);
}

.status-badge[data-tone="warning"] {
  --badge-tone: var(--ep-color-warning);
}

.status-badge[data-tone="danger"] {
  --badge-tone: var(--ep-color-danger);
}

.status-badge[data-tone="primary"] {
  --badge-tone: var(--ep-color-primary);
}

.status-badge-dot {
  width: 6px;
  height: 6px;
  flex: none;
  border-radius: 50%;
  background: var(--badge-tone);
}
</style>
