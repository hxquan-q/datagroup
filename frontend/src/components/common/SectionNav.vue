<script setup lang="ts">
import { onMounted, ref, watch } from "vue";
import type { RouteLocationRaw } from "vue-router";

export interface SectionNavItem {
  key: string;
  label: string;
  to: RouteLocationRaw;
  badge?: number | string;
}

export interface SectionNavGroup {
  key: string;
  /** Groups without a label are a plain run of links. */
  label?: string;
  items: SectionNavItem[];
}

const props = defineProps<{
  groups: SectionNavGroup[];
  /** Key of the current section. */
  active: string;
  label: string;
}>();

const nav = ref<HTMLElement>();

// On phones the nav is a scrolling row; keep the current section in view.
function revealActive() {
  const link = nav.value?.querySelector(".is-active");
  if (!nav.value || !link) return;
  const bounds = nav.value.getBoundingClientRect();
  const { left, right } = link.getBoundingClientRect();
  if (left < bounds.left) nav.value.scrollLeft -= bounds.left - left + 16;
  else if (right > bounds.right) nav.value.scrollLeft += right - bounds.right + 16;
}

onMounted(revealActive);
watch(() => [props.active, props.groups], revealActive, { flush: "post" });
</script>

<template>
  <!-- A column of grouped links beside the content; a scrolling row on phones. -->
  <nav ref="nav" class="section-nav" :aria-label="label">
    <div
      v-for="group in groups"
      :key="group.key"
      class="section-nav-group"
      :role="group.label ? 'group' : undefined"
      :aria-label="group.label"
    >
      <p v-if="group.label" class="section-nav-caption" aria-hidden="true">{{ group.label }}</p>
      <RouterLink
        v-for="item in group.items"
        :key="item.key"
        :to="item.to"
        class="section-nav-link"
        :class="{ 'is-active': item.key === active }"
        :aria-current="item.key === active ? 'page' : undefined"
      >
        <span class="section-nav-label">{{ item.label }}</span>
        <span v-if="item.badge !== undefined" class="section-nav-badge">{{ item.badge }}</span>
      </RouterLink>
    </div>
  </nav>
</template>

<style scoped>
.section-nav {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 16px;
}

.section-nav-group {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.section-nav-caption {
  margin: 0;
  padding: 0 10px 4px;
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  font-weight: 600;
  white-space: nowrap;
}

.section-nav-link {
  display: flex;
  min-height: var(--table-row-min);
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 0 10px;
  border-radius: var(--radius-control);
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
  font-weight: 500;
  text-decoration: none;
  transition:
    color var(--xiaoai-motion),
    background-color var(--xiaoai-motion);
}

.section-nav-link:hover {
  background: var(--surface-subtle);
  color: var(--ink-primary);
}

.section-nav-link.is-active {
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-weight: 600;
}

.section-nav-link:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.section-nav-label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.section-nav-badge {
  flex: 0 0 auto;
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  font-variant-numeric: tabular-nums;
}

@media (width < 768px) {
  .section-nav,
  .section-nav-group {
    flex-direction: row;
    gap: 4px;
  }

  .section-nav {
    overflow-x: auto;
    scrollbar-width: none;
  }

  .section-nav::-webkit-scrollbar {
    display: none;
  }

  .section-nav-group {
    flex: 0 0 auto;
  }

  .section-nav-caption {
    display: none;
  }

  .section-nav-link {
    min-height: var(--list-row-height);
    flex: 0 0 auto;
  }
}
</style>
