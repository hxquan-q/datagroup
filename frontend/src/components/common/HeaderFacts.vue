<script setup lang="ts">
import type { Component } from "vue";
import { RouterLink, type RouteLocationRaw } from "vue-router";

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

/** `large` is the workbench statistics band: one divided strip of icon, label and value metrics. */
withDefaults(defineProps<{ items: HeaderFact[]; size?: "default" | "large" }>(), {
  size: "default",
});
</script>

<template>
  <div v-if="size === 'large'" class="header-facts" data-size="large">
    <component
      :is="item.to ? RouterLink : 'div'"
      v-for="item in items"
      :key="item.key"
      v-bind="item.to ? { to: item.to } : {}"
      class="header-fact-card"
    >
      <span class="header-fact-card-head">
        <component
          :is="item.icon"
          v-if="item.icon"
          class="header-fact-card-icon"
          :size="16"
          :stroke-width="1.75"
          aria-hidden="true"
        />
        <span class="header-fact-card-label">{{ item.label }}</span>
      </span>
      <span
        class="header-fact-card-value"
        :class="{ 'is-mono': item.mono }"
        :title="String(item.value)"
        >{{ item.value }}</span
      >
    </component>
  </div>
  <dl v-else class="header-facts" :data-size="size">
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
  grid-template-columns: repeat(3, minmax(0, 1fr));
  align-items: stretch;
  gap: 0;
  overflow: hidden;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
}

.header-fact-card {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 8px;
  padding: 16px 24px;
  border: 0;
  border-radius: 0;
  background: transparent;
  color: inherit;
  text-decoration: none;
  transition: background-color var(--xiaoai-motion);
}

.header-fact-card + .header-fact-card {
  border-inline-start: 1px solid var(--stroke-default);
}

.header-fact-card:hover {
  background: var(--surface-subtle);
}

.header-fact-card:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.header-fact-card-head {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 7px;
}

.header-fact-card-icon {
  flex: none;
  color: var(--ink-muted);
}

.header-fact-card-label {
  min-width: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 18px;
  overflow-wrap: anywhere;
}

.header-fact-card-value {
  max-width: 100%;
  overflow: hidden;
  color: var(--ink-heading);
  font-size: var(--font-size-page);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
  line-height: 1.25;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.header-fact-card-value.is-mono {
  font-family: var(--font-mono);
}

@media (width < 640px) {
  .header-facts[data-size="large"] {
    grid-template-columns: minmax(0, 1fr);
  }

  .header-fact-card + .header-fact-card {
    border-block-start: 1px solid var(--stroke-default);
    border-inline-start: 0;
  }
}
</style>
