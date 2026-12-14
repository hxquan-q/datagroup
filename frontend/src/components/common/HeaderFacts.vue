<script setup lang="ts">
import type { Component } from "vue";
import type { RouteLocationRaw } from "vue-router";

export interface HeaderFact {
  key: string;
  label: string;
  value: string | number;
  mono?: boolean;
  /** Lucide icon shown before the label. */
  icon?: Component;
  /** Page that lists the counted objects. */
  to?: RouteLocationRaw;
}

/** `large` is the workbench statistics band: equal cells with an icon, a label and a number. */
withDefaults(defineProps<{ items: HeaderFact[]; size?: "default" | "large" }>(), {
  size: "default",
});
</script>

<template>
  <dl class="header-facts" :data-size="size">
    <div v-for="item in items" :key="item.key" class="header-fact">
      <dt>
        <component
          :is="item.icon"
          v-if="item.icon"
          class="header-fact-icon"
          :size="16"
          :stroke-width="1.75"
          aria-hidden="true"
        />
        <RouterLink v-if="item.to" :to="item.to" class="header-fact-link">{{
          item.label
        }}</RouterLink>
        <template v-else>{{ item.label }}</template>
      </dt>
      <dd :class="{ 'is-mono': item.mono }" :title="String(item.value)">{{ item.value }}</dd>
    </div>
  </dl>
</template>

<style scoped>
.header-facts {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px 24px;
  margin: 0;
}

.header-fact {
  display: flex;
  min-width: 0;
  align-items: baseline;
  gap: 8px;
}

.header-fact dt {
  flex: none;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.header-fact dd {
  min-width: 0;
  margin: 0;
  overflow: hidden;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.header-fact dd.is-mono {
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
}

.header-fact-icon {
  flex: none;
  color: var(--ink-muted);
}

.header-fact-link {
  color: var(--brand-link);
  text-decoration: none;
}

.header-fact-link:hover {
  text-decoration: underline;
}

.header-fact-link:focus-visible {
  border-radius: var(--radius-control);
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.header-facts[data-size="large"] {
  display: grid;
  grid-auto-columns: minmax(0, 1fr);
  grid-auto-flow: column;
  gap: 0;
  align-items: stretch;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
}

.header-facts[data-size="large"] .header-fact {
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  padding: 16px 20px;
}

.header-facts[data-size="large"] .header-fact + .header-fact {
  border-inline-start: 1px solid var(--stroke-default);
}

.header-facts[data-size="large"] .header-fact dt {
  display: flex;
  max-width: 100%;
  min-width: 0;
  align-items: center;
  gap: 8px;
  font-size: var(--font-size-body);
}

.header-facts[data-size="large"] .header-fact dd {
  max-width: 100%;
  color: var(--ink-heading);
  font-size: var(--font-size-page);
  line-height: 1.25;
}

/* Narrow screens stack the facts as rows: label on the left, number on the right. */
@media (width < 640px) {
  .header-facts[data-size="large"] {
    grid-auto-flow: row;
  }

  .header-facts[data-size="large"] .header-fact {
    flex-direction: row;
    align-items: center;
    justify-content: space-between;
    padding: 12px 16px;
  }

  .header-facts[data-size="large"] .header-fact + .header-fact {
    border-inline-start: 0;
    border-block-start: 1px solid var(--stroke-default);
  }

  .header-facts[data-size="large"] .header-fact dd {
    font-size: var(--font-size-section);
  }
}
</style>
